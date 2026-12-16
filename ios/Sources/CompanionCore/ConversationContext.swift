import Foundation

public struct ContextReport: Decodable, Sendable {
    public let threadId: String
    public let breakdown: ContextBreakdown?
    public let leafId: String?

    private enum CodingKeys: String, CodingKey { case threadId, breakdown, leafId }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        threadId = try container.decode(String.self, forKey: .threadId)
        breakdown = try container.decode(ContextBreakdown?.self, forKey: .breakdown)
        leafId = try container.decodeIfPresent(String.self, forKey: .leafId)
    }
}

private struct FreshStartReply: Decodable {
    let threadId: String
    let ok: Bool
}

public enum ContextRowID: CaseIterable, Hashable, Sendable {
    case systemPrompt, memoryFiles, tools, skills, toolCalls, messages, other, reserved, free
}

public struct ContextRow: Identifiable, Sendable {
    public let id: ContextRowID
    public let tokens: Int64
    public let percent: Double
}

public struct ContextBreakdown: Decodable, Sendable {
    public let tokens: Int64
    public let window: Int64
    public let categories: [Category]
    public let messages: MessageCounts?
    public let autoCompact: Bool?

    public struct Category: Decodable, Sendable {
        public let id: String
        public let kind: String
        public let tokens: Int64

        fileprivate var row: ContextRowID {
            if kind == "free" { return .free }
            if kind == "buffer" { return .reserved }
            switch id {
            case "system_prompt": return .systemPrompt
            case "memory_files": return .memoryFiles
            case "system_tools", "mcp_tools", "mcp_instructions": return .tools
            case "skills", "custom_agents": return .skills
            case "messages": return .messages
            default: return .other
            }
        }
    }

    public struct MessageCounts: Decodable, Sendable {
        public let toolCalls: Int64
        public let toolResults: Int64
    }

    public var percent: Int? {
        guard window > 0, tokens > 0 else { return nil }
        return Int(min(999, (Double(tokens) / Double(window) * 100).rounded()))
    }

    public var rows: [ContextRow] {
        guard window > 0, tokens >= 0 else { return [] }
        var totals: [ContextRowID: Int64] = [:]
        for entry in categories where entry.tokens > 0 {
            let (sum, overflow) = totals[entry.row, default: 0].addingReportingOverflow(entry.tokens)
            guard !overflow else { return [] }
            totals[entry.row] = sum
        }
        let total = totals[.messages, default: 0]
        let calls = min(total, max(0, messages?.toolCalls ?? 0))
        let results = min(total - calls, max(0, messages?.toolResults ?? 0))
        totals[.toolCalls] = calls + results
        totals[.messages] = total - calls - results
        guard totals.contains(where: { $0.value > 0 && $0.key != .free && $0.key != .reserved }) else { return [] }
        return ContextRowID.allCases.compactMap { id in
            guard let count = totals[id], count > 0 else { return nil }
            let percent = (Double(count) / Double(window) * 1000).rounded() / 10
            return ContextRow(id: id, tokens: count, percent: percent)
        }
    }
}

public enum ContextAction: Equatable, Sendable { case compact, startFresh }

public struct ContextTarget: Equatable, Sendable {
    public let botId: String
    public let threadId: String
    public let busy: Bool
    private let leaf: String?

    public func confirmsLeaf(_ leafId: String?) -> Bool {
        guard let leafId, !leafId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
        return canStartFresh && leaf == leafId
    }
    private let fresh: Bool
    public let compacted: Bool

    public var canStartFresh: Bool { !busy && leaf != nil && !fresh }
    public var canCompact: Bool { canStartFresh && !compacted }

    public init(botId: String, threadId: String, busy: Bool, messages: [Message]) {
        self.botId = botId
        self.threadId = threadId
        self.busy = busy
        leaf = busy ? nil : messages.last?.id
        fresh = messages.last?.compaction?.fresh == true
        compacted = messages.last {
            $0.kind == .compaction || ($0.kind == .text && $0.role == .bot)
        }?.kind == .compaction
    }
}

extension CompanionClient {
    public func contextReport(botId: String, threadId: String) async throws -> ContextReport {
        guard Self.validRouteID(botId), !threadId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw APIError.badURL
        }
        let request = try makeRequest("POST", "/api/bots/\(botId)/context", body: ["threadId": threadId])
        let report = try await send(request, as: ContextReport.self, followRedirects: false)
        guard report.threadId == threadId else { throw APIError.transport("The computer returned a different conversation.") }
        return report
    }

    public func startFresh(botId: String, threadId: String, leafId: String) async throws {
        guard Self.validRouteID(botId), !threadId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw APIError.badURL
        }
        guard !leafId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw APIError.badURL }
        let request = try makeRequest("POST", "/api/bots/\(botId)/start-fresh", body: ["threadId": threadId, "leafId": leafId])
        let reply = try await send(request, as: FreshStartReply.self, followRedirects: false)
        guard reply.ok, reply.threadId == threadId else { throw APIError.transport("The computer did not confirm the new session.") }
    }
}

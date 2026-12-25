import Foundation

/// Metadata only. The reader requests the report separately.
public struct BugOffer: Codable, Hashable, Sendable {
    public let id: String
    public let reader: String
    public let from: String
    public let state: String
    public let answer: Bool?

    private enum CodingKeys: String, CodingKey {
        case id, reader = "for", from, state, answer
    }

    public init(from decoder: Decoder) throws {
        let values = try? decoder.container(keyedBy: CodingKeys.self)
        id = (try? values?.decode(String.self, forKey: .id)) ?? ""
        reader = (try? values?.decode(String.self, forKey: .reader)) ?? ""
        from = (try? values?.decode(String.self, forKey: .from)) ?? ""
        state = (try? values?.decode(String.self, forKey: .state)) ?? ""
        answer = values?.contains(.answer) == true ? ((try? values?.decode(Bool.self, forKey: .answer)) ?? true) : nil
    }

    public var canReview: Bool { state == "offer" && answer != true }
    public var outcome: BugReportOutcome? {
        switch state {
        case "saved": return .saved
        case "sent": return .sent
        case "joined": return .joined
        case "opened": return .opened
        default: return nil
        }
    }

    public func visible(to currentReader: String?) -> Bool {
        guard !reader.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, reader == currentReader,
              answer != true, from == "devs" || from == "error", canReview || outcome != nil,
              (8...64).contains(id.utf8.count) else { return false }
        return id.utf8.allSatisfy { byte in
            (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte) || byte == 45 || byte == 95
        }
    }
}

public enum BugReportAction: Sendable { case send, openForm, dismiss }
public enum BugReportOutcome: Equatable, Sendable { case saved, sent, joined, opened, dismissed }

public struct BugReportReceipt: Error {
    public let outcome: BugReportOutcome
}

public struct BugReportForm: Sendable {
    let url: URL
    public let fields: [String: String]

    init?(_ text: String) {
        let prefix = "https://github.com/seira-bot/seira/issues/new?"
        guard text.utf8.count <= 8000, text.hasPrefix(prefix),
              let url = URL(string: text), url.absoluteString == text,
              var parts = URLComponents(url: url, resolvingAgainstBaseURL: false),
              parts.scheme == "https", parts.host == "github.com", parts.port == nil,
              parts.user == nil, parts.password == nil, parts.fragment == nil,
              parts.percentEncodedPath == "/seira-bot/seira/issues/new" else { return nil }
        // The server uses URLSearchParams. A literal plus in a field arrives as %2B.
        parts.percentEncodedQuery = parts.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%20")
        var fields = [String: String]()
        for item in parts.queryItems ?? [] {
            guard let value = item.value, fields[item.name] == nil,
                  !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  !value.contains("\0"), !value.contains("\u{FFFD}") else { return nil }
            fields[item.name] = value
        }
        guard let template = fields["template"], fields["title"]?.isEmpty == false else { return nil }
        let keys = Set(fields.keys)
        if template == "bug_report.yml" {
            guard keys.isSubset(of: ["template", "title", "what-happened", "version", "logs"]),
                  fields["what-happened"] != nil, fields["version"] != nil else { return nil }
        } else {
            guard template == "feature_request.yml", keys == ["template", "title", "problem"] else { return nil }
        }
        self.url = url
        self.fields = fields
    }
}

/// Keep the canonical draft in memory only. Do not encode it into the transcript or scene state.
public struct BugDraft: Decodable, Equatable, Sendable {
    public struct Included: Decodable, Equatable, Sendable {
        public let version: String
        public let platform: String
        public let activity: Int
        public let model: String?
    }

    public struct Same: Decodable, Equatable, Sendable {
        public let issue: Int?
        public let title: String?
    }

    private struct Answer: Decodable, Equatable, Sendable {}
    private let answer: Answer?
    let id: String
    let from: String
    let state: String
    let digest: String?
    private let formUrl: String
    public let title: String
    public let description: String
    public let diagnostics: String
    public let included: Included
    public let direct: Bool
    public let same: Same?
    public var form: BugReportForm? { direct ? nil : BugReportForm(formUrl) }

    func matches(_ offer: BugOffer) -> Bool {
        answer == nil && id == offer.id && from == offer.from
    }

    var confirmedDigest: String? {
        guard let digest, digest.utf8.count == 64,
              digest.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else { return nil }
        return digest
    }
}

private enum ReportFailure: Error { case unavailable }

extension CompanionClient {
    private struct Reader: Decodable { let reader: String? }

    fileprivate func readReportIdentity() async throws -> String? {
        let data = try await reportRequest("GET", "/api/config")
        return try JSONDecoder().decode(Reader.self, from: data).reader
    }

    fileprivate func reportRequest(
        _ method: String, _ path: String, digest: String? = nil, expected: Int = 200
    ) async throws -> Data {
        let fields: [String: Any]? = digest.map { ["digest": $0] }
        var request = try makeRequest(method, path, body: fields)
        guard request.value(forHTTPHeaderField: "Authorization") != nil else { throw ReportFailure.unavailable }
        request.httpShouldHandleCookies = false
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("no-store", forHTTPHeaderField: "Cache-Control")
        let transport = privateReportSession()
        defer { transport.invalidateAndCancel() }
        try Task.checkCancellation()
        let (data, response) = try await transport.data(for: request, delegate: RejectRedirects())
        guard let code = (response as? HTTPURLResponse)?.statusCode else { throw ReportFailure.unavailable }
        guard code == expected else { throw APIError.status(code: code, message: nil) }
        return data
    }
}

@MainActor
public final class BugReportMutations {
    fileprivate var active = Set<String>()
    public init() {}
}

/// A single authenticated client and the live validity check for one visible message.
@MainActor
public struct BugReportFlow {
    private let client: CompanionClient
    private let route: @MainActor (CompanionClient) async throws -> CompanionClient
    private let offer: BugOffer
    private let mutations: BugReportMutations
    private let refused: @MainActor () -> Void
    private let current: @MainActor () -> Bool
    private var path: String { "/api/bug-reports/drafts/\(offer.id)" }

    /// `route` gives the client for one request, right before that request.
    public init(
        client: CompanionClient, offer: BugOffer, mutations: BugReportMutations,
        route: @escaping @MainActor (CompanionClient) async throws -> CompanionClient = { $0 },
        refused: @escaping @MainActor () -> Void,
        current: @escaping @MainActor () -> Bool
    ) {
        self.client = client
        self.route = route
        self.offer = offer
        self.mutations = mutations
        self.refused = refused
        self.current = current
    }

    private func check() throws {
        guard !Task.isCancelled, current() else { throw ReportFailure.unavailable }
    }

    private func request<T>(_ operation: (CompanionClient) async throws -> T) async throws -> T {
        try check()
        do {
            let host = try await route(client)
            try check()
            let value = try await operation(host)
            try check()
            return value
        } catch let error as APIError where error.isUnauthorized {
            try check()
            refused()
            throw error
        }
    }

    public func visible() async -> Bool {
        guard offer.visible(to: offer.reader), !Task.isCancelled, current(),
              let reader = try? await request({ try await $0.readReportIdentity() }) else { return false }
        return !Task.isCancelled && current() && offer.visible(to: reader)
    }

    public func review() async throws -> BugDraft {
        guard offer.canReview, await visible() else { throw ReportFailure.unavailable }
        try check()
        let data = try await request { try await $0.reportRequest("GET", path) }
        let draft = try JSONDecoder().decode(BugDraft.self, from: data)
        guard draft.matches(offer), await visible() else { throw ReportFailure.unavailable }
        switch draft.state {
        case "saved": throw BugReportReceipt(outcome: .saved)
        case "sent": throw BugReportReceipt(outcome: .sent)
        case "joined": throw BugReportReceipt(outcome: .joined)
        case "opened": throw BugReportReceipt(outcome: .opened)
        default: break
        }
        guard draft.state == "offer", draft.confirmedDigest != nil,
              draft.direct || draft.form != nil else { throw ReportFailure.unavailable }
        return draft
    }

    public func confirm(
        _ action: BugReportAction, reviewed: BugDraft,
        open: @MainActor (URL) async -> Bool
    ) async throws -> BugReportOutcome {
        try check()
        guard reviewed.matches(offer), let digest = reviewed.confirmedDigest,
              mutations.active.insert(offer.id).inserted else { throw ReportFailure.unavailable }
        defer { mutations.active.remove(offer.id) }
        // Dismiss has no digest parameter. Recheck the exact preview before any action.
        guard try await review() == reviewed else { throw ReportFailure.unavailable }
        try check()
        switch action {
        case .dismiss:
            _ = try await request { try await $0.reportRequest("POST", path + "/dismiss", expected: 204) }
            try check()
            return .dismissed
        case .send:
            guard reviewed.direct else { throw ReportFailure.unavailable }
        case .openForm:
            guard let form = reviewed.form, await open(form.url), await visible() else {
                throw ReportFailure.unavailable
            }
            return .opened
        }
        try check()
        let bytes = try await request { try await $0.reportRequest("POST", path + "/send", digest: digest) }
        try check()
        let result = try JSONDecoder().decode(BugDraft.self, from: bytes)
        guard result.matches(offer) else { throw ReportFailure.unavailable }
        switch (action, result.state) {
        case (.send, "sent"): return .sent
        case (.send, "saved"): return .saved
        case (.send, "joined"): return .joined
        default: throw ReportFailure.unavailable
        }
    }
}

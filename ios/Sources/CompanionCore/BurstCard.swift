import Combine
import Foundation

/// The card a burst shows in its chat (`kind == "burst"`): a preview until the
/// person presses Run, then one progress card patched in place. `phase` and
/// the keys of `counts` stay strings, and every field is read leniently: a
/// newer computer may add a status, and a card this build cannot read must not
/// fail the message that carries it.
public struct BurstCard: Codable, Hashable, Sendable {
    public var burstId: String
    public var botId: String
    public var task: String
    public var phase: String
    public var total: Int
    public var requested: Int
    public var parallel: Int
    public var taskLimit: Int?
    public var smallPlan: Bool?
    public var modelName: String
    public var estimateMinutes: Int
    public var counts: [String: Int]
    public var sample: [String]
    public var failed: [BurstFailure]?
    public var failedMore: Int?

    public init(
        burstId: String = "",
        botId: String = "",
        task: String = "",
        phase: String = "",
        total: Int = 0,
        requested: Int = 0,
        parallel: Int = 0,
        taskLimit: Int? = nil,
        smallPlan: Bool? = nil,
        modelName: String = "",
        estimateMinutes: Int = 0,
        counts: [String: Int] = [:],
        sample: [String] = [],
        failed: [BurstFailure]? = nil,
        failedMore: Int? = nil
    ) {
        self.burstId = burstId
        self.botId = botId
        self.task = task
        self.phase = phase
        self.total = total
        self.requested = requested
        self.parallel = parallel
        self.taskLimit = taskLimit
        self.smallPlan = smallPlan
        self.modelName = modelName
        self.estimateMinutes = estimateMinutes
        self.counts = counts
        self.sample = sample
        self.failed = failed
        self.failedMore = failedMore
    }

    private enum CodingKeys: String, CodingKey {
        case burstId, botId, task, phase, total, requested, parallel, taskLimit, smallPlan, modelName
        case estimateMinutes, counts, sample, failed, failedMore
    }

    public init(from decoder: any Decoder) throws {
        self.init()
        guard let values = try? decoder.container(keyedBy: CodingKeys.self) else { return }
        func read<T: Decodable>(_ key: CodingKeys, _ type: T.Type = T.self) -> T? {
            try? values.decode(type, forKey: key)
        }
        burstId = read(.burstId) ?? ""
        botId = read(.botId) ?? ""
        task = read(.task) ?? ""
        phase = read(.phase) ?? ""
        total = read(.total) ?? 0
        requested = read(.requested) ?? 0
        parallel = read(.parallel) ?? 0
        taskLimit = read(.taskLimit)
        smallPlan = read(.smallPlan)
        modelName = read(.modelName) ?? ""
        estimateMinutes = read(.estimateMinutes) ?? 0
        counts = read(.counts) ?? [:]
        sample = read(.sample) ?? []
        failed = read(.failed)
        failedMore = read(.failedMore)
    }

    /// A card without an id has nothing to act on: the message shows its text.
    public var isReadable: Bool { !burstId.isEmpty }

    public var isPreview: Bool { phase == "preview" }
    public var isActive: Bool { phase == "running" || phase == "merging" }
    public var canRetry: Bool { count("failed") > 0 && (phase == "running" || phase == "done") }

    public func count(_ status: String) -> Int { counts[status] ?? 0 }

    public var shortTask: String { GoalChip.compact(task, limit: BurstRules.taskLimit) }
}

public struct BurstFailure: Codable, Hashable, Sendable {
    public var title: String
    public var reason: String

    public init(title: String = "", reason: String = "") {
        self.title = title
        self.reason = reason
    }

    private enum CodingKeys: String, CodingKey { case title, reason }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        title = (try? values.decode(String.self, forKey: .title)) ?? ""
        reason = (try? values.decode(String.self, forKey: .reason)) ?? ""
    }
}

/// One part of a burst, as the computer lists it. `threadId` is absent until
/// the part starts.
public struct BurstChildRow: Decodable, Hashable, Identifiable, Sendable {
    public var seq: Int
    public var title: String
    public var status: String
    public var threadId: String?
    public var error: String?

    public var id: Int { seq }

    public init(seq: Int, title: String = "", status: String = "", threadId: String? = nil, error: String? = nil) {
        self.seq = seq
        self.title = title
        self.status = status
        self.threadId = threadId
        self.error = error
    }

    private enum CodingKeys: String, CodingKey { case seq, title, status, threadId, error }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        seq = try values.decodeIfPresent(Int.self, forKey: .seq) ?? 0
        title = try values.decodeIfPresent(String.self, forKey: .title) ?? ""
        status = try values.decodeIfPresent(String.self, forKey: .status) ?? ""
        threadId = try values.decodeIfPresent(String.self, forKey: .threadId)
        error = try values.decodeIfPresent(String.self, forKey: .error)
    }

    /// The conversation of this part, once it has one.
    public func thread(botId: String) -> ThreadRef? {
        guard let threadId, !threadId.isEmpty else { return nil }
        return ThreadRef(botId: botId, threadId: threadId, title: title)
    }
}

/// The plan and the parts of a burst (`GET /api/bursts/:id`).
public struct BurstView: Decodable, Hashable, Sendable {
    public var burstId: String
    public var phase: String
    public var instructions: String
    public var items: [String]
    public var children: [BurstChildRow]

    public init(
        burstId: String = "", phase: String = "", instructions: String = "",
        items: [String] = [], children: [BurstChildRow] = []
    ) {
        self.burstId = burstId
        self.phase = phase
        self.instructions = instructions
        self.items = items
        self.children = children
    }

    private enum CodingKeys: String, CodingKey { case burstId, phase, instructions, items, children }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        burstId = try values.decodeIfPresent(String.self, forKey: .burstId) ?? ""
        phase = try values.decodeIfPresent(String.self, forKey: .phase) ?? ""
        instructions = try values.decodeIfPresent(String.self, forKey: .instructions) ?? ""
        items = try values.decodeIfPresent([String].self, forKey: .items) ?? []
        children = try values.decodeIfPresent([BurstChildRow].self, forKey: .children) ?? []
    }
}

public struct BurstEdit: Hashable, Sendable {
    public var instructions: String
    public var items: [String]

    public init(instructions: String, items: [String]) {
        self.instructions = instructions
        self.items = items
    }
}

/// One button of a burst card. Only an edit carries a plan.
public enum BurstAction: Hashable, Sendable {
    case run, cancel, retry
    case edit(BurstEdit)

    var path: String {
        switch self {
        case .run: return "run"
        case .cancel: return "cancel"
        case .retry: return "retry"
        case .edit: return "edit"
        }
    }
}

public enum BurstOutcome: Hashable, Sendable {
    case done
    /// The computer's own words, or nil when it gave none.
    case failed(String?)

    public init(error: any Error) {
        if case let APIError.status(_, message) = error {
            self = .failed(message)
        } else {
            self = .failed(nil)
        }
    }
}

public enum BurstRules {
    static let taskLimit = 120
    static let minItems = 2

    public struct Part: Hashable, Sendable {
        public let status: String
        public let count: Int

        public init(status: String, count: Int) {
            self.status = status
            self.count = count
        }
    }

    /// The parts of the counts line; statuses this app does not know are left out.
    public static func countParts(_ card: BurstCard) -> [Part] {
        ["running", "queued", "failed"]
            .map { Part(status: $0, count: card.count($0)) }
            .filter { $0.count > 0 }
    }

    /// The lines of the items field: one task each, blanks dropped.
    public static func parseItems(_ text: String) -> [String] {
        text.split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
    }

    /// The items field for a plan. A task may hold line breaks, and the field
    /// has one task per line, so each task becomes one line.
    public static func itemsText(_ items: [String]) -> String {
        items.map(oneLine).joined(separator: "\n")
    }

    /// The plan to save. A line the person did not change is sent as the
    /// computer wrote it, with its line breaks.
    public static func edit(instructions: String, itemsText text: String, of view: BurstView) -> BurstEdit {
        let originals = Dictionary(view.items.map { (oneLine($0), $0) }, uniquingKeysWith: { first, _ in first })
        return BurstEdit(instructions: instructions, items: parseItems(text).map { originals[$0] ?? $0 })
    }

    public static func canSave(_ items: [String], busy: Bool) -> Bool {
        !busy && items.count >= minItems
    }

    private static func oneLine(_ text: String) -> String {
        text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }
}

/// The press of one burst button. While a request runs, a second press is
/// ignored. A failure keeps the computer's words, or `fallback`, to show.
@MainActor
public final class BurstActionRunner: ObservableObject {
    public struct State: Equatable, Sendable {
        public var busy: Bool
        public var error: String?

        public init(busy: Bool = false, error: String? = nil) {
            self.busy = busy
            self.error = error
        }
    }

    @Published public private(set) var state = State()

    private let fallback: String

    public init(fallback: String) {
        self.fallback = fallback
    }

    /// True when the computer took the action.
    @discardableResult
    public func press(
        _ action: BurstAction,
        perform: @MainActor (BurstAction) async throws -> BurstOutcome
    ) async -> Bool {
        guard !state.busy else { return false }
        state = State(busy: true)
        let outcome: BurstOutcome
        do {
            outcome = try await perform(action)
        } catch is CancellationError {
            state = State()
            return false
        } catch {
            outcome = .failed(nil)
        }
        switch outcome {
        case .done:
            state = State()
            return true
        case let .failed(message):
            let words = message?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            state = State(error: words.isEmpty ? fallback : words)
            return false
        }
    }

    /// Drops the error of an earlier press.
    public func clearError() {
        guard !state.busy, state.error != nil else { return }
        state = State()
    }
}

extension APIError {
    /// The computer is older than the route. Its companion answers an unlisted
    /// route with 404 "no route: …"; a server asks a client session for the
    /// admin scope. A 404 with other words is about the burst or the card.
    public var lacksRoute: Bool {
        guard case let .status(code, message) = self, let message else { return false }
        switch code {
        case 404: return message.hasPrefix("no route")
        case 403: return message.hasPrefix("forbidden: this session lacks the admin scope")
        default: return false
        }
    }
}

extension CompanionClient {
    public func burst(_ burstId: String) async throws -> BurstView {
        guard Self.validRouteID(burstId) else { throw APIError.badURL }
        return try await send(try makeRequest("GET", "/api/bursts/\(burstId)"), as: BurstView.self)
    }

    public func burstAction(_ burstId: String, action: BurstAction) async throws {
        guard Self.validRouteID(burstId) else { throw APIError.badURL }
        var body: [String: Any]?
        if case let .edit(plan) = action {
            body = ["instructions": plan.instructions, "items": plan.items]
        }
        try await send(try makeRequest("POST", "/api/bursts/\(burstId)/\(action.path)", body: body))
    }
}

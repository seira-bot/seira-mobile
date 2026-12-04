import Foundation

/// The morning brief as a deck of decisions. The shapes follow `BriefingView` of the server's phone protocol.
public struct BriefingView: Codable, Equatable, Sendable {
    public var day: String
    public var summary: [String]
    public var cards: [BriefingCard]
    public var home: BriefingThread?
    /// The next time the brief is posted, in epoch milliseconds.
    public var morningAt: Int64?
    public var rhythmDaysLeft: Int

    public init(
        day: String = "",
        summary: [String] = [],
        cards: [BriefingCard] = [],
        home: BriefingThread? = nil,
        morningAt: Int64? = nil,
        rhythmDaysLeft: Int = 0
    ) {
        self.day = day
        self.summary = summary
        self.cards = cards
        self.home = home
        self.morningAt = morningAt
        self.rhythmDaysLeft = rhythmDaysLeft
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        day = try c.decodeIfPresent(String.self, forKey: .day) ?? ""
        summary = try c.decodeIfPresent([String].self, forKey: .summary) ?? []
        cards = try c.decodeIfPresent([BriefingCard].self, forKey: .cards) ?? []
        home = try c.decodeIfPresent(BriefingThread.self, forKey: .home)
        morningAt = try c.decodeIfPresent(Int64.self, forKey: .morningAt)
        rhythmDaysLeft = try c.decodeIfPresent(Int.self, forKey: .rhythmDaysLeft) ?? 0
    }

    public func without(_ cardId: String) -> BriefingView {
        var copy = self
        copy.cards.removeAll { $0.id == cardId }
        return copy
    }
}

public struct BriefingThread: Codable, Equatable, Sendable {
    public var botId: String
    public var threadId: String

    public init(botId: String, threadId: String) {
        self.botId = botId
        self.threadId = threadId
    }
}

/// Where Open goes: a chat (both ids) or a page (url).
public struct BriefingOpen: Codable, Equatable, Sendable {
    public var botId: String?
    public var threadId: String?
    public var url: String?

    public init(botId: String? = nil, threadId: String? = nil, url: String? = nil) {
        self.botId = botId
        self.threadId = threadId
        self.url = url
    }

    public var thread: BriefingThread? {
        guard let botId, !botId.isEmpty, let threadId, !threadId.isEmpty else { return nil }
        return BriefingThread(botId: botId, threadId: threadId)
    }

    /// Only an https address opens; any other scheme is dropped.
    public var webURL: URL? {
        guard let trimmed = url?.trimmingCharacters(in: .whitespacesAndNewlines),
              trimmed.lowercased().hasPrefix("https://"), trimmed.count > "https://".count,
              let value = URL(string: trimmed), value.scheme?.lowercased() == "https"
        else { return nil }
        return value
    }
}

/// `kind` and `swipe` stay wire strings: a value this build does not know reads as a plain open card, so a swipe
/// never runs an action the app did not recognise.
public struct BriefingCard: Codable, Equatable, Identifiable, Sendable {
    public var id: String
    public var kind: String
    public var title: String
    public var text: String
    public var why: String?
    public var source: String?
    public var at: Int64?
    public var swipe: String
    public var accept: String?
    public var open: BriefingOpen?
    public var skipForgets: Bool

    public init(
        id: String,
        kind: String = "",
        title: String = "",
        text: String = "",
        why: String? = nil,
        source: String? = nil,
        at: Int64? = nil,
        swipe: String = "open",
        accept: String? = nil,
        open: BriefingOpen? = nil,
        skipForgets: Bool = false
    ) {
        self.id = id
        self.kind = kind
        self.title = title
        self.text = text
        self.why = why
        self.source = source
        self.at = at
        self.swipe = swipe
        self.accept = accept
        self.open = open
        self.skipForgets = skipForgets
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? ""
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        text = try c.decodeIfPresent(String.self, forKey: .text) ?? ""
        why = try c.decodeIfPresent(String.self, forKey: .why)
        source = try c.decodeIfPresent(String.self, forKey: .source)
        at = try c.decodeIfPresent(Int64.self, forKey: .at)
        swipe = try c.decodeIfPresent(String.self, forKey: .swipe) ?? "open"
        accept = try c.decodeIfPresent(String.self, forKey: .accept)
        open = try c.decodeIfPresent(BriefingOpen.self, forKey: .open)
        skipForgets = try c.decodeIfPresent(Bool.self, forKey: .skipForgets) ?? false
    }

    public var runsAction: Bool {
        swipe == "act" && !(accept ?? "").isEmpty
    }
}

public struct BriefingActionAnswer: Codable, Equatable, Sendable {
    public var ok: Bool
    public var open: BriefingThread?
    public var view: BriefingView?

    public init(ok: Bool = false, open: BriefingThread? = nil, view: BriefingView? = nil) {
        self.ok = ok
        self.open = open
        self.view = view
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ok = try c.decodeIfPresent(Bool.self, forKey: .ok) ?? false
        open = try c.decodeIfPresent(BriefingThread.self, forKey: .open)
        view = try c.decodeIfPresent(BriefingView.self, forKey: .view)
    }
}

public enum BriefingAction: String, Sendable {
    case accept, skip, later, undo
}

/// What a swipe to the right, or the main button, does for one card.
public enum BriefingPrimary: Equatable, Sendable {
    /// Runs the card's own action on the server. Only a card the server marked "act" gets this.
    case accept(cardId: String)
    case openChat(BriefingThread)
    case openPage(URL)
    case nothing
}

public enum BriefingRules {
    /// How long the server keeps a skip or a later undoable, in seconds.
    public static let undoWindow: TimeInterval = 30

    public static func primary(_ card: BriefingCard) -> BriefingPrimary {
        if card.runsAction { return .accept(cardId: card.id) }
        guard let target = card.open else { return .nothing }
        if let thread = target.thread { return .openChat(thread) }
        if let url = target.webURL { return .openPage(url) }
        return .nothing
    }

    /// The label of the main button: the card's own words, or `open` for a card that only opens.
    public static func primaryLabel(_ card: BriefingCard, open: String) -> String {
        card.runsAction ? (card.accept ?? "") : open
    }

    /// Whether the deck entry shows: only for a computer that serves the brief and has a card for the person.
    public static func showsEntry(_ view: BriefingView?) -> Bool {
        guard let view else { return false }
        return !view.cards.isEmpty
    }

    /// The moment a local notification fires, or nil when there is none or it is not in the future.
    public static func notifyAt(_ view: BriefingView?, now: Date) -> Date? {
        guard let millis = view?.morningAt else { return nil }
        let at = Date(timeIntervalSince1970: TimeInterval(millis) / 1000)
        return at > now ? at : nil
    }
}

/// The state of a presence ping. Older servers ignore it.
public enum PresenceState: String, Sendable {
    case active, away
}

extension CompanionClient {
    /// Today's brief as a deck. A computer that does not serve it, or a pairing that may not read it, gives nil.
    public func briefing() async throws -> BriefingView? {
        do {
            return try await send(try makeRequest("GET", "/api/briefing"), as: BriefingView.self)
        } catch let APIError.status(code, _) where code == 403 || code == 404 {
            return nil
        }
    }

    public func briefingAction(cardId: String, action: BriefingAction) async throws -> BriefingActionAnswer {
        guard cardId.range(of: "^[A-Za-z0-9_.:-]{1,128}$", options: .regularExpression) != nil, cardId != ".", cardId != ".." else {
            throw APIError.badURL
        }
        return try await send(
            try makeRequest("POST", "/api/briefing/cards/\(cardId)", body: ["action": action.rawValue]),
            as: BriefingActionAnswer.self
        )
    }

    /// One presence ping. A computer that predates `state` ignores it.
    public func presence(_ state: PresenceState, timeZone: String, language: String) async throws {
        try await send(
            try makeRequest(
                "POST",
                "/api/presence/active",
                body: ["source": "phone", "timeZone": timeZone, "language": language, "state": state.rawValue]
            )
        )
    }
}

/// A presence ping that was queued at one moment: its state, the runtime it was meant for, and its place in line.
public struct PresenceTicket: Sendable {
    public let state: PresenceState
    public let binding: RuntimeBinding
    fileprivate let sequence: Int
}

/// Tells the computer when the app comes to the foreground and when it leaves. A ticket is dropped when its runtime
/// has changed, or when a newer ticket was queued since. A failed call is dropped, because a missed ping only makes
/// the rhythm a little less exact.
public final class PresenceReporter: @unchecked Sendable {
    private let isCurrent: @Sendable (RuntimeBinding) async -> Bool
    private let send: @Sendable (PresenceState, RuntimeBinding) async throws -> Void
    private let lock = NSLock()
    private var latest = 0

    public init(
        isCurrent: @escaping @Sendable (RuntimeBinding) async -> Bool,
        send: @escaping @Sendable (PresenceState, RuntimeBinding) async throws -> Void
    ) {
        self.isCurrent = isCurrent
        self.send = send
    }

    public func ticket(_ state: PresenceState, for binding: RuntimeBinding) -> PresenceTicket {
        lock.lock()
        defer { lock.unlock() }
        latest += 1
        return PresenceTicket(state: state, binding: binding, sequence: latest)
    }

    public func deliver(_ ticket: PresenceTicket) async {
        guard isLatest(ticket), await isCurrent(ticket.binding), isLatest(ticket) else { return }
        do {
            try await send(ticket.state, ticket.binding)
        } catch {
        }
    }

    private func isLatest(_ ticket: PresenceTicket) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return ticket.sequence == latest
    }
}

/// What an action answer did to the deck on screen.
public enum BriefingSettlement: Equatable, Sendable {
    /// The deck changed to match the answer.
    case applied
    /// The answer was an undo: read the deck again.
    case reread
    /// The action did not happen, or its runtime is gone. Nothing changed.
    case rejected
}

public struct BriefingActionNotDone: Error, Equatable, Sendable {
    public init() {}
}

/// The deck on screen and the runtime it came from. A deck, or an answer about it, is taken only while the runtime
/// it was asked of is still the one the app serves.
public struct BriefingShelf: Equatable, Sendable {
    public private(set) var view: BriefingView?
    private var shownFor: RuntimeBinding?

    public init() {}

    /// Shows `next` when `binding` is still `current`. Returns whether it was taken.
    @discardableResult
    public mutating func show(_ next: BriefingView?, for binding: RuntimeBinding, current: RuntimeBinding) -> Bool {
        guard binding.isCurrent(against: current) else { return false }
        view = next
        shownFor = next == nil ? nil : binding
        return true
    }

    public mutating func clear() {
        view = nil
        shownFor = nil
    }

    /// Clears the deck when the runtime it came from is gone. Returns whether it cleared.
    @discardableResult
    public mutating func clearIfRetired(current: RuntimeBinding) -> Bool {
        guard let shownFor, !shownFor.isCurrent(against: current) else { return false }
        clear()
        return true
    }

    public mutating func settle(
        _ answer: BriefingActionAnswer,
        action: BriefingAction,
        cardId: String,
        for binding: RuntimeBinding,
        current: RuntimeBinding
    ) -> BriefingSettlement {
        guard binding.isCurrent(against: current), answer.ok else { return .rejected }
        if let next = answer.view {
            show(next, for: binding, current: current)
            return .applied
        }
        if action == .undo { return .reread }
        if let view, shownFor == binding { show(view.without(cardId), for: binding, current: current) }
        return .applied
    }
}

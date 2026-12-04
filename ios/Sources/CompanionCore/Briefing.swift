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

/// The id of the one planned morning reminder. Every plan gets a new random id that is never reused, so a
/// request of a retired plan is never mistaken for the current one, in this process or after a restart.
public struct MorningPlanLedger {
    private let read: () -> String?
    private let write: (String?) -> Void
    private let makeID: () -> String

    public init(
        read: @escaping () -> String?,
        write: @escaping (String?) -> Void,
        makeID: @escaping () -> String = { UUID().uuidString }
    ) {
        self.read = read
        self.write = write
        self.makeID = makeID
    }

    /// The id of the plan that is current now.
    public var current: String? { read() }

    /// Starts a new plan. Returns its id and the id of the plan it replaces.
    public func begin() -> (id: String, retired: String?) {
        let retired = read()
        var id = makeID()
        while id == retired { id = makeID() }
        write(id)
        return (id, retired)
    }

    /// Ends the plan. Returns the id of the plan that ended.
    @discardableResult
    public func end() -> String? {
        let retired = read()
        write(nil)
        return retired
    }

    /// True when `carried` is the id of the plan that is current now.
    public func isCurrent(_ carried: String?) -> Bool {
        BriefingRules.shouldDeliver(planned: read(), carried: carried)
    }
}

/// The identifiers of the morning reminders. The bare prefix is the request of an older build.
public enum MorningReminders {
    public static let identifierPrefix = "bot.seira.companion.morning-briefing"

    public static func identifier(planId: String) -> String { "\(identifierPrefix).\(planId)" }

    public static func isMorning(_ identifier: String) -> Bool {
        identifier == identifierPrefix || identifier.hasPrefix(identifierPrefix + ".")
    }

    /// The morning identifiers in `identifiers` to take down. Only `keep` and identifiers of other
    /// notifications stay.
    public static func stale(_ identifiers: [String], keep: String?) -> [String] {
        identifiers.filter { isMorning($0) && $0 != keep }
    }
}

public enum BriefingRules {
    /// How long the server keeps a skip or a later undoable, in seconds.
    public static let undoWindow: TimeInterval = 30

    /// True when a reminder that carries the plan id `carried` belongs to the plan that is `planned` now.
    public static func shouldDeliver(planned: String?, carried: String?) -> Bool {
        guard let planned, let carried else { return false }
        return planned == carried
    }

    /// Whether a finished read reaches the shelf. A task that was cancelled still delivers the refusal of the
    /// brief (nil), and drops a deck that arrived late.
    public static func appliesRead(_ fresh: BriefingView?, cancelled: Bool) -> Bool {
        fresh == nil || !cancelled
    }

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
        do {
            return try await send(
                try makeRequest("POST", "/api/briefing/cards/\(cardId)", body: ["action": action.rawValue]),
                as: BriefingActionAnswer.self
            )
        } catch let APIError.status(code, _) where code == 403 {
            throw BriefingRefused()
        }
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

/// A runtime together with the number of times access ended when a request started. Access ends when the
/// computer refuses the token or the phone is unpaired, and that does not move the runtime generation.
public struct AccessBinding: Equatable, Sendable {
    public let runtime: RuntimeBinding
    public let access: Int

    public init(runtime: RuntimeBinding, access: Int) {
        self.runtime = runtime
        self.access = access
    }

    /// A string that differs for every pairing, runtime generation and access count. A view uses it as a key.
    public var identity: String {
        "\(runtime.connectionID ?? "")#\(runtime.generation)#\(access)"
    }

    /// True while this binding names the runtime the app serves now and access has not ended since.
    /// A nil `current` means no computer is paired, or access ended.
    public func isCurrent(against current: AccessBinding?) -> Bool {
        guard let current else { return false }
        return runtime.isCurrent(against: current.runtime) && access == current.access
    }
}

/// The scene state the app is in, as far as presence cares. The scene event itself decides which ping goes out.
public struct PresenceLifecycle: Equatable, Sendable {
    public private(set) var foreground = false

    public init() {}

    public mutating func sceneBecameActive() -> PresenceState {
        foreground = true
        return .active
    }

    public mutating func sceneLeft() -> PresenceState {
        foreground = false
        return .away
    }

    /// The ping to send when the computer becomes live, or nil when the app is not in the foreground.
    public func pingOnLive() -> PresenceState? { foreground ? .active : nil }

    /// True while `state` still matches the scene state.
    public func isWanted(_ state: PresenceState) -> Bool { state == (foreground ? .active : .away) }
}

/// A presence ping queued at a lifecycle event: its state, the runtime and access of that moment, and its place in line.
public struct PresenceTicket: Sendable {
    public let state: PresenceState
    public let binding: AccessBinding?
    fileprivate let sequence: Int
}

private actor SendGate {
    private var busy = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func enter() async {
        if busy {
            await withCheckedContinuation { waiters.append($0) }
        } else {
            busy = true
        }
    }

    func leave() {
        if waiters.isEmpty {
            busy = false
        } else {
            waiters.removeFirst().resume()
        }
    }
}

/// Tells the computer when the app comes to the foreground and when it leaves. A ticket is dropped when its runtime
/// or access has ended, when the scene state no longer matches, or when a newer ticket was queued since. Sends run
/// one at a time. A failed call is dropped, because a missed ping only makes the rhythm a little less exact.
public final class PresenceReporter: @unchecked Sendable {
    private let isServing: @Sendable (AccessBinding) async -> Bool
    private let isWanted: @Sendable (PresenceState) async -> Bool
    private let send: @Sendable (PresenceState, AccessBinding) async throws -> Void
    private let gate = SendGate()
    private let lock = NSLock()
    private var latest = 0

    public init(
        isServing: @escaping @Sendable (AccessBinding) async -> Bool,
        isWanted: @escaping @Sendable (PresenceState) async -> Bool,
        send: @escaping @Sendable (PresenceState, AccessBinding) async throws -> Void
    ) {
        self.isServing = isServing
        self.isWanted = isWanted
        self.send = send
    }

    /// Takes a place in line. Call it at the lifecycle event itself.
    public func ticket(_ state: PresenceState, for binding: AccessBinding?) -> PresenceTicket {
        lock.lock()
        defer { lock.unlock() }
        latest += 1
        return PresenceTicket(state: state, binding: binding, sequence: latest)
    }

    public func deliver(_ ticket: PresenceTicket) async {
        await gate.enter()
        await dispatch(ticket)
        await gate.leave()
    }

    private func dispatch(_ ticket: PresenceTicket) async {
        guard let binding = ticket.binding, isLatest(ticket) else { return }
        guard await isServing(binding), await isWanted(ticket.state), isLatest(ticket) else { return }
        do {
            try await send(ticket.state, binding)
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
    /// The action did not happen, or its runtime or access is gone. Nothing changed.
    case rejected
}

public struct BriefingActionNotDone: Error, Equatable, Sendable {
    public init() {}
}

/// The computer refused the brief for this phone. It says nothing about the pairing itself.
public struct BriefingRefused: Error, Equatable, Sendable {
    public init() {}
}

/// An access binding together with the generation of the brief. A refusal of the brief by the computer ends the
/// generation, so a binding of an older generation is never served again.
public struct BriefBinding: Equatable, Sendable {
    public let access: AccessBinding
    public let generation: Int

    public init(access: AccessBinding, generation: Int) {
        self.access = access
        self.generation = generation
    }

    /// A string that differs for every access binding and brief generation. A view uses it as a key.
    public var identity: String { "\(access.identity)#\(generation)" }
}

/// The deck on screen and the brief binding it came from. A read, an action, an undo and a notification plan
/// each start with `begin` and are taken only while that binding is still served: the runtime and access are
/// current, and the computer has not refused the brief since. A refusal ends the generation. Only a read that
/// starts after it can show a deck again, and that deck carries the new generation.
public struct BriefingShelf: Equatable, Sendable {
    public private(set) var view: BriefingView?
    public private(set) var shownFor: BriefBinding?
    public private(set) var generation = 0

    public init() {}

    /// The binding a read or an action that starts now works for.
    public func begin(_ access: AccessBinding) -> BriefBinding {
        BriefBinding(access: access, generation: generation)
    }

    /// True while `binding` is of the current generation and its access is the one the app serves.
    public func serves(_ binding: BriefBinding, current: AccessBinding?) -> Bool {
        binding.generation == generation && binding.access.isCurrent(against: current)
    }

    /// Shows `next` when `binding` is still served. Returns whether it was taken.
    /// A read that finds no deck means the computer closed the brief: that ends the generation.
    @discardableResult
    public mutating func show(_ next: BriefingView?, for binding: BriefBinding, current: AccessBinding?) -> Bool {
        guard serves(binding, current: current) else { return false }
        guard let next else {
            clear()
            return true
        }
        view = next
        shownFor = binding
        return true
    }

    /// Ends the generation after a refusal: clears its deck and rejects its pending answers.
    /// Returns whether the shelf took it.
    @discardableResult
    public mutating func refuse(_ binding: BriefBinding, current: AccessBinding?) -> Bool {
        guard serves(binding, current: current) else { return false }
        clear()
        return true
    }

    /// Ends the generation and clears the deck.
    public mutating func clear() {
        generation += 1
        view = nil
        shownFor = nil
    }

    /// Clears the deck when the access it came from is gone. Returns whether it cleared.
    @discardableResult
    public mutating func clearIfRetired(current: AccessBinding?) -> Bool {
        guard let shownFor, !shownFor.access.isCurrent(against: current) else { return false }
        clear()
        return true
    }

    public mutating func settle(
        _ answer: BriefingActionAnswer,
        action: BriefingAction,
        cardId: String,
        for binding: BriefBinding,
        current: AccessBinding?
    ) -> BriefingSettlement {
        guard serves(binding, current: current), answer.ok else { return .rejected }
        if let next = answer.view {
            show(next, for: binding, current: current)
            return .applied
        }
        if action == .undo { return .reread }
        if let view, shownFor == binding { show(view.without(cardId), for: binding, current: current) }
        return .applied
    }
}

import Combine
import Foundation

/// The four columns of the Board, in the order it shows them.
public enum BoardColumn: String, CaseIterable, Decodable, Sendable {
    case todo
    case working
    case needsYou = "needs-you"
    case done
}

public enum BoardCardState: String, Sendable {
    case queued
    case running
    case waitingTeammate = "waiting-teammate"
    case needsInput = "needs-input"
    case waitingOnYou = "waiting-on-you"
    case failed
    case completed
    case closed
    case open
    case scheduled
    case unassigned
}

/// Who moved a card to Done: a person with a name, or a bot.
public struct BoardCloser: Decodable, Equatable, Sendable {
    public var kind: String
    public var name: String?
    public var botId: String?

    public init(kind: String, name: String? = nil, botId: String? = nil) {
        self.kind = kind
        self.name = name
        self.botId = botId
    }
}

/// How many hand-offs of a goal are done, of those the person may see.
public struct BoardProgress: Decodable, Equatable, Sendable {
    public var done: Int
    public var total: Int

    public init(done: Int, total: Int) {
        self.done = done
        self.total = total
    }
}

/// One piece of work on the Board (`BoardCard` of the server's `shared/board.ts`), with the fields the list uses.
public struct BoardCard: Decodable, Equatable, Identifiable, Sendable {
    public var id: String
    public var column: BoardColumn
    /// Nil for a state this build does not know. The card still shows in its column.
    public var state: BoardCardState?
    /// Empty when the conversation has no title yet.
    public var title: String
    /// Empty for a todo that has no bot yet.
    public var botId: String
    /// The conversation to open. Absent for work that never reached one.
    public var threadId: String?
    public var question: String?
    public var error: String?
    public var closedBy: BoardCloser?
    /// Milliseconds since 1970.
    public var updatedAt: Double
    public var isTodo: Bool
    /// The automation a todo belongs to.
    public var routineId: String?
    /// The parent of the hand-offs of one goal.
    public var isGoal: Bool
    /// The goal that this card is a part of.
    public var parentCardId: String?
    /// Only on a goal.
    public var progress: BoardProgress?
    /// A conversation that made no progress for a day. The computer puts it in Needs you.
    public var isStuck: Bool
    /// A conversation in Working whose bot does nothing now.
    public var isIdle: Bool
    /// The bot's newest words.
    public var statusLine: String?

    public init(
        id: String,
        column: BoardColumn,
        state: BoardCardState? = nil,
        title: String = "",
        botId: String = "",
        threadId: String? = nil,
        question: String? = nil,
        error: String? = nil,
        closedBy: BoardCloser? = nil,
        updatedAt: Double = 0,
        isTodo: Bool = false,
        routineId: String? = nil,
        isGoal: Bool = false,
        parentCardId: String? = nil,
        progress: BoardProgress? = nil,
        isStuck: Bool = false,
        isIdle: Bool = false,
        statusLine: String? = nil
    ) {
        self.id = id
        self.column = column
        self.state = state
        self.title = title
        self.botId = botId
        self.threadId = threadId
        self.question = question
        self.error = error
        self.closedBy = closedBy
        self.updatedAt = updatedAt
        self.isTodo = isTodo
        self.routineId = routineId
        self.isGoal = isGoal
        self.parentCardId = parentCardId
        self.progress = progress
        self.isStuck = isStuck
        self.isIdle = isIdle
        self.statusLine = statusLine
    }

    private enum CodingKeys: String, CodingKey {
        case id, column, state, title, botId, threadId, question, error, closedBy, updatedAt, kind, routineId
        case parentCardId, children, stuck, idle, statusLine
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(String.self, forKey: .id)
        column = try container.decode(BoardColumn.self, forKey: .column)
        state = BoardCardState(rawValue: try container.decodeIfPresent(String.self, forKey: .state) ?? "")
        title = try container.decodeIfPresent(String.self, forKey: .title) ?? ""
        botId = try container.decodeIfPresent(String.self, forKey: .botId) ?? ""
        threadId = try container.decodeIfPresent(String.self, forKey: .threadId)
        question = try container.decodeIfPresent(String.self, forKey: .question)
        error = try container.decodeIfPresent(String.self, forKey: .error)
        closedBy = try? container.decodeIfPresent(BoardCloser.self, forKey: .closedBy)
        updatedAt = try container.decodeIfPresent(Double.self, forKey: .updatedAt) ?? 0
        let kind = try container.decodeIfPresent(String.self, forKey: .kind)
        isTodo = kind == "todo"
        isGoal = kind == "goal"
        routineId = try container.decodeIfPresent(String.self, forKey: .routineId)
        parentCardId = try? container.decodeIfPresent(String.self, forKey: .parentCardId)
        progress = try? container.decodeIfPresent(BoardProgress.self, forKey: .children)
        isStuck = (try? container.decodeIfPresent(Bool.self, forKey: .stuck)) ?? false
        isIdle = (try? container.decodeIfPresent(Bool.self, forKey: .idle)) ?? false
        statusLine = try? container.decodeIfPresent(String.self, forKey: .statusLine)
    }

    /// The one column the computer lets a person move this card to, or nil. Only a todo with a bot starts or goes
    /// back to To do, and a todo of an automation does neither. A goal has no move of its own.
    public var move: BoardColumn? {
        if isGoal { return nil }
        if column == .needsYou { return .done }
        guard isTodo, !botId.isEmpty, routineId == nil else { return nil }
        switch column {
        case .todo: return .working
        case .done: return .todo
        case .working, .needsYou: return nil
        }
    }

    /// The bot's question or the failure's own words, only while the card asks for them.
    public var detail: String? {
        let text: String?
        switch state {
        case .needsInput: text = question
        case .failed: text = error
        default: text = nil
        }
        let trimmed = text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? nil : trimmed
    }

    /// What a part of a goal says for itself: the question, the problem, or else the bot's newest words.
    public var words: String? {
        if let detail { return detail }
        let trimmed = statusLine?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? nil : trimmed
    }

    /// The conversation a tap opens, or nil when this phone does not list it.
    public func target(in state: CompanionState) -> NotificationTarget? {
        guard let target = NotificationTarget(botId: botId, threadId: threadId),
              target.listedOwner(in: state) != nil else { return nil }
        return target
    }

    /// The name of the person or bot that moved the card to Done, or nil when nobody is named.
    public func closerName(in state: CompanionState) -> String? {
        guard self.state == .closed, let closedBy else { return nil }
        let name = closedBy.kind == "bot" ? closedBy.botId.flatMap { state.bot($0)?.name } : closedBy.name
        return name?.isEmpty == false ? name : nil
    }
}

/// The answer of `GET /api/board`. A card this build cannot place, such as one in a new column, is left out.
public struct BoardView: Decodable, Equatable, Sendable {
    public var cards: [BoardCard]

    public init(cards: [BoardCard]) {
        self.cards = cards
    }

    private enum CodingKeys: String, CodingKey { case cards }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        cards = try container.decode([Lossy<BoardCard>].self, forKey: .cards).compactMap(\.value)
    }
}

extension CompanionClient {
    public func board() async throws -> BoardView {
        try await send(try makeRequest("GET", "/api/board", query: [URLQueryItem(name: "goals", value: "1")]), as: BoardView.self)
    }

    public func moveBoardCard(_ cardId: String, to column: BoardColumn) async throws {
        let body = ["cardId": cardId, "column": column.rawValue]
        try await send(try makeRequest("POST", "/api/board/move", body: body))
    }

    /// Sends a move without a card. A computer with the route answers 400 and changes nothing.
    public func askBoardMoveRoute() async throws {
        try await send(try makeRequest("POST", "/api/board/move", body: [:]))
    }
}

/// How one move of a card ended.
public enum BoardMoveOutcome: Equatable, Sendable {
    case moved
    /// The card is no longer on the Board.
    case gone
    /// `reason` holds the computer's own words, when it sent any.
    case failed(reason: String?)

    public init(error: Error) {
        guard let error = error as? APIError, case let .status(code, message) = error, !error.lacksRoute else {
            self = .failed(reason: nil)
            return
        }
        let words = message?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        self = code == 404 ? .gone : .failed(reason: words.isEmpty ? nil : words)
    }
}

/// The moves the list offers, with the cards on their way and the moves that failed.
public struct BoardMoves: Equatable, Sendable {
    public struct Failure: Equatable, Sendable {
        /// Where the card was when the move failed.
        public var column: BoardColumn
        public var reason: String?
        /// Counts the failed moves up, so that a read removes only those from before it.
        fileprivate var number: Int
    }

    /// False until the computer said that a phone may move cards.
    public fileprivate(set) var isOffered = false
    fileprivate var moving: Set<String> = []
    fileprivate var failures: [String: Failure] = [:]
    fileprivate var failed = 0

    public init() {}

    public func target(of card: BoardCard) -> BoardColumn? { isOffered ? card.move : nil }

    public func isMoving(_ card: BoardCard) -> Bool { moving.contains(card.id) }

    /// The failed move of a card that is still where it was.
    public func failure(of card: BoardCard) -> Failure? {
        guard isOffered, let failure = failures[card.id], failure.column == card.column else { return nil }
        return failure
    }

    fileprivate mutating func fail(_ card: BoardCard, reason: String?) {
        failed += 1
        failures[card.id] = Failure(column: card.column, reason: reason, number: failed)
    }
}

/// How one read of the Board ended.
public enum BoardAnswer: Equatable, Sendable {
    case view(BoardView)
    /// This computer has no Board for phones.
    case unavailable
    /// The computer has a Board, and this phone may not read it.
    case refused
    case failed

    /// A server without the route answers 404 to an owner's phone. To a client session it answers 403 and asks for
    /// the admin scope, because it asks that for every route it does not list. A server with the route asks only for
    /// the client scope.
    public init(error: Error) {
        guard let error = error as? APIError, case let .status(code, message) = error else {
            self = .failed
            return
        }
        switch code {
        case 404: self = .unavailable
        case 403: self = message?.hasPrefix("forbidden: this session lacks the admin scope") == true ? .unavailable : .refused
        default: self = .failed
        }
    }
}

/// What the Inbox shows of the Board.
public struct BoardState: Equatable, Sendable {
    public enum Problem: Equatable, Sendable {
        case refused, failed
    }

    /// Nil until the computer sent a Board.
    public private(set) var cards: [BoardCard]?
    public private(set) var problem: Problem?
    /// The computer said that it has no Board.
    public private(set) var isUnavailable = false
    /// The conversations that waited for the person on this phone when the read of `cards` started.
    public private(set) var askedWhenRead: Set<String> = []
    private var failedReads = 0
    private static let failedReadLimit = 3

    public init() {}

    /// Whether the number of things that need the person can be told. A computer that keeps failing to send its Board
    /// counts as one without a Board.
    public var isSettled: Bool { isAnswered || failedReads >= Self.failedReadLimit }

    /// Whether the computer said what is on its Board, or that this phone gets none.
    public var isAnswered: Bool { cards != nil || isUnavailable || problem == .refused }

    /// Whether the last read was lost and is worth another one. A Board that keeps failing is not asked for forever.
    public var wantsAnotherRead: Bool { problem == .failed && failedReads < Self.failedReadLimit }

    /// Whether the Inbox offers the Board: from the first answer on, unless the computer has none.
    public var isOffered: Bool { cards != nil || problem != nil }
    public var isEmpty: Bool { cards?.isEmpty == true }

    /// The cards that a column shows, in the order the computer sent them. A part of a goal shows on the page of its
    /// goal, and only a part whose goal is missing shows here.
    public func cards(in column: BoardColumn) -> [BoardCard] {
        let all = cards ?? []
        let goals = Set(all.filter(\.isGoal).map(\.id))
        return all.filter { card in
            card.column == column && (card.isGoal || card.parentCardId.map { !goals.contains($0) } ?? true)
        }
    }

    /// The number on a column. In Needs you, every part of a goal that needs the person counts.
    public func count(in column: BoardColumn) -> Int {
        column == .needsYou ? needsYouCards.count : cards(in: column).count
    }

    /// The Needs you column with the parts of each goal in place of the goal. A goal without such a part stands for itself.
    public var needsYouCards: [BoardCard] {
        cards(in: .needsYou).flatMap { card -> [BoardCard] in
            guard card.isGoal else { return [card] }
            let asking = parts(of: card.id).filter { $0.column == .needsYou }
            return asking.isEmpty ? [card] : asking
        }
    }

    public func goal(_ id: String) -> BoardCard? {
        cards?.first { $0.isGoal && $0.id == id }
    }

    /// The parts of one goal: those that need the person first, and the newest first among equals.
    public func parts(of goalId: String) -> [BoardCard] {
        let order: [BoardColumn] = [.needsYou, .working, .todo, .done]
        func rank(_ card: BoardCard) -> Int {
            card.isIdle ? order.count : order.firstIndex(of: card.column) ?? order.count
        }
        return (cards ?? [])
            .filter { !$0.isGoal && $0.parentCardId == goalId }
            .sorted { (rank($0), -$0.updatedAt) < (rank($1), -$1.updatedAt) }
    }

    /// How many parts of one goal need the person.
    public func needsYou(in goalId: String) -> Int {
        parts(of: goalId).filter { $0.column == .needsYou }.count
    }

    /// What the computer counted, or a count of the parts when it sent none.
    public func progress(of goal: BoardCard) -> BoardProgress {
        if let progress = goal.progress { return progress }
        let parts = self.parts(of: goal.id)
        return BoardProgress(done: parts.filter { $0.column == .done }.count, total: parts.count)
    }

    /// A failed read keeps the last cards, and does not bring back a Board that the computer said it does not have.
    /// `asked` holds the conversations that waited for the person when the read started.
    public mutating func take(_ answer: BoardAnswer, asked: Set<String> = []) {
        failedReads = answer == .failed ? min(failedReads + 1, Self.failedReadLimit) : 0
        switch answer {
        case let .view(view):
            cards = view.cards
            askedWhenRead = asked
            problem = nil
            isUnavailable = false
        case .unavailable:
            cards = nil
            problem = nil
            isUnavailable = true
        case .refused:
            cards = nil
            problem = .refused
            isUnavailable = false
        case .failed:
            if !isUnavailable { problem = .failed }
        }
    }
}

/// The Board of the computer the app serves. It is bound to one access binding at a time: nothing of another
/// computer or of an ended access is ever shown, and an answer that arrives after either changed is dropped.
@MainActor
public final class BoardModel: ObservableObject {
    @Published private var held = BoardState()
    @Published private var heldMoves = BoardMoves()

    private var bound: AccessBinding?
    private var started = 0
    private var applied = 0
    private var askedForMoves = false

    public init() {}

    public func state(for binding: AccessBinding?) -> BoardState {
        guard let binding, binding == bound else { return BoardState() }
        return held
    }

    public func moves(for binding: AccessBinding?) -> BoardMoves {
        guard let binding, binding == bound else { return BoardMoves() }
        return heldMoves
    }

    /// `asked` holds the conversations that wait for the person on this phone now. Returns the Board that this read got,
    /// also when a newer read replaced it; nil when it failed or the phone left the computer. A read that the person
    /// asked for (`byPerson`) removes the messages of the moves that failed before it started. Any other read keeps
    /// them, because the person may not have seen them.
    @discardableResult
    public func refresh(
        for binding: AccessBinding?,
        asked: Set<String> = [],
        byPerson: Bool = false,
        current: @MainActor () -> AccessBinding?,
        read: @MainActor () async throws -> BoardView
    ) async -> BoardView? {
        if bound != binding {
            bound = binding
            held = BoardState()
            heldMoves = BoardMoves()
            askedForMoves = false
        }
        guard let binding else { return nil }
        started += 1
        let ticket = started
        let failedBefore = heldMoves.failed
        let answer: BoardAnswer
        do {
            answer = .view(try await read())
        } catch {
            answer = BoardAnswer(error: error)
        }
        guard !Task.isCancelled, bound == binding, current() == binding else { return nil }
        if ticket > applied {
            applied = ticket
            var next = held
            next.take(answer, asked: asked)
            if next != held { held = next }
        }
        guard case let .view(view) = answer else { return nil }
        if byPerson, heldMoves.failures.values.contains(where: { $0.number <= failedBefore }) {
            heldMoves.failures = heldMoves.failures.filter { $0.value.number > failedBefore }
        }
        return view
    }

    /// Lets the next check ask again. What the computer said before stays until then.
    public func forgetMoveCheck() {
        askedForMoves = false
    }

    /// Asks once whether a phone may move cards, after the Board loaded. A check that got no clear answer is asked
    /// again.
    public func checkMoves(
        for binding: AccessBinding?,
        current: @MainActor () -> AccessBinding?,
        ask: @MainActor () async throws -> Void
    ) async {
        guard let binding, bound == binding, held.cards != nil, !askedForMoves else { return }
        askedForMoves = true
        var offered: Bool?
        do {
            try await ask()
        } catch let error as APIError {
            if error.lacksRoute { offered = false }
            if case .status(400, _) = error { offered = true }
        } catch {}
        guard bound == binding else { return }
        if let offered, current() == binding {
            heldMoves.isOffered = offered
        } else {
            askedForMoves = false
        }
    }

    /// Sends the one move of a card, then reads the Board again unless the move failed.
    public func move(
        _ card: BoardCard,
        for binding: AccessBinding?,
        current: @MainActor () -> AccessBinding?,
        send: @MainActor (String, BoardColumn) async throws -> Void,
        reread: @MainActor () async -> Void
    ) async {
        guard let binding, bound == binding, current() == binding,
              let column = heldMoves.target(of: card), !heldMoves.isMoving(card) else { return }
        heldMoves.moving.insert(card.id)
        heldMoves.failures[card.id] = nil
        defer { if bound == binding { heldMoves.moving.remove(card.id) } }
        let outcome: BoardMoveOutcome
        do {
            try await send(card.id, column)
            outcome = .moved
        } catch {
            guard bound == binding, current() == binding else { return }
            if (error as? APIError)?.lacksRoute == true { heldMoves.isOffered = false }
            outcome = BoardMoveOutcome(error: error)
        }
        guard bound == binding, current() == binding else { return }
        if case let .failed(reason) = outcome {
            heldMoves.fail(card, reason: reason)
        } else {
            await reread()
        }
    }
}

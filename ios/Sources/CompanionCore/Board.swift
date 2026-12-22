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

/// One piece of work on the Board (`BoardCard` of the server's `shared/board.ts`), with the fields a read-only list
/// shows.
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
        updatedAt: Double = 0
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
    }

    private enum CodingKeys: String, CodingKey {
        case id, column, state, title, botId, threadId, question, error, closedBy, updatedAt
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
        try await send(try makeRequest("GET", "/api/board"), as: BoardView.self)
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
    private var unavailable = false

    public init() {}

    /// Whether the Inbox offers the Board: from the first answer on, unless the computer has none.
    public var isOffered: Bool { cards != nil || problem != nil }
    public var isEmpty: Bool { cards?.isEmpty == true }

    /// The cards of one column, in the order the computer sent them.
    public func cards(in column: BoardColumn) -> [BoardCard] {
        (cards ?? []).filter { $0.column == column }
    }

    /// A failed read keeps the last cards, and does not bring back a Board that the computer said it does not have.
    public mutating func take(_ answer: BoardAnswer) {
        switch answer {
        case let .view(view):
            cards = view.cards
            problem = nil
            unavailable = false
        case .unavailable:
            cards = nil
            problem = nil
            unavailable = true
        case .refused:
            cards = nil
            problem = .refused
            unavailable = false
        case .failed:
            if !unavailable { problem = .failed }
        }
    }
}

/// The Board of the computer the app serves. It is bound to one access binding at a time: nothing of another
/// computer or of an ended access is ever shown, and an answer that arrives after either changed is dropped.
@MainActor
public final class BoardModel: ObservableObject {
    @Published private var held = BoardState()

    private var bound: AccessBinding?
    private var started = 0
    private var applied = 0

    public init() {}

    public func state(for binding: AccessBinding?) -> BoardState {
        guard let binding, binding == bound else { return BoardState() }
        return held
    }

    public func refresh(
        for binding: AccessBinding?,
        current: @MainActor () -> AccessBinding?,
        read: @MainActor () async throws -> BoardView
    ) async {
        if bound != binding {
            bound = binding
            held = BoardState()
        }
        guard let binding else { return }
        started += 1
        let ticket = started
        let answer: BoardAnswer
        do {
            answer = .view(try await read())
        } catch {
            answer = BoardAnswer(error: error)
        }
        guard !Task.isCancelled, ticket > applied, bound == binding, current() == binding else { return }
        applied = ticket
        held.take(answer)
    }
}

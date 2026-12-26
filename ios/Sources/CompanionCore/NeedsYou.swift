import Foundation

/// Everything that needs the person: the chats that wait for an answer, and the work of the Board's Needs you column.
/// The Inbox, its tab, the Board and the app icon all show `count`.
public struct NeedsYou: Equatable {
    /// The chats that wait for an answer.
    public let chats: [ChatUpdate]
    /// The questions and approvals beyond the first one of each conversation.
    public let moreAsks: Int
    /// The Board's cards that need the person, without the questions of `chats`.
    public let cards: [BoardCard]
    /// Those of `chats` that the Board has no question for, such as an approval in a group chat.
    public let chatsOffBoard: [ChatUpdate]
    /// Whether nothing needs the person for certain. False while a Board that was never read may hold something.
    public let isCaughtUp: Bool
    /// The cards whose question was answered since the Board was read.
    private let answered: Set<String>

    public var count: Int { chats.count + moreAsks + cards.count }

    public init(updates: [ChatUpdate], board: BoardState, moreAsks: Int = 0) {
        self.moreAsks = moreAsks
        chats = updates.filter { $0.kind == .needsYou }
        let asking = Set(chats.map(\.chat.threadId))
        let settled = board.askedWhenRead.subtracting(asking)
        var cards: [BoardCard] = []
        var onBoard: Set<String> = []
        var answered: Set<String> = []
        for card in board.needsYouCards {
            // A failure is its own item, also in a chat that asks something.
            guard card.state != .failed, let threadId = card.threadId else {
                cards.append(card)
                continue
            }
            if asking.contains(threadId) {
                onBoard.insert(threadId)
            } else if settled.contains(threadId) {
                answered.insert(card.id)
            } else {
                cards.append(card)
            }
        }
        self.cards = cards
        self.answered = answered
        chatsOffBoard = chats.filter { !onBoard.contains($0.chat.threadId) }
        isCaughtUp = chats.isEmpty && cards.isEmpty && board.isAnswered
    }

    public func isAnswered(_ card: BoardCard) -> Bool { answered.contains(card.id) }

    /// Whether a failed run of an automation is one of `cards`.
    public func lists(_ run: RoutineRun) -> Bool {
        cards.contains { $0.id == "routine:\(run.id)" }
    }
}

extension Frame {
    /// Whether work on the Board can have started or stopped to need the person.
    public var changesNeedsYou: Bool {
        switch self {
        case .notify: return true
        case let .runtime(event):
            return ["turn.started", "turn.completed", "runtime.error", "request.opened", "request.resolved"].contains(event.type)
        case let .unknown(kind): return kind == "todos" || kind == "routine.run"
        default: return false
        }
    }
}

extension StreamFrame {
    public var isTextDelta: Bool {
        guard case let .runtime(event) = frame else { return false }
        return event.type == "content.delta"
    }
}

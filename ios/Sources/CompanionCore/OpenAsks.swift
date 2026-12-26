import Foundation

/// `GET /api/inbox`, read for the asks alone. A row this build cannot read never breaks the others.
struct InboxResponse: Decodable {
    let rows: [Lossy<InboxRow>]
    /// The bot of the person's own inbox on a team server; nil on a desktop.
    let botId: String?

    var openAsks: OpenAsks {
        let waiting = rows.compactMap(\.value).filter { $0.kind == "ask" && $0.tab == "needs-you" }
        var words: [String: String] = [:]
        for row in waiting where row.card == nil {
            let text = (row.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if let threadId = row.origin?.threadId, !text.isEmpty, words[threadId] == nil { words[threadId] = text }
        }
        return OpenAsks(
            cards: waiting.compactMap { row in
                guard let card = row.card, card.isPending else { return nil }
                return OpenAsk(threadId: row.origin?.threadId, messageId: row.origin?.messageId ?? row.id, at: row.at, card: card)
            },
            words: words,
            // A team server lists only what was sent to the person's inbox, not the asks in their own chats.
            complete: botId == nil && rows.count < OpenAsks.maximumRows && rows.allSatisfy { $0.value != nil }
        )
    }
}

struct InboxRow: Decodable {
    struct Origin: Decodable {
        let threadId: String
        let messageId: String?
    }

    let id: String
    let kind: String
    let tab: String
    let text: String?
    let at: Double
    let origin: Origin?
    let card: OptionCard?
}

/// A card the computer lists as waiting for the person, also when the phone does not hold its chat.
public struct OpenAsk: Equatable, Sendable {
    /// The conversation that asked; nil when the person may not open it.
    public let threadId: String?
    public let messageId: String
    public let at: Double
    public let card: OptionCard

    public init(threadId: String?, messageId: String, at: Double, card: OptionCard) {
        self.threadId = threadId
        self.messageId = messageId
        self.at = at
        self.card = card
    }
}

/// What the computer says waits for the person. The desktop's Inbox shows the same list.
public struct OpenAsks: Equatable, Sendable {
    /// The computer sends no more rows than this.
    static let maximumRows = 200

    /// Newest first.
    public let cards: [OpenAsk]
    /// What a password, sign-in or connect card asks, by thread. Those are answered in the chat.
    public let words: [String: String]
    /// False when the list can miss an ask, so a card that is not in it can still wait.
    public let complete: Bool

    public init(cards: [OpenAsk] = [], words: [String: String] = [:], complete: Bool = true) {
        self.cards = cards
        self.words = words
        self.complete = complete
    }
}

/// What became of an answer to a card.
public enum AskResult: Equatable, Sendable {
    /// The computer took it. `closed` when the request no longer waited, so nothing used the answer.
    case taken(closed: Bool)
    /// Nothing arrived, so the card still waits.
    case failed(String)
    /// The request or the computer changed before the answer left, so the phone sent nothing.
    case notSent

    public var isTaken: Bool {
        if case .taken = self { return true }
        return false
    }
}

public enum AsksRead: Sendable { case loaded, unavailable, failed }

extension CompanionState {
    private static let maximumSettledAsks = 200
    private static let waitingOnYou = "waiting-on-you"

    /// Whether `card` still waits, as far as this phone knows.
    func waits(_ card: OptionCard?) -> Bool {
        guard let card, card.isPending, let requestId = card.requestId else { return false }
        return !settledAsks.contains(requestId) && !closedAsks.contains(requestId)
    }

    /// Every request the phone holds an unanswered card for.
    public func heldAsks() -> Set<String> {
        var held: Set<String> = []
        for threadId in pendingCardThreads {
            for message in messages[threadId] ?? [] where message.card?.isPending == true {
                if let requestId = message.card?.requestId { held.insert(requestId) }
            }
        }
        return held
    }

    /// The computer took an answer to `requestId`: the card stops waiting now, not when the patched message arrives. A
    /// missed patch would otherwise leave an answered card on the screen.
    public mutating func settleAsk(_ requestId: String, threadId: String) {
        settledAsks.removeAll { $0 == requestId }
        settledAsks.append(requestId)
        settledAsks.removeFirst(max(0, settledAsks.count - Self.maximumSettledAsks))
        guard !pendingApprovals.contains(where: { $0.threadId == threadId }) else { return }
        // The bot's next frame says what it does. Until then, it does not wait for the person any more.
        for index in bots.indices {
            guard let task = bots[index].tasks?.firstIndex(where: { $0.threadId == threadId && $0.activity == Self.waitingOnYou })
            else { continue }
            bots[index].tasks?[task].activity = nil
        }
    }

    /// Takes the computer's list. `held` are the requests the phone held when it asked: one of them that the list
    /// leaves out was answered, passed or expired, while a card that arrived since then still waits. `readAt` is when
    /// the phone asked.
    public mutating func takeOpenAsks(_ list: OpenAsks, held: Set<String>, readAt: Date = .distantPast) {
        openAsksReadAt = readAt
        let open = Set(list.cards.compactMap(\.card.requestId))
        let closed = (list.complete ? closedAsks.union(held) : closedAsks).subtracting(open)
        if closed != closedAsks { closedAsks = closed }
        if list != openAsks { openAsks = list }
    }

    /// The computer has no list for this phone, so the phone's own reading of the chats stands.
    public mutating func dropOpenAsks() {
        openAsks = nil
        closedAsks = []
    }

    /// The listed asks that no chat on the phone holds.
    func listedApprovals() -> [(threadId: String, message: Message)] {
        (openAsks?.cards ?? []).compactMap { ask in
            guard let threadId = ask.threadId, let requestId = ask.card.requestId, !settledAsks.contains(requestId),
                  messages[threadId]?.contains(where: { $0.card?.requestId == requestId }) != true
            else { return nil }
            var message = Message(id: ask.messageId, role: .bot, kind: .options, at: ask.at)
            message.card = ask.card
            return (threadId: threadId, message: message)
        }
    }

    /// The questions on `branch` that the person has written past, by the computer's rule: in a chat with one bot any
    /// later line passes them, in a room only a reply to the question does. Used without a complete list.
    static func passedQuestions(in branch: [Message], room: Bool) -> Set<String> {
        var passed: Set<String> = []
        var repliedTo: Set<String> = []
        var spoke = false
        for message in branch.reversed() {
            if message.role == .user {
                guard message.from == nil, message.via != "api" else { continue }
                spoke = true
                if let id = message.replyToId { repliedTo.insert(id) }
            } else if let card = message.card, card.requestType == "question" || card.questionRequest != nil,
                      room ? repliedTo.contains(message.id) : spoke {
                passed.insert(message.id)
            }
        }
        return passed
    }

    /// The chat that asks in `threadId`, also a conversation of a room that is not its current one.
    public func askingChat(forThread threadId: String) -> Chat? {
        if let chat = chat(forThread: threadId) { return chat }
        guard var room = rooms.first(where: { $0.tasks?.contains { $0.threadId == threadId } == true }) else { return nil }
        room.threadId = threadId
        return .room(room)
    }

    /// The open questions and approvals beyond the first one of each conversation.
    public func moreAsks() -> Int {
        let threads = pendingApprovals.map(\.threadId).filter { askingChat(forThread: $0) != nil }
        return threads.count - Set(threads).count
    }

    /// Every ask that waits, for the Inbox: a chat with two open cards has two rows here and one in `updates`. A chat
    /// that waits without a card (a password, a sign-in) comes last, with its words.
    public func decisions() -> [ChatUpdate] {
        let pending = pendingApprovals
        let asks = pending.compactMap { ask -> ChatUpdate? in
            guard let chat = askingChat(forThread: ask.threadId), let card = ask.message.card else { return nil }
            return ChatUpdate(chat: chat, kind: .needsYou, line: card.previewLine, card: card, messageId: ask.message.id)
        }
        return asks + asking(pendingApprovals: pending).filter { $0.card == nil }
    }

    /// The list must be this much newer than a notification to close it: the two can cross.
    static let freshNotification: TimeInterval = 30

    /// Whether the ask behind a notification has nothing left to ask. `listed` is false when another computer sent it,
    /// so this computer's list says nothing about it.
    public func isAskClosed(_ requestId: String, threadId: String, postedAt: Date, listed: Bool) -> Bool {
        if settledAsks.contains(requestId) || closedAsks.contains(requestId) { return true }
        let held = (messages[threadId] ?? []).compactMap(\.card).filter { $0.requestId == requestId }
        if !held.isEmpty { return !held.contains(where: \.isPending) }
        guard listed, let openAsks, openAsks.complete else { return false }
        return openAsksReadAt.timeIntervalSince(postedAt) > Self.freshNotification
            && !openAsks.cards.contains { $0.card.requestId == requestId }
    }
}

extension ChatUpdate {
    /// One request. A new request from the same chat is a new ask.
    public var askID: String { "\(id):\(card?.requestId ?? "")" }
}

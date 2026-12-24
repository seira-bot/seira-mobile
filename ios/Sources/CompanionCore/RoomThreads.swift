import Foundation

/// Threads in a room (seira#624). A room line may start a thread; the room
/// shows only the root with a reply count, and the thread view holds the
/// replies. The rules follow the desktop's `RoomThreadPill.tsx` and
/// `RoomThreadPanel.tsx`.
public enum RoomThreads {
    /// The kinds the computer accepts as a thread's first message.
    static let rootKinds: Set<Message.Kind> = [.text, .app, .widget]

    /// The one way to answer a message from its menu.
    public enum ReplyAction: Equatable, Sendable {
        /// Quote it above the composer.
        case quote
        /// Open the thread with this root.
        case thread(rootId: String)
    }

    /// A group chat has threads. A chat with one bot and a two-party channel have none.
    public static func hasThreads(_ chat: Chat) -> Bool {
        if case let .room(room) = chat { return room.dm != true }
        return false
    }

    /// How the menu of `message` offers to answer it, or nil when it cannot be answered.
    public static func replyAction(for message: Message, hasThreads: Bool, hasText: Bool) -> ReplyAction? {
        guard hasThreads else { return hasText ? .quote : nil }
        return canReplyInThread(message) ? .thread(rootId: rootId(for: message)) : nil
    }

    /// The room shows a thread reply only when the person also sent it to the room.
    public static func shownInRoom(_ message: Message) -> Bool {
        message.threadRootId == nil || message.alsoInRoom == true
    }

    /// The room's own lines. The same array when no line belongs to a thread,
    /// so a caller that compares transcripts by identity keeps doing so.
    public static func roomLines(_ messages: [Message]) -> [Message] {
        guard messages.contains(where: { !shownInRoom($0) }) else { return messages }
        return messages.filter(shownInRoom)
    }

    /// The thread replies among the loaded lines, per root, so a reply that
    /// arrived after the page loaded counts at once.
    public static func loadedReplies(_ messages: [Message]) -> [String: Int] {
        var counts: [String: Int] = [:]
        for message in messages {
            if let root = message.threadRootId { counts[root, default: 0] += 1 }
        }
        return counts
    }

    /// What the reply pill under a root shows: the computer's count, or the
    /// loaded replies when more have arrived since. Zero hides the pill.
    public static func replyCount(of message: Message, loaded: [String: Int]) -> Int {
        max(message.replyCount ?? 0, loaded[message.id] ?? 0)
    }

    /// The thread a reply to this line joins: the thread it is in, or its own.
    public static func rootId(for message: Message) -> String {
        message.threadRootId ?? message.id
    }

    /// A line a thread can start from or continue: a kind the computer
    /// accepts, with words.
    public static func canReplyInThread(_ message: Message) -> Bool {
        let hasText = !(message.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return rootKinds.contains(message.kind) && hasText
    }

    /// The thread's first message and its replies, in the order they were said.
    /// Only loaded lines count.
    public static func lines(rootId: String, in messages: [Message]) -> (root: Message?, replies: [Message]) {
        (messages.first { $0.id == rootId }, messages.filter { $0.threadRootId == rootId })
    }

    /// The body of a room send. `alsoInRoom` goes only with a thread and only
    /// when on, as the desktop sends it. A computer without room threads ignores both
    /// keys and posts the line in the room.
    public static func sendBody(text: String, threadRootId: String?, alsoInRoom: Bool) -> [String: Any] {
        var body: [String: Any] = ["text": text]
        guard let threadRootId, !threadRootId.isEmpty else { return body }
        body["threadRootId"] = threadRootId
        if alsoInRoom { body["alsoInRoom"] = true }
        return body
    }
}

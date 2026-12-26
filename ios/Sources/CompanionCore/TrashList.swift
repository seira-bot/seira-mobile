import Foundation

/// One deleted conversation of a bot or a group. `title` is nil when it has none.
public struct TrashedThread: Hashable, Sendable, Identifiable {
    public var isGroup: Bool
    public var ownerId: String
    public var ownerName: String
    public var threadId: String
    public var title: String?
    /// When the computer deletes it for good, in epoch milliseconds.
    public var purgeAt: Double

    public var id: String { threadId }

    public init(isGroup: Bool, ownerId: String, ownerName: String, threadId: String, title: String?, purgeAt: Double) {
        self.isGroup = isGroup
        self.ownerId = ownerId
        self.ownerName = ownerName
        self.threadId = threadId
        self.title = title
        self.purgeAt = purgeAt
    }

    /// Whole days left, rounded up, and never less than one, as on the desktop.
    public func daysLeft(now: Date) -> Int {
        let days = ((purgeAt - now.timeIntervalSince1970 * 1_000) / 86_400_000).rounded(.up)
        return Int(min(max(days, 1), 9_999))
    }

    /// The Trash of `GET /api/trash`, in the order of the computer, the last
    /// deleted first. A conversation that this app cannot read is left out. Nil
    /// when it can read nothing of the answer, so that this never looks like an
    /// empty Trash.
    public static func list(_ answer: [String: JSONValue]) -> [TrashedThread]? {
        guard case let .array(sent)? = answer["threads"] else { return nil }
        let threads = sent.compactMap(TrashedThread.init(value:))
        return threads.isEmpty && !sent.isEmpty ? nil : threads
    }

    private init?(value: JSONValue) {
        guard case let .object(fields) = value, case let .object(task)? = fields["task"],
              case let .string(kind)? = fields["kind"], kind == "bot" || kind == "room",
              case let .string(ownerId)? = fields["ownerId"], CompanionClient.validRouteID(ownerId),
              case let .string(ownerName)? = fields["ownerName"],
              case let .string(threadId)? = task["threadId"], CompanionClient.validRouteID(threadId),
              case let .number(purgeAt)? = fields["purgeAt"], purgeAt.isFinite
        else { return nil }
        var title: String?
        if case let .string(sent)? = task["title"], !sent.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            title = sent
        }
        self.init(
            isGroup: kind == "room", ownerId: ownerId, ownerName: ownerName, threadId: threadId, title: title,
            purgeAt: purgeAt
        )
    }
}

extension CompanionClient {
    /// The deleted conversations. Nil when this computer does not tell a phone,
    /// such as an older one.
    public func trash() async throws -> [TrashedThread]? {
        do {
            return TrashedThread.list(try await send(try makeRequest("GET", "/api/trash"), as: [String: JSONValue].self))
        } catch let APIError.status(code, _) where code == 403 || code == 404 {
            return nil
        }
    }

    /// Takes a conversation out of the Trash. The frame holds its bot or group,
    /// with the conversation back in it.
    public func restore(_ thread: TrashedThread) async throws -> Frame {
        guard Self.validRouteID(thread.ownerId), Self.validRouteID(thread.threadId) else { throw APIError.badURL }
        let owner = thread.isGroup ? "groups" : "bots"
        let request = try makeRequest("POST", "/api/\(owner)/\(thread.ownerId)/tasks/\(thread.threadId)/restore")
        if thread.isGroup { return .room(try await send(request, as: RoomResponse.self).group) }
        return .bot(try await send(request, as: BotResponse.self).bot)
    }
}

import Foundation

/// Whose answer a fleet is: the workspace and the signed-in person. Nil in `Fleet` when an older computer omits it.
public struct ServedFor: Decodable, Equatable, Sendable {
    public var environmentId: String
    public var sessionId: String?

    public init(environmentId: String, sessionId: String? = nil) {
        self.environmentId = environmentId
        self.sessionId = sessionId
    }

    private enum CodingKeys: String, CodingKey { case environmentId, sessionId }

    /// Throws unless the workspace is named and `sessionId` is present, as text or null.
    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        environmentId = try container.decode(String.self, forKey: .environmentId)
        sessionId = try container.decode(String?.self, forKey: .sessionId)
        if environmentId.isEmpty {
            throw DecodingError.dataCorruptedError(forKey: .environmentId, in: container, debugDescription: "empty")
        }
    }
}

/// Who a saved copy belongs to. A copy opens only for the same four values: another computer, workspace, person or
/// set of rights never sees it.
public struct SavedCopyOwner: Codable, Equatable, Sendable {
    public var connectionId: String
    public var environmentId: String
    public var person: String
    public var access: String

    /// Nil when the pairing is pinned to another environment: it never owns a copy of this one.
    public init?(connection: Connection, servedFor: ServedFor) {
        if let pinned = connection.serverEnvironmentId, pinned != servedFor.environmentId { return nil }
        connectionId = connection.id
        environmentId = servedFor.environmentId
        person = servedFor.sessionId.map { "session:\($0)" } ?? "owner"
        access = Self.access(of: connection)
    }

    static func access(of connection: Connection) -> String {
        (connection.serverScopes ?? []).sorted().joined(separator: " ")
    }
}

public enum SavedRowStatus: String, Codable, Sendable {
    case working, waiting, idle
}

public struct SavedRow: Codable, Equatable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var color: String?
    public var status = SavedRowStatus.idle
    public var unread = false
    public var room = false
}

public struct SavedSection: Codable, Equatable, Sendable {
    public var name: String?
    public var rows: [SavedRow]
}

public struct SavedMessage: Codable, Equatable, Identifiable, Sendable {
    public var id: String
    public var mine: Bool
    public var name: String
    public var color: String?
    public var text: String
    public var at: Double
}

public struct SavedChat: Codable, Equatable, Sendable {
    public var ownerId: String
    public var threadId: String
    public var name: String
    public var messages: [SavedMessage]
}

/// The last chat list and the last open chat, for the moments before the computer answers. Text only: no attachment,
/// picture, card, token or setting is ever part of it. It is shown read-only and never joins the live state.
public struct SavedCopy: Codable, Equatable, Sendable {
    static let currentFormat = 1
    static let maxMessages = 50
    /// Lengths count UTF-16 units, as Android does.
    static let maxText = 20_000
    static let maxRows = 500
    static let maxName = 200
    /// No whole copy can be larger than this in UTF-8, so a bigger file is damaged and is not read.
    static let maxBytes = 8 * 1024 * 1024

    public var format = SavedCopy.currentFormat
    public var owner: SavedCopyOwner
    /// Milliseconds since 1970.
    public var savedAt: Int64
    public var sections: [SavedSection]
    public var chat: SavedChat?

    public var rowIds: [String] { sections.flatMap { $0.rows.map(\.id) } }

    func encoded() throws -> Data { try JSONEncoder().encode(self) }

    /// The copy in `data`, or nil when any part of it is unreadable, too long or of another format.
    static func decode(_ data: Data) -> SavedCopy? {
        guard let copy = try? JSONDecoder().decode(SavedCopy.self, from: data), copy.isReadable else { return nil }
        return copy
    }

    private var isReadable: Bool {
        let ids = rowIds
        guard format == Self.currentFormat, sections.count <= Self.maxRows, ids.count <= Self.maxRows,
              Self.areUnique(ids), sections.allSatisfy({ Self.isName($0.name ?? "") }),
              sections.allSatisfy({ $0.rows.allSatisfy { Self.isName($0.name) } }) else { return false }
        guard let chat else { return true }
        return Self.isName(chat.name) && chat.messages.count <= Self.maxMessages
            && Self.areUnique(chat.messages.map(\.id))
            && chat.messages.allSatisfy { Self.isName($0.name) && $0.text.utf16.count <= Self.maxText }
    }

    private static func areUnique(_ ids: [String]) -> Bool {
        !ids.contains("") && Set(ids).count == ids.count
    }

    private static func isName(_ value: String) -> Bool { value.utf16.count <= maxName }
}

// MARK: - Making a copy

extension SavedCopy {
    /// What `state` shows now, for `owner`. The open chat is left out when its page is not loaded.
    public init(state: CompanionState, owner: SavedCopyOwner, savedAt: Int64) {
        self.owner = owner
        self.savedAt = savedAt
        sections = Self.sections(of: state)
        chat = Self.openChat(of: state)
    }

    private static func sections(of state: CompanionState) -> [SavedSection] {
        let shown = state.listed(advanced: true)
        let waiting = Set(state.pendingApprovals.map(\.threadId))
        let chief = shown.unsectionedChief.map { [$0] } ?? []
        let bots = chief + shown.pinnedBots + shown.unsectionedBots
        var sections = [SavedSection(
            rows: bots.map { row($0, waiting: waiting) } + shown.unsectionedChannels.map { row($0, waiting: waiting) }
        )]
        for section in shown.sidebarSections {
            let bots = (section.chiefs + section.bots).map { row($0, waiting: waiting) }
            let rooms = section.channels.map { row($0, waiting: waiting) }
            sections.append(SavedSection(name: name(section.name), rows: bots + rooms))
        }
        // Each row once and at most `maxRows` in all, so what is written can always be read back.
        var seen = Set<String>()
        for index in sections.indices {
            sections[index].rows = sections[index].rows.filter {
                !$0.id.isEmpty && seen.count < maxRows && seen.insert($0.id).inserted
            }
        }
        return sections.filter { !$0.rows.isEmpty }
    }

    private static func row(_ bot: Bot, waiting: Set<String>) -> SavedRow {
        let threads = (bot.tasks ?? []).map(\.threadId) + [bot.threadId]
        let working = bot.busy == true || bot.activity == "working" || bot.activity == "running"
        return SavedRow(
            id: bot.id,
            name: name(bot.name),
            color: clip(bot.color, to: maxName),
            status: threads.contains(where: waiting.contains) ? .waiting : working ? .working : .idle,
            unread: bot.unread
        )
    }

    private static func row(_ room: Room, waiting: Set<String>) -> SavedRow {
        let working = room.busyBotId != nil || room.working == true
        return SavedRow(
            id: room.id,
            name: name(room.name),
            status: waiting.contains(room.threadId) ? .waiting : working ? .working : .idle,
            unread: room.unread,
            room: true
        )
    }

    private static func openChat(of state: CompanionState) -> SavedChat? {
        guard let threadId = state.openThreadId, state.hasLoadedPage(forThread: threadId),
              let owner = ChatOwner(threadId: threadId, state: state) else { return nil }
        let chatName = name(owner.name)
        let pending = state.pendingEdits[threadId]?.placeholderId
        var seen = Set<String>()
        let messages = state.visibleTranscript(forThread: threadId).filter {
            $0.kind == .text && hasText($0) && !$0.id.isEmpty && $0.id != pending && seen.insert($0.id).inserted
        }
        return SavedChat(
            ownerId: owner.id,
            threadId: threadId,
            name: chatName,
            messages: messages.suffix(maxMessages).map { message in
                let mine = message.role == .user
                let color = message.from?.color ?? owner.color
                return SavedMessage(
                    id: message.id,
                    mine: mine,
                    name: mine ? "" : message.from.map { name($0.name) } ?? chatName,
                    color: mine ? nil : color.map { clip($0, to: maxName) },
                    text: text(message.text ?? ""),
                    at: message.at
                )
            }
        )
    }

    /// True while a visible bot or a room still owns the thread.
    static func hasChat(_ threadId: String, in state: CompanionState) -> Bool {
        ChatOwner(threadId: threadId, state: state) != nil
    }

    /// The visible bot or the room that owns a thread.
    private struct ChatOwner {
        let id: String
        let name: String
        let color: String?

        init?(threadId: String, state: CompanionState) {
            if let bot = state.bot(forThread: threadId), bot.hidden != true {
                (id, name, color) = (bot.id, bot.name, bot.color)
            } else if let room = state.rooms.first(where: { room in
                room.threadId == threadId || room.tasks?.contains { $0.threadId == threadId } == true
            }) {
                (id, name, color) = (room.id, room.name, nil)
            } else {
                return nil
            }
        }
    }

    private static func hasText(_ message: Message) -> Bool {
        message.text?.contains { !$0.isWhitespace } == true
    }

    private static let inlineData = TextPattern("data:[A-Za-z0-9.+/;=-]*;base64,[A-Za-z0-9+/=_-]+")
    private static let picture = TextPattern(#"!\[([^\]\n]{0,1000})\]\([^)\n]{0,4000}\)"#)
    private static let openPicture = TextPattern(#"!+\["#)

    private static func name(_ raw: String) -> String { clip(SecretRedaction.redact(raw), to: maxName) }

    /// Secrets out first, then inline data and picture addresses, then the length limit.
    static func text(_ raw: String) -> String {
        let clean = clip(inlineData.replacing(in: SecretRedaction.redact(raw)) { _ in "" }, to: maxText * 4)
        let named = picture.replacing(in: clean) { $0[1] }
        return clip(openPicture.replacing(in: named) { _ in "[" }, to: maxText)
    }

    private static func clip(_ value: String, to limit: Int) -> String {
        guard value.utf16.count > limit else { return value }
        let source = value as NSString
        return source.substring(to: UTF16.isLeadSurrogate(source.character(at: limit - 1)) ? limit - 1 : limit)
    }

    /// True when `state` no longer has something this copy holds: a chat that was deleted or hidden, or a message that
    /// was removed. Such a copy is replaced at once, not at the next interval.
    func hasLost(in state: CompanionState) -> Bool {
        var ids = Set(state.listed(advanced: true).bots.filter { $0.hidden != true }.map(\.id))
        ids.formUnion(state.rooms.filter { $0.dm != true }.map(\.id))
        if rowIds.contains(where: { !ids.contains($0) }) { return true }
        guard let chat else { return false }
        if !Self.hasChat(chat.threadId, in: state) { return true }
        guard state.hasLoadedPage(forThread: chat.threadId) else { return false }
        let current = Set(state.visibleTranscript(forThread: chat.threadId).filter(Self.hasText).map(\.id))
        return chat.messages.contains { !current.contains($0.id) }
    }
}

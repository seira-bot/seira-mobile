import Foundation

public enum BotAction: Hashable, Sendable {
    case newThread, pin, markUnread, markAllRead, move, duplicate, pause, pauseAll, copyID, sidebar, archive, deleteAll
}

/// Why Archive is off, in desktop's words.
public enum ArchiveBlock: Hashable, Sendable {
    case chief, last
}

/// Desktop's Archived bots: the bots taken off the list, by name.
public enum ArchivedBots {
    public static func of(_ bots: [Bot]) -> [Bot] {
        bots.filter { $0.hidden == true && ($0.movedTo == nil || $0.movedTo == .null) }.sorted { $0.name.lowercased() < $1.name.lowercased() }
    }
}

/// What the "Bot actions" group offers for one bot.
public enum BotActionRules {
    /// Every action, in order. Copy needs a conversation to name. Pausing is
    /// for an admin, and only once the phone knows who is paused. Delete all
    /// is for an admin, when the bot has two threads or more to delete.
    public static func visible(
        for bot: Bot, canAdminister: Bool = false, pause: PauseState? = nil, canDuplicate: Bool = false
    ) -> [BotAction] {
        var actions: [BotAction] = [.newThread, .pin, .markUnread, .markAllRead, .move]
        // An admin's row waits for the pause state, so a paused bot never shows it.
        let paused = pause?.held(bot.id) ?? canAdminister
        if canDuplicate, !paused, !isPersonal(bot) { actions.append(.duplicate) }
        if canAdminister, pause != nil { actions += [.pause, .pauseAll] }
        if !bot.threadId.isEmpty { actions.append(.copyID) }
        // The built-in bot is hidden from the sidebar, never archived.
        if isDefault(bot) { actions.append(.sidebar) } else if canAdminister { actions.append(.archive) }
        if canAdminister, deletableThreads(bot).count >= 2 { actions.append(.deleteAll) }
        return actions
    }

    /// The first row reads Unpin once the bot is pinned.
    public static func isPinned(_ bot: Bot) -> Bool { bot.pinned == true }

    public static func isChief(_ bot: Bot) -> Bool { bot.chiefOfStaff == true }

    public static func isDefault(_ bot: Bot) -> Bool { bot.defaultBot != nil && bot.defaultBot != .null }

    /// A person's own Seira, which the computer never copies.
    public static func isPersonal(_ bot: Bot) -> Bool {
        guard case let .object(fields)? = bot.defaultBot, case let .string(person)? = fields["person"] else { return false }
        return !person.isEmpty
    }

    /// Only the built-in bot can be off the sidebar; the server refuses the field on any other bot.
    public static func isOffSidebar(_ bot: Bot) -> Bool { isDefault(bot) && bot.sidebarHidden == true }

    /// Desktop keeps a Chief of Staff and the last active bot out of the archive.
    public static func archiveBlock(_ bot: Bot, bots: [Bot]) -> ArchiveBlock? {
        if isChief(bot) { return .chief }
        if bots.filter({ $0.hidden != true }).count <= 1 { return .last }
        return nil
    }

    /// The threads "Delete all threads" removes: every one but a routine's own runs.
    public static func deletableThreads(_ bot: Bot) -> [BotTask] {
        (bot.tasks ?? []).filter { $0.routineRunId == nil }
    }

    /// The computer keeps a running thread, so a fresh conversation starts only when none is running.
    public static func deleteAllStartsFresh(_ bot: Bot) -> Bool {
        deletableThreads(bot).allSatisfy { $0.activity != "working" && $0.busy != true }
    }

    /// A bot paused only with its department or with every bot is resumed
    /// from there, so its own Pause row is off and says why.
    public static func pauseHeldElsewhere(_ bot: Bot, _ pause: PauseState) -> Bool {
        !pause.pausedHere(bot.id) && pause.held(bot.id)
    }
}

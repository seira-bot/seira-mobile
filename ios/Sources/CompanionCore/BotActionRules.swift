import Foundation

public enum BotAction: Hashable, Sendable {
    case newThread, pin, chief, markUnread, markAllRead, move, duplicate, pause, pauseAll, copyID, archive, deleteAll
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
    /// Every action, in order. Copy needs a conversation to name. Chief of
    /// Staff and Duplicate are for an admin. Pausing is for an admin, and only
    /// once the phone knows who is paused. Delete all is for an admin, when
    /// the bot has two threads or more to delete.
    public static func visible(for bot: Bot, canAdminister: Bool = false, pause: PauseState? = nil) -> [BotAction] {
        var actions: [BotAction] = [.newThread, .pin]
        // The computer takes these from an admin pairing only.
        if canAdminister { actions.append(.chief) }
        actions += [.markUnread, .markAllRead, .move]
        if canAdminister { actions.append(.duplicate) }
        if canAdminister, pause != nil { actions += [.pause, .pauseAll] }
        if !bot.threadId.isEmpty { actions.append(.copyID) }
        // The built-in bot is hidden from the sidebar on desktop, never archived.
        if canAdminister, !isDefault(bot) { actions.append(.archive) }
        if canAdminister, deletableThreads(bot).count >= 2 { actions.append(.deleteAll) }
        return actions
    }

    /// The first row reads Unpin once the bot is pinned.
    public static func isPinned(_ bot: Bot) -> Bool { bot.pinned == true }

    public static func isChief(_ bot: Bot) -> Bool { bot.chiefOfStaff == true }

    public static func isDefault(_ bot: Bot) -> Bool { bot.defaultBot != nil && bot.defaultBot != .null }

    /// Desktop keeps a Chief of Staff and the last active bot out of the archive.
    public static func archiveBlock(_ bot: Bot, bots: [Bot]) -> ArchiveBlock? {
        if isChief(bot) { return .chief }
        if bots.filter({ $0.hidden != true }).count <= 1 { return .last }
        return nil
    }

    /// As on desktop, only an engine that can run other bots may become Chief of Staff. Removing is always allowed.
    public static func canMakeChief(_ bot: Bot, instances: [Instance]?) -> Bool {
        isChief(bot)
            || instances?.first(where: { $0.instanceId == bot.modelSelection.instanceId })?.capabilities?.agentsMcp == true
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

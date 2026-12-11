import Foundation

public enum BotAction: Hashable, Sendable {
    case newThread, pin, markUnread, markAllRead, move, pause, pauseAll, copyID, deleteAll
}

/// What the "Bot actions" group offers for one bot.
public enum BotActionRules {
    /// Every action, in order. Copy needs a conversation to name. Pausing is
    /// for an admin, and only once the phone knows who is paused. Delete all
    /// is for an admin, when the bot has two threads or more to delete.
    public static func visible(for bot: Bot, canAdminister: Bool = false, pause: PauseState? = nil) -> [BotAction] {
        var actions: [BotAction] = [.newThread, .pin, .markUnread, .markAllRead, .move]
        if canAdminister, pause != nil { actions += [.pause, .pauseAll] }
        if !bot.threadId.isEmpty { actions.append(.copyID) }
        if canAdminister, deletableThreads(bot).count >= 2 { actions.append(.deleteAll) }
        return actions
    }

    /// The first row reads Unpin once the bot is pinned.
    public static func isPinned(_ bot: Bot) -> Bool { bot.pinned == true }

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

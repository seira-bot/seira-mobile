import Foundation

public enum BotAction: Hashable, Sendable {
    case newThread, pin, markUnread, markAllRead, move, pause, pauseAll, copyID
}

/// What the "Bot actions" group offers for one bot.
public enum BotActionRules {
    /// Every action, in order. Copy needs a conversation to name. Pausing is
    /// for an admin, and only once the phone knows who is paused.
    public static func visible(for bot: Bot, canAdminister: Bool = false, pause: PauseState? = nil) -> [BotAction] {
        var actions: [BotAction] = [.newThread, .pin, .markUnread, .markAllRead, .move]
        if canAdminister, pause != nil { actions += [.pause, .pauseAll] }
        if !bot.threadId.isEmpty { actions.append(.copyID) }
        return actions
    }

    /// The first row reads Unpin once the bot is pinned.
    public static func isPinned(_ bot: Bot) -> Bool { bot.pinned == true }

    /// A bot paused only with its department or with every bot is resumed
    /// from there, so its own Pause row is off and says why.
    public static func pauseHeldElsewhere(_ bot: Bot, _ pause: PauseState) -> Bool {
        !pause.pausedHere(bot.id) && pause.held(bot.id)
    }
}

package bot.seira.companion.ui.profile

import bot.seira.companion.core.Bot
import bot.seira.companion.core.PauseState

internal enum class BotAction { NEW_THREAD, PIN, MARK_UNREAD, MARK_ALL_READ, MOVE, PAUSE, PAUSE_ALL, COPY_ID }

/** What the "Bot actions" group offers for one bot. */
internal object BotActionRules {
    /**
     * Every action, in order. Copy needs a conversation to name. Pausing is
     * for an admin, and only once the phone knows who is paused.
     */
    fun visible(bot: Bot, canAdminister: Boolean = false, pause: PauseState? = null): List<BotAction> = buildList {
        add(BotAction.NEW_THREAD)
        add(BotAction.PIN)
        add(BotAction.MARK_UNREAD)
        add(BotAction.MARK_ALL_READ)
        add(BotAction.MOVE)
        if (canAdminister && pause != null) {
            add(BotAction.PAUSE)
            add(BotAction.PAUSE_ALL)
        }
        if (bot.threadId.isNotBlank()) add(BotAction.COPY_ID)
    }

    /** The first row reads Unpin once the bot is pinned. */
    fun isPinned(bot: Bot): Boolean = bot.pinned == true

    /**
     * A bot paused only with its department or with every bot is resumed
     * from there, so its own Pause row is off and says why.
     */
    fun pauseHeldElsewhere(bot: Bot, pause: PauseState): Boolean = !pause.pausedHere(bot.id) && pause.held(bot.id)

    /** Same department, with no regard to case; empty is General. */
    fun sameDepartment(current: String, other: String): Boolean =
        current.trim().equals(other.trim(), ignoreCase = true)
}

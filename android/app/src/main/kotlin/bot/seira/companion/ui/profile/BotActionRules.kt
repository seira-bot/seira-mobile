package bot.seira.companion.ui.profile

import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotTask
import bot.seira.companion.core.PauseState
import bot.seira.companion.core.isDefaultBot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal enum class BotAction { NEW_THREAD, PIN, MARK_UNREAD, MARK_ALL_READ, MOVE, DUPLICATE, PAUSE, PAUSE_ALL, COPY_ID, SIDEBAR, ARCHIVE, DELETE_ALL }

/** Why Archive is off, in desktop's words. */
internal enum class ArchiveBlock { CHIEF, LAST }

/** What the "Bot actions" group offers for one bot. */
internal object BotActionRules {
    /**
     * Every action, in order. Copy needs a conversation to name. Pausing is
     * for an admin, and only once the phone knows who is paused.
     */
    fun visible(
        bot: Bot,
        canAdminister: Boolean = false,
        pause: PauseState? = null,
        canDuplicate: Boolean = false,
    ): List<BotAction> = buildList {
        add(BotAction.NEW_THREAD)
        add(BotAction.PIN)
        add(BotAction.MARK_UNREAD)
        add(BotAction.MARK_ALL_READ)
        add(BotAction.MOVE)
        // An admin's row waits for the pause state, so a paused bot never shows it.
        val paused = pause?.held(bot.id) ?: canAdminister
        if (canDuplicate && !paused && !isPersonal(bot)) add(BotAction.DUPLICATE)
        if (canAdminister && pause != null) {
            add(BotAction.PAUSE)
            add(BotAction.PAUSE_ALL)
        }
        if (bot.threadId.isNotBlank()) add(BotAction.COPY_ID)
        // The built-in bot is hidden from the sidebar, never archived.
        if (isDefault(bot)) add(BotAction.SIDEBAR) else if (canAdminister) add(BotAction.ARCHIVE)
        if (canAdminister && deletableThreads(bot).size >= 2) add(BotAction.DELETE_ALL)
    }

    /** The threads "Delete all threads" removes: every one but a routine's own runs. */
    fun deletableThreads(bot: Bot): List<BotTask> = bot.tasks.orEmpty().filter { it.routineRunId == null }

    /** The computer keeps a running thread, so a fresh conversation starts only when none is running. */
    fun deleteAllStartsFresh(bot: Bot): Boolean =
        deletableThreads(bot).all { it.activity != "working" && it.busy != true }

    fun isChief(bot: Bot): Boolean = bot.chiefOfStaff == true

    fun isDefault(bot: Bot): Boolean = bot.isDefaultBot

    /** A person's own Seira, which the computer never copies. */
    fun isPersonal(bot: Bot): Boolean {
        val person = (bot.defaultBot as? JsonObject)?.get("person") as? JsonPrimitive
        return !person?.contentOrNull.isNullOrEmpty()
    }

    /** Desktop keeps a Chief of Staff and the last active bot out of the archive. */
    fun archiveBlock(bot: Bot, bots: List<Bot>): ArchiveBlock? = when {
        isChief(bot) -> ArchiveBlock.CHIEF
        bots.count { it.hidden != true } <= 1 -> ArchiveBlock.LAST
        else -> null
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

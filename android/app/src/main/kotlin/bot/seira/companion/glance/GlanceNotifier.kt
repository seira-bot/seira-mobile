package bot.seira.companion.glance

import android.content.Context
import android.graphics.Bitmap
import androidx.core.app.NotificationManagerCompat
import bot.seira.companion.core.Bot
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Glance
import bot.seira.companion.core.GlanceBot
import bot.seira.companion.core.GlanceBudget
import bot.seira.companion.core.GlanceMemory
import bot.seira.companion.core.GlanceState
import bot.seira.companion.core.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps one Glance notification in step with the phone's own state. */
class GlanceNotifier(
    context: Context,
    private val state: StateFlow<CompanionState>,
    private val status: StateFlow<Session.Status>,
    private val avatarFor: suspend (Bot) -> Bitmap?,
    /** The mascot's head in the mood of the state, for a bot that has no photo. */
    private val mascotFor: suspend (Bot, GlanceState) -> Bitmap? = { _, _ -> null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext
    private val manager = NotificationManagerCompat.from(appContext)
    private val failedRequests = MutableStateFlow<Set<String>>(emptySet())
    private var memory = GlanceMemory()
    private val mascots = HashMap<String, Bitmap>()

    /** What the shown notification was built from. [UNKNOWN] makes the first cancel run. */
    private var shown: Any? = UNKNOWN
    private var postedAt: Long? = null

    fun budget(): GlanceBudget = GlanceNotification.budget(appContext.resources.configuration.fontScale)

    /** [token] is a request id, or a [failureToken] for a button that has no request. */
    fun markFailed(token: String) {
        failedRequests.update { it + token }
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            val changes: Flow<Triple<CompanionState, Session.Status, Set<String>>> =
                combine(state, status, failedRequests) { s, st, failed -> Triple(s, st, failed) }
            changes.collectLatest { (current, currentStatus, failed) ->
                var next: Long?
                do {
                    next = refresh(current, currentStatus, failed)
                    if (next != null) delay((next - now()).coerceAtLeast(0))
                } while (next != null)
            }
        }
    }

    private suspend fun refresh(current: CompanionState, currentStatus: Session.Status, failed: Set<String>): Long? {
        if (currentStatus !is Session.Status.Live || !manager.areNotificationsEnabled()) {
            memory = GlanceMemory()
            failedRequests.value = emptySet()
            clear()
            return null
        }
        val bots = Glance.bots(current)
        val waiting = bots.mapNotNull { it.ask?.requestId }.toSet() +
            bots.map { failureToken(it.botId, it.threadId, it.state) }
        if (failed.any { it !in waiting }) failedRequests.compareAndSet(failed, failed.intersect(waiting))
        val (nextMemory, view) = Glance.step(memory, bots, now(), Glance.digests(current))
        memory = nextMemory
        val focus = view.focus
        if (focus == null) {
            clear()
            return view.nextAt
        }
        val budget = budget()
        val others = view.entries.drop(1).take(CREW_MAX)
        val couldNotSend = focus.bot.ask?.requestId in failed ||
            failureToken(focus.bot.botId, focus.bot.threadId, focus.bot.state) in failed
        val avatar = current.bot(focus.bot.botId)?.let { bot ->
            withTimeoutOrNull(AVATAR_WAIT_MS) { avatarFor(bot) ?: cachedMascot(bot, focus.bot.state) }
        }
        val key = Content(focus.bot, others.map { it.bot }, budget, couldNotSend, avatar?.let(System::identityHashCode))
        if (key != shown) {
            val previous = shown as? Content
            val postedAt = postedAt
            if (previous != null && postedAt != null && previous.quiet() == key.quiet()) {
                val wait = postedAt + LINE_UPDATE_MS - now()
                if (wait > 0) delay(wait)
            }
            val notification = GlanceNotification.build(appContext, focus, avatar, budget, couldNotSend, others = others, now = now())
            try {
                manager.notify(GlanceNotification.TAG, GlanceNotification.NOTIFICATION_ID, notification)
                shown = key
                this.postedAt = now()
            } catch (_: SecurityException) {
                shown = UNKNOWN
            }
        }
        return view.nextAt
    }

    /** One picture per look and state, so an unchanged notification is not posted again. */
    private suspend fun cachedMascot(bot: Bot, state: GlanceState): Bitmap? {
        val key = listOf(bot.id, state, bot.name, bot.color, bot.mascotBody, bot.mascotAccessories).toString()
        mascots[key]?.let { return it }
        val made = mascotFor(bot, state) ?: return null
        if (mascots.size >= MASCOTS_MAX) mascots.clear()
        mascots[key] = made
        return made
    }

    private fun clear() {
        if (shown == null) return
        manager.cancel(GlanceNotification.TAG, GlanceNotification.NOTIFICATION_ID)
        shown = null
    }

    private data class Content(
        val bot: GlanceBot,
        val others: List<GlanceBot>,
        val budget: GlanceBudget,
        val couldNotSend: Boolean,
        val avatar: Int?,
    ) {
        /** The same notification but for the words that change as a bot works. */
        fun quiet() = copy(bot = bot.withoutLiveWords(), others = others.map { it.withoutLiveWords() })
    }

    companion object {
        private const val AVATAR_WAIT_MS = 1_500L
        private const val CREW_MAX = 2
        private const val MASCOTS_MAX = 24

        private fun GlanceBot.withoutLiveWords() = copy(line = "", activity = null, steps = null)

        /** Names a button that has no request id, such as Stop, so a failure can be shown once. */
        fun failureToken(botId: String, threadId: String, state: GlanceState): String = "$botId\n$threadId\n${state.name}"

        /** Android 8 and later drops notification updates past about 5 a second, and a dropped last update would leave a stale line. */
        const val LINE_UPDATE_MS = 1_000L
        private val UNKNOWN = Any()
    }
}

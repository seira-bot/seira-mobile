package bot.seira.companion.tile

import android.content.Context
import android.content.Intent
import bot.seira.companion.MainActivity
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Session
import bot.seira.companion.shortcuts.talkChief
import bot.seira.companion.ui.PendingThreadNavigation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The request that opens the chat with the chief of staff, from the tile, a
 * launcher shortcut or a widget.
 *
 * It only navigates. [MainActivity] is exported, so any app can send this
 * action, and a call uses the microphone and sends voice to a third party: the
 * call starts only from a tap inside the app, never from an intent.
 */
object TalkIntents {
    const val ACTION_TALK = "bot.seira.companion.action.TALK"
    const val CHIEF_WAIT_MS = 10_000L

    fun intent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_TALK
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    /** The Talk widget's tap: opens the chat, where a call button starts the call. */
    fun widgetIntent(context: Context): Intent = intent(context)

    /** The chief of staff once the roster is known; null when nothing is paired or no chief exists. */
    suspend fun awaitChief(session: Session, waitMs: Long = CHIEF_WAIT_MS): Bot? {
        session.awaitRestored()
        if (session.connection.value == null) return null
        return withTimeoutOrNull(waitMs) {
            session.state.map { it.talkChief() }.first { it != null }
        }
    }
}

/** Turns a TALK intent into navigation to the chat of the chief of staff. It never starts a call. */
class TalkRequestHandler(
    private val session: Session,
    private val navigation: PendingThreadNavigation,
    private val scope: CoroutineScope,
    private val chiefWaitMs: Long = TalkIntents.CHIEF_WAIT_MS,
) {
    fun handle(): Job = scope.launch {
        val chief = TalkIntents.awaitChief(session, chiefWaitMs) ?: return@launch
        navigation.offer(chief.id, chief.threadId, fresh = true)
    }
}

package bot.seira.companion.phoneapps

import android.content.Context
import bot.seira.companion.R
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.Session
import bot.seira.companion.shortcuts.talkChief
import bot.seira.companion.tile.TalkIntents
import bot.seira.companion.ui.LiveCallUi
import bot.seira.companion.ui.PendingThreadNavigation
import bot.seira.companion.widget.WidgetSnapshotStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The person answered a call that a bot set. The request stays in the memory of this process: MainActivity is exported,
 * so an intent to it must never start a call.
 */
internal object IncomingCallAnswer {
    private const val LIFETIME_MS = 60_000L
    private val _requests = MutableStateFlow(0L)
    val requests: StateFlow<Long> = _requests.asStateFlow()

    fun request(now: Long = System.currentTimeMillis()) {
        _requests.value = now
    }

    /** True once for a request that is still fresh. */
    fun take(request: Long, now: Long = System.currentTimeMillis()): Boolean =
        request != 0L && _requests.compareAndSet(request, 0L) && now - request <= LIFETIME_MS
}

/** Opens the chat of the chief of staff and starts the Live call there, the same way as the Talk button on Home. */
internal suspend fun openAnsweredCall(
    session: Session,
    navigation: PendingThreadNavigation,
    callUi: LiveCallUi,
    connectWaitMs: Long = 15_000L,
) {
    val chief = TalkIntents.awaitChief(session) ?: return
    navigation.offer(chief.id, chief.threadId, fresh = true)
    // Without a connection the call still starts: it then says what is wrong and offers Try again.
    withTimeoutOrNull(connectWaitMs) { session.status.first { it is Session.Status.Live } }
    callUi.request(chief.id)
}

/** The name on the ring screen. A phone that restarted without a connection has only the name in the widget snapshot. */
internal fun callerName(context: Context): String =
    (context.applicationContext as? SeiraApp)?.session?.state?.value?.talkChief()?.name?.takeIf { it.isNotBlank() }
        ?: WidgetSnapshotStore.forContext(context).read()?.chief?.name?.takeIf { it.isNotBlank() }
        ?: context.getString(R.string.app_name)

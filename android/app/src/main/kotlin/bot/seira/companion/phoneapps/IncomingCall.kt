package bot.seira.companion.phoneapps

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import bot.seira.companion.R
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.Connection
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.Session
import bot.seira.companion.shortcuts.talkChief
import bot.seira.companion.tile.TalkIntents
import bot.seira.companion.ui.LiveCallUi
import bot.seira.companion.ui.NotificationOpen
import bot.seira.companion.ui.PendingThreadNavigation
import bot.seira.companion.widget.WidgetSnapshotStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The person answered a call that a bot set. The request stays in the memory of this process: MainActivity is exported,
 * so an intent to it must never start a call.
 */
internal object IncomingCallAnswer {
    /** [connectionId] is the computer whose bot set the call. */
    data class Request(val connectionId: String, val at: Long)

    private const val LIFETIME_MS = 60_000L
    private val _requests = MutableStateFlow<Request?>(null)
    val requests: StateFlow<Request?> = _requests.asStateFlow()

    fun request(connectionId: String, now: Long = System.currentTimeMillis()) {
        _requests.value = Request(connectionId, now)
    }

    /** True once for a request that is still fresh. */
    fun take(request: Request, now: Long = System.currentTimeMillis()): Boolean =
        _requests.compareAndSet(request, null) && now - request.at <= LIFETIME_MS
}

/** Asks before an answered call makes another computer the active one. */
internal class CallSwitchQuestion {
    class Open(val computer: Connection, internal val answer: CompletableDeferred<Boolean>) {
        fun reply(yes: Boolean) {
            answer.complete(yes)
        }
    }

    private val _open = MutableStateFlow<Open?>(null)
    val open: StateFlow<Open?> = _open.asStateFlow()

    suspend fun ask(computer: Connection): Boolean {
        val question = Open(computer, CompletableDeferred())
        _open.value = question
        return try {
            question.answer.await()
        } finally {
            _open.compareAndSet(question, null)
        }
    }
}

/**
 * Opens the chat of the chief of staff on the computer whose bot set the call and starts the Live call there, the same
 * way as the Talk button on Home. When the phone uses another computer, [confirmSwitch] asks first. When the person
 * switches computers before the call starts, nothing starts.
 */
internal suspend fun openAnsweredCall(
    session: Session,
    navigation: PendingThreadNavigation,
    callUi: LiveCallUi,
    connectionId: String,
    confirmSwitch: suspend (Connection) -> Boolean,
    connectWaitMs: Long = 15_000L,
) {
    session.awaitRestored()
    if (session.connection.value?.id != connectionId) {
        val computer = session.connections.value.firstOrNull { it.id == connectionId } ?: return
        if (!confirmSwitch(computer) || !NotificationOpen.bindComputer(session, connectionId)) return
    }
    val runtime = session.runtimeBinding()?.takeIf { it.connectionId == connectionId } ?: return
    val chief = TalkIntents.awaitChief(session) ?: return
    if (!session.isCurrent(runtime)) return
    navigation.offer(chief.id, chief.threadId, fresh = true)
    // Without a connection the call still starts: it then says what is wrong and offers Try again.
    withTimeoutOrNull(connectWaitMs) {
        combine(session.status, session.runtimeEpoch) { status, _ -> status is Session.Status.Live || !session.isCurrent(runtime) }.first { it }
    }
    if (session.isCurrent(runtime)) callUi.request(chief.id, runtime)
}

@Composable
internal fun CallSwitchDialog(question: CallSwitchQuestion) {
    val open by question.open.collectAsState()
    val asked = open ?: return
    AlertDialog(
        onDismissRequest = { asked.reply(false) },
        title = { Text(stringResource(R.string.shell_switch_computer)) },
        text = { Text(stringResource(R.string.phone_call_switch_body, asked.computer.name)) },
        confirmButton = {
            TextButton(onClick = { asked.reply(true) }) { Text(stringResource(R.string.phone_call_switch)) }
        },
        dismissButton = {
            TextButton(onClick = { asked.reply(false) }) { Text(stringResource(R.string.mobile_cancel_77dfd213)) }
        },
    )
}

/** The other computer that set [call], or null when it is the one that the phone uses now. */
internal fun otherComputer(context: Context, call: PhoneReminder): Connection? {
    val session = (context.applicationContext as? SeiraApp)?.session ?: return null
    val active = session.connection.value ?: return null
    return session.connections.value.firstOrNull { it.id == call.connectionId && it.id != active.id }
}

/**
 * The name on the ring screen: the chief of staff, or the computer when the call is not from the active one. A phone
 * that restarted without a connection has only the name in the widget snapshot.
 */
internal fun callerName(context: Context, call: PhoneReminder): String =
    otherComputer(context, call)?.name?.takeIf { it.isNotBlank() }
        ?: (context.applicationContext as? SeiraApp)?.session?.state?.value?.talkChief()?.name?.takeIf { it.isNotBlank() }
        ?: WidgetSnapshotStore.forContext(context).read()?.chief?.name?.takeIf { it.isNotBlank() }
        ?: context.getString(R.string.app_name)

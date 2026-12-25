package bot.seira.companion.phoneapps

import android.content.Context
import android.os.SystemClock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import bot.seira.companion.R
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.Connection
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.Session
import bot.seira.companion.shortcuts.talkChief
import bot.seira.companion.ui.LiveCallUi
import bot.seira.companion.ui.NotificationOpen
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

    fun request(connectionId: String, now: Long = SystemClock.elapsedRealtime()) {
        _requests.value = Request(connectionId, now)
    }

    fun remaining(request: Request, now: Long = SystemClock.elapsedRealtime()): Long {
        val age = now - request.at
        return if (age in 0L until LIFETIME_MS) LIFETIME_MS - age else 0L
    }

    /** True once for a request that is still fresh. */
    fun take(request: Request, now: Long = SystemClock.elapsedRealtime()): Boolean =
        _requests.compareAndSet(request, null) && remaining(request, now) > 0L
}

/** Asks before an answered call makes another computer the active one. */
internal class CallSwitchQuestion {
    class Open(val computer: Connection, internal val answer: CompletableDeferred<Boolean>) {
        fun reply(yes: Boolean) {
            answer.complete(yes)
        }
    }

    val missed = MutableStateFlow<Connection?>(null)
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

internal enum class AnswerResult { OPENED, CANCELLED, MISSED }

internal suspend fun openAnsweredCall(
    session: Session,
    callUi: LiveCallUi,
    connectionId: String,
    confirmSwitch: suspend (Connection) -> Boolean,
    connectWaitMs: Long = 15_000L,
): AnswerResult {
    session.awaitRestored()
    if (session.connection.value?.id != connectionId) {
        val computer = session.connections.value.firstOrNull { it.id == connectionId } ?: run {
            session.actionError = NotificationOpen.COMPUTER_GONE_MESSAGE
            return AnswerResult.CANCELLED
        }
        val epoch = session.runtimeEpoch.value
        if (!confirmSwitch(computer) || epoch != session.runtimeEpoch.value) return AnswerResult.CANCELLED
        if (!NotificationOpen.bindComputer(session, connectionId)) return AnswerResult.CANCELLED
    }
    val access = session.accessBinding()?.takeIf { it.runtime.connectionId == connectionId }
        ?: return AnswerResult.MISSED
    val initialNavigator = callUi.navigator.value
    initialNavigator?.showComputer(connectionId)
    val initialDestination = initialNavigator?.current
    val ready = withTimeoutOrNull(connectWaitMs) {
        combine(
            session.status, session.state, session.runtimeEpoch, session.accessGeneration, callUi.navigator,
        ) { status, state, _, _, nav ->
            !session.isServing(access) || (nav != null && status is Session.Status.Live && state.talkChief() != null)
        }.first { it }
    }
    if (!session.isServing(access)) return AnswerResult.CANCELLED
    if (initialNavigator != null && (callUi.navigator.value !== initialNavigator || initialNavigator.current !== initialDestination)) {
        return AnswerResult.CANCELLED
    }
    if (ready != true || session.status.value !is Session.Status.Live) return AnswerResult.MISSED
    val chief = session.state.value.talkChief() ?: return AnswerResult.MISSED
    val nav = callUi.navigator.value ?: return AnswerResult.MISSED
    nav.showComputer(connectionId)
    val request = callUi.answer(chief, access, nav)
    try {
        val accepted = withTimeoutOrNull(connectWaitMs) {
            combine(
                callUi.requested, session.status, session.runtimeEpoch, session.accessGeneration,
                snapshotFlow { nav.current },
            ) { pending, status, _, _, destination ->
                pending !== request || status !is Session.Status.Live ||
                    !session.isServing(access) || destination !== request.destination
            }.first { it }
        }
        return when {
            !session.isServing(access) || nav.current !== request.destination -> AnswerResult.CANCELLED
            accepted == null || session.status.value !is Session.Status.Live -> AnswerResult.MISSED
            else -> AnswerResult.OPENED
        }
    } finally {
        callUi.consume(request)
    }
}

@Composable
internal fun CallSwitchDialog(question: CallSwitchQuestion) {
    val open by question.open.collectAsState()
    val missed by question.missed.collectAsState()
    val asked = open
    if (asked == null) {
        val computer = missed ?: return
        AlertDialog(
            onDismissRequest = { question.missed.value = null },
            title = { Text(stringResource(R.string.phone_call_missed, computer.name)) },
            confirmButton = {
                TextButton(onClick = {
                    if (question.missed.compareAndSet(computer, null)) IncomingCallAnswer.request(computer.id)
                }) { Text(stringResource(R.string.call_screen_try_again)) }
            },
            dismissButton = {
                TextButton(onClick = { question.missed.value = null }) { Text(stringResource(R.string.mobile_cancel_77dfd213)) }
            },
        )
        return
    }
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

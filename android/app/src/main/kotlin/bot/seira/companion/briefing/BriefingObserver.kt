package bot.seira.companion.briefing

import bot.seira.companion.core.BriefingAction
import bot.seira.companion.core.BriefingActionAnswer
import bot.seira.companion.core.BriefingRules
import bot.seira.companion.core.BriefingView
import bot.seira.companion.core.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Sets and clears the one local alarm for the next morning brief. */
interface MorningAlarmSink {
    fun schedule(at: Long)
    fun cancel()
}

/**
 * Keeps the deck the computer sent and plans the morning notification from it.
 * A null [view] means the computer has no deck for this phone, so the entry stays hidden.
 */
class BriefingObserver(
    private val load: suspend () -> Result<BriefingView?>,
    private val act: suspend (String, BriefingAction) -> Result<BriefingActionAnswer>,
    private val alarms: MorningAlarmSink,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val state = MutableStateFlow<BriefingView?>(null)

    val view: StateFlow<BriefingView?> = state.asStateFlow()

    constructor(session: Session, alarms: MorningAlarmSink) : this(
        load = session::loadBriefing,
        act = session::briefingAction,
        alarms = alarms,
    )

    fun start(scope: CoroutineScope, session: Session) {
        scope.launch {
            session.status.collectLatest { status ->
                when (status) {
                    Session.Status.Unpaired -> clear()
                    Session.Status.Live -> refresh()
                    else -> Unit
                }
            }
        }
    }

    /** Reads the deck again. A failed read keeps the deck and the alarm as they were. */
    suspend fun refresh() {
        load().onSuccess { fresh -> publish(fresh) }
    }

    /** Sends [action] for [cardId]. The deck becomes the one the computer answers with, or loses the card. */
    suspend fun perform(cardId: String, action: BriefingAction): Result<BriefingActionAnswer> {
        val result = act(cardId, action)
        result.onSuccess { answer ->
            val next = answer.view
            when {
                next != null -> publish(next)
                action == BriefingAction.UNDO -> refresh()
                else -> state.value?.let { publish(it.without(cardId)) }
            }
        }
        return result
    }

    fun clear() {
        publish(null)
    }

    private fun publish(next: BriefingView?) {
        state.value = next
        val at = BriefingRules.notifyAt(next, now())
        if (at != null) alarms.schedule(at) else alarms.cancel()
    }
}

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
 * Every read and every action is tied to the paired runtime that was current when it started. An answer from
 * a runtime that is gone is dropped, and a deck of a retired runtime is cleared together with its alarm.
 */
class BriefingObserver(
    private val load: suspend () -> Result<BriefingView?>,
    private val act: suspend (String, BriefingAction) -> Result<BriefingActionAnswer>,
    private val alarms: MorningAlarmSink,
    private val binding: () -> Session.RuntimeBinding?,
    private val isCurrent: (Session.RuntimeBinding) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var shownFor: Session.RuntimeBinding? = null
    private val state = MutableStateFlow<BriefingView?>(null)

    val view: StateFlow<BriefingView?> = state.asStateFlow()

    constructor(session: Session, alarms: MorningAlarmSink) : this(
        load = session::loadBriefing,
        act = session::briefingAction,
        alarms = alarms,
        binding = session::runtimeBinding,
        isCurrent = session::isCurrent,
    )

    fun start(scope: CoroutineScope, session: Session) {
        scope.launch {
            session.status.collectLatest { status ->
                when (status) {
                    Session.Status.Unpaired, Session.Status.Unauthorized -> clear()
                    Session.Status.Live -> refresh()
                    else -> Unit
                }
            }
        }
        scope.launch {
            session.runtimeEpoch.collect { clearIfRetired() }
        }
    }

    /** Reads the deck again. A failed read keeps the deck and the alarm as they were. */
    suspend fun refresh() {
        val bound = binding() ?: return clear()
        load().onSuccess { fresh -> publish(fresh, bound) }
    }

    /**
     * Sends [action] for [cardId]. The deck becomes the one the computer answers with, or loses the card.
     * An answer that says the action did not happen, or that comes from a retired runtime, is a failure
     * and changes nothing.
     */
    suspend fun perform(cardId: String, action: BriefingAction): Result<BriefingActionAnswer> {
        val bound = binding() ?: return Result.failure(IllegalStateException("not paired"))
        val result = act(cardId, action)
        val answer = result.getOrNull() ?: return result
        if (!isCurrent(bound)) return Result.failure(IllegalStateException("runtime changed"))
        if (!answer.ok) return Result.failure(IllegalStateException("not done"))
        val next = answer.view
        when {
            next != null -> publish(next, bound)
            action == BriefingAction.UNDO -> refresh()
            else -> synchronized(lock) {
                val shown = state.value
                if (shown != null && shownFor == bound) publish(shown.without(cardId), bound)
            }
        }
        return result
    }

    fun clear() {
        synchronized(lock) {
            shownFor = null
            apply(null)
        }
    }

    fun clearIfRetired() {
        synchronized(lock) {
            val shown = shownFor ?: return
            if (!isCurrent(shown)) clear()
        }
    }

    private fun publish(next: BriefingView?, bound: Session.RuntimeBinding) {
        synchronized(lock) {
            if (!isCurrent(bound)) return
            shownFor = if (next == null) null else bound
            apply(next)
        }
    }

    private fun apply(next: BriefingView?) {
        state.value = next
        val at = BriefingRules.notifyAt(next, now())
        if (at != null) alarms.schedule(at) else alarms.cancel()
    }
}

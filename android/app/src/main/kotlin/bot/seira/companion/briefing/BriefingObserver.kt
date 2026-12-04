package bot.seira.companion.briefing

import bot.seira.companion.core.BriefingAction
import bot.seira.companion.core.BriefingActionAnswer
import bot.seira.companion.core.BriefingRefused
import bot.seira.companion.core.BriefingRules
import bot.seira.companion.core.BriefingView
import bot.seira.companion.core.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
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

/** The deck on screen together with the runtime and access it came from. */
data class ShownDeck(val view: BriefingView, val binding: Session.AccessBinding)

/**
 * Keeps the deck the computer sent and plans the morning notification from it.
 * A null [view] means the computer has no deck for this phone, so the entry stays hidden.
 * Every read and every action is tied to the runtime and access that were current when it started, and the
 * screen hands back the binding of the deck it shows. An answer is dropped when that binding is no longer served:
 * the runtime changed, or access ended. A deck of such a binding is cleared together with its alarm, before any
 * new read starts. A refusal of the brief by the computer ends the binding for the brief only.
 */
class BriefingObserver(
    private val load: suspend (Session.AccessBinding) -> Result<BriefingView?>,
    private val act: suspend (Session.AccessBinding, String, BriefingAction) -> Result<BriefingActionAnswer>,
    private val alarms: MorningAlarmSink,
    private val binding: () -> Session.AccessBinding?,
    private val isServing: (Session.AccessBinding) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val state = MutableStateFlow<BriefingView?>(null)
    private val shown = MutableStateFlow<ShownDeck?>(null)
    private var refused: Session.AccessBinding? = null

    val view: StateFlow<BriefingView?> = state.asStateFlow()

    /** The deck with the binding it came from. Actions take their binding from here. */
    val deck: StateFlow<ShownDeck?> = shown.asStateFlow()

    constructor(session: Session, alarms: MorningAlarmSink) : this(
        load = session::loadBriefing,
        act = { bound, id, action -> session.briefingAction(bound, id, action) },
        alarms = alarms,
        binding = session::accessBinding,
        isServing = session::isServing,
    )

    fun start(scope: CoroutineScope, session: Session) {
        start(scope, session.status, session.runtimeEpoch, session.accessGeneration)
    }

    fun start(
        scope: CoroutineScope,
        status: Flow<Session.Status>,
        runtimeEpoch: Flow<Int>,
        accessGeneration: Flow<Int>,
    ) {
        scope.launch { accessGeneration.collect { clearIfRetired() } }
        scope.launch { runtimeEpoch.collect { clearIfRetired() } }
        scope.launch {
            status.collectLatest { current ->
                when (current) {
                    Session.Status.Unpaired, Session.Status.Unauthorized -> clear()
                    Session.Status.Live -> refresh()
                    else -> clearIfRetired()
                }
            }
        }
    }

    /** True while [bound] is still served. The screen asks before it opens anything for a deck. */
    fun serves(bound: Session.AccessBinding): Boolean =
        isServing(bound) && synchronized(lock) { refused != bound }

    /**
     * Reads the deck again. A retired deck and its alarm go first. A failed read keeps a deck that is still
     * served, with its alarm.
     */
    suspend fun refresh() {
        val bound = binding() ?: return clear()
        clearIfRetired()
        reread(bound)
    }

    private suspend fun reread(bound: Session.AccessBinding) {
        load(bound).onSuccess { fresh ->
            synchronized(lock) {
                if (!isServing(bound)) return@onSuccess
                refused = if (fresh == null) bound else null
                apply(fresh, bound)
            }
        }
    }

    /**
     * Sends [action] for [cardId] for the deck that [bound] came with. The deck becomes the one the computer
     * answers with, or loses the card. A binding that is no longer served is refused before anything is sent.
     * An answer that says the action did not happen, or that arrives after the binding ended, is a failure
     * and changes nothing.
     */
    suspend fun perform(bound: Session.AccessBinding, cardId: String, action: BriefingAction): Result<BriefingActionAnswer> {
        if (!serves(bound)) return Result.failure(IllegalStateException("not serving"))
        val result = act(bound, cardId, action)
        val answer = result.getOrNull() ?: return result.also { if (it.exceptionOrNull() is BriefingRefused) refuse(bound) }
        if (!serves(bound)) return Result.failure(IllegalStateException("not serving"))
        if (!answer.ok) return Result.failure(IllegalStateException("not done"))
        val next = answer.view
        when {
            next != null -> publish(next, bound)
            action == BriefingAction.UNDO -> reread(bound)
            else -> synchronized(lock) {
                val current = shown.value
                if (current != null && current.binding == bound) publish(current.view.without(cardId), bound)
            }
        }
        return result
    }

    private fun refuse(bound: Session.AccessBinding) {
        synchronized(lock) {
            if (!isServing(bound)) return
            refused = bound
            if (shown.value?.binding == bound) apply(null, null)
        }
    }

    fun clear() {
        synchronized(lock) {
            apply(null, null)
        }
    }

    fun clearIfRetired() {
        synchronized(lock) {
            val current = shown.value ?: return
            if (!isServing(current.binding)) clear()
        }
    }

    private fun publish(next: BriefingView?, bound: Session.AccessBinding) {
        synchronized(lock) {
            if (!isServing(bound) || refused == bound) return
            apply(next, bound)
        }
    }

    private fun apply(next: BriefingView?, bound: Session.AccessBinding?) {
        state.value = next
        shown.value = if (next != null && bound != null) ShownDeck(next, bound) else null
        val at = BriefingRules.notifyAt(next, now())
        if (at != null) alarms.schedule(at) else alarms.cancel()
    }
}

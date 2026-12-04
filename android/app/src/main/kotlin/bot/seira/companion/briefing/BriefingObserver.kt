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
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Sets and clears the one local alarm for the next morning brief. */
interface MorningAlarmSink {
    fun schedule(at: Long, generation: Int, connectionId: String? = null)

    /** The connection id stored with the saved plan, or null when there is none or it has no connection. */
    fun plannedConnection(): String?

    /** The connection id of the reminder that is shown, or null when none is known. Survives [cancel]. */
    fun postedConnection(): String?

    /** Takes down the reminder that is shown and forgets its connection. A saved plan stays. */
    fun withdrawPosted()

    /** Drops the alarm and its plan. A reminder that is already shown stays. */
    fun cancel()

    /** Drops the alarm and its plan, and takes down a reminder that is already shown. */
    fun withdraw()
}

/**
 * A session binding together with the generation of the brief. A refusal of the brief by the computer ends the
 * generation, so a binding of an older generation is never served again.
 */
data class BriefBinding(val access: Session.AccessBinding, val generation: Int)

/** The deck on screen together with the brief binding it came from. */
data class ShownDeck(val view: BriefingView, val binding: BriefBinding)

/**
 * Keeps the deck the computer sent and plans the morning notification from it.
 * A null [view] means the computer has no deck for this phone, so the entry stays hidden.
 * Every read and every action captures the brief binding that is current when it starts, and the screen hands
 * back the binding of the deck it shows. An answer is dropped when that binding is no longer served: the runtime
 * changed, access ended, or the computer refused the brief in between. A refusal ends the brief generation and
 * takes down the deck, the alarm and a shown reminder. Only a read that starts after the refusal can show a
 * deck again, and that deck carries the new generation.
 */
class BriefingObserver(
    private val load: suspend (Session.AccessBinding) -> Result<BriefingView?>,
    private val act: suspend (Session.AccessBinding, String, BriefingAction) -> Result<BriefingActionAnswer>,
    private val alarms: MorningAlarmSink,
    private val binding: () -> Session.AccessBinding?,
    private val isServing: (Session.AccessBinding) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
    /** The committed selected connection, which is known before the client and the runtime binding are ready. */
    private val activeConnection: () -> String? = { binding()?.runtime?.connectionId },
) {
    private val lock = Any()
    private val state = MutableStateFlow<BriefingView?>(null)
    private val shown = MutableStateFlow<ShownDeck?>(null)
    private var generation = 0

    @Volatile
    private var restoreReady = false

    val view: StateFlow<BriefingView?> = state.asStateFlow()

    /** The deck with the binding it came from. Actions take their binding from here. */
    val deck: StateFlow<ShownDeck?> = shown.asStateFlow()

    constructor(session: Session, alarms: MorningAlarmSink) : this(
        load = session::loadBriefing,
        act = { bound, id, action -> session.briefingAction(bound, id, action) },
        alarms = alarms,
        binding = session::accessBinding,
        isServing = session::isServing,
        activeConnection = { session.connection.value?.id },
    )

    fun start(scope: CoroutineScope, session: Session) {
        start(
            scope,
            session.status,
            session.restoreState,
            session.runtimeEpoch,
            session.accessGeneration,
            session.connection.map { it?.id },
        )
    }

    /**
     * The status of a session starts as [Session.Status.Unpaired] while the saved pairing is still being read, so
     * that value is not a loss. A loss that ends the plan is [Session.Status.Unauthorized], a refusal, or a
     * restore that finishes with no pairing.
     */
    fun start(
        scope: CoroutineScope,
        status: Flow<Session.Status>,
        restoreState: Flow<Session.RestoreState>,
        runtimeEpoch: Flow<Int>,
        accessGeneration: Flow<Int>,
        selectedConnection: Flow<String?> = emptyFlow(),
    ) {
        scope.launch {
            selectedConnection.collect { withdrawIfSwitched() }
        }
        scope.launch {
            var seen: Int? = null
            accessGeneration.collect { losses ->
                val previous = seen
                seen = losses
                if (previous != null && previous != losses) withdrawAfterLoss()
            }
        }
        scope.launch {
            runtimeEpoch.collect {
                clearIfRetired()
                withdrawIfSwitched()
            }
        }
        scope.launch {
            restoreState.collect {
                restoreReady = it is Session.RestoreState.Ready
                if (it is Session.RestoreState.Unpaired) clear()
                withdrawIfSwitched()
            }
        }
        scope.launch {
            status.collectLatest { current ->
                when (current) {
                    Session.Status.Unauthorized -> clear()
                    Session.Status.Live -> {
                        withdrawIfSwitched()
                        refresh()
                    }
                    else -> {
                        clearIfRetired()
                        withdrawIfSwitched()
                    }
                }
            }
        }
    }

    /** True while [bound] is still served. The screen asks before it opens anything for a deck. */
    fun serves(bound: BriefBinding): Boolean = synchronized(lock) { servesLocked(bound) }

    private fun servesLocked(bound: BriefBinding): Boolean = isServing(bound.access) && bound.generation == generation

    /**
     * Reads the deck again. A retired deck and its alarm go first. A failed read keeps a deck that is still
     * served, with its alarm.
     */
    suspend fun refresh() {
        clearIfRetired()
        val bound = binding() ?: return
        reread(bound, synchronized(lock) { generation })
    }

    private suspend fun reread(access: Session.AccessBinding, started: Int) {
        load(access).onSuccess { fresh ->
            synchronized(lock) {
                if (!isServing(access) || started != generation) return@onSuccess
                if (fresh == null) revoke() else apply(fresh, BriefBinding(access, started))
            }
        }
    }

    /**
     * Sends [action] for [cardId] for the deck that [bound] came with. The deck becomes the one the computer
     * answers with, or loses the card. A binding that is no longer served is refused before anything is sent.
     * An answer that says the action did not happen, or that arrives after the binding ended, is a failure
     * and changes nothing.
     */
    suspend fun perform(bound: BriefBinding, cardId: String, action: BriefingAction): Result<BriefingActionAnswer> {
        if (!serves(bound)) return Result.failure(IllegalStateException("not serving"))
        val result = act(bound.access, cardId, action)
        val answer = result.getOrNull() ?: return result.also { if (it.exceptionOrNull() is BriefingRefused) refuse(bound) }
        if (!serves(bound)) return Result.failure(IllegalStateException("not serving"))
        if (!answer.ok) return Result.failure(IllegalStateException("not done"))
        val next = answer.view
        when {
            next != null -> publish(next, bound)
            action == BriefingAction.UNDO -> reread(bound.access, bound.generation)
            else -> synchronized(lock) {
                val current = shown.value
                if (current != null && current.binding == bound) publish(current.view.without(cardId), bound)
            }
        }
        return result
    }

    private fun refuse(bound: BriefBinding) {
        synchronized(lock) {
            if (servesLocked(bound)) revoke()
        }
    }

    fun clear() {
        synchronized(lock) { revoke() }
    }

    /** A confirmed loss ends the saved plan even when no deck was shown. A deck that is served again keeps its plan. */
    private fun withdrawAfterLoss() {
        synchronized(lock) {
            if (shown.value == null) alarms.withdraw() else clearIfRetired()
        }
    }

    /**
     * Once the restore is done and the active connection is known, a saved plan and a shown reminder of another
     * computer end. While the restore is pending the
     * runtime epoch moves without any switch, so nothing is withdrawn.
     */
    private fun withdrawIfSwitched() {
        synchronized(lock) {
            if (!restoreReady) return
            val active = activeConnection() ?: return
            val posted = alarms.postedConnection()
            if (posted != null && posted != active) alarms.withdrawPosted()
            if (shown.value != null) return
            val planned = alarms.plannedConnection() ?: return
            if (active != planned) alarms.withdraw()
        }
    }

    fun clearIfRetired() {
        synchronized(lock) {
            val current = shown.value ?: return
            if (!isServing(current.binding.access)) revoke()
        }
    }

    private fun publish(next: BriefingView, bound: BriefBinding) {
        synchronized(lock) {
            if (!servesLocked(bound)) return
            apply(next, bound)
        }
    }

    private fun apply(next: BriefingView, bound: BriefBinding) {
        state.value = next
        shown.value = ShownDeck(next, bound)
        val at = BriefingRules.notifyAt(next, now())
        if (at != null) alarms.schedule(at, bound.generation, bound.access.runtime.connectionId) else alarms.cancel()
    }

    private fun revoke() {
        generation++
        state.value = null
        shown.value = null
        alarms.withdraw()
    }
}

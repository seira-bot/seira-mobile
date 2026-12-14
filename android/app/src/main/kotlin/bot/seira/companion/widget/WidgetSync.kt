package bot.seira.companion.widget

import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.Routine
import bot.seira.companion.core.RoutineSchedule
import bot.seira.companion.core.Session
import bot.seira.companion.ui.RoutineRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps the widget snapshot in step with the session: it writes the updates,
 * draws the faces, asks the widget to redraw, and clears everything on unpair.
 *
 * State arrives in [windowMs] windows. A working row whose line alone changed
 * republishes at most every 30 seconds, so a streaming turn does not redraw the
 * home screen on each batch.
 */
class WidgetSync(
    private val session: Session,
    private val store: WidgetSnapshotStore,
    private val detail: StateFlow<ActivityDetail>,
    private val installed: Flow<WidgetDemand>,
    private val faces: (List<WidgetSnapshot.Row>) -> Unit,
    private val refresh: suspend () -> Unit,
    private val freshness: WidgetFreshnessScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
    private val windowMs: Long = WINDOW_MS,
    private val routines: StateFlow<List<Routine>> = MutableStateFlow(emptyList()),
    private val prompts: StateFlow<List<WidgetSnapshot.Prompt>> = MutableStateFlow(emptyList()),
    private val clearPrompts: () -> Unit = {},
    private val scheduleText: (RoutineSchedule) -> String = { RoutineRules.scheduleSummary(it) },
) {
    private var lastWritten: WidgetSnapshot? = null
    private var lastDemand: WidgetDemand? = null
    private var sinceClock: WidgetSinceClock
    private var knownConnectionId: String?

    init {
        val saved = store.read()
        sinceClock = WidgetSinceClock(saved)
        knownConnectionId = saved?.connectionId
    }

    @OptIn(FlowPreview::class)
    suspend fun run() = coroutineScope {
        launch {
            session.restoreState
                .map { it is Session.RestoreState.Unpaired }
                .distinctUntilChanged()
                .collect { unpaired -> if (unpaired) clear() }
        }
        launch {
            combine(
                combine(session.connection, session.restoreState, session.status) { connection, restore, status ->
                    connection?.id?.takeIf { restore is Session.RestoreState.Ready } to (status is Session.Status.Live)
                }.distinctUntilChanged(),
                session.state,
                detail,
                routines,
                prompts,
            ) { (id, live), state, detail, routines, prompts -> Input(id, live, state, detail, routines, prompts) }
                .combine(installed) { input, demand -> input to demand }
                .sample(windowMs)
                .collect { (input, demand) ->
                    val id = input.connectionId ?: return@collect
                    if (!current(id)) return@collect
                    if (!input.live && knownConnectionId == id && input.state.bots.isEmpty()) return@collect
                    val changed = knownConnectionId?.let { it != id } == true
                    if (changed) {
                        clearPrompts()
                        sinceClock = WidgetSinceClock()
                    }
                    knownConnectionId = id
                    if (demand == WidgetDemand.TILE) {
                        val chief = input.state.widgetChief()
                        if (lastDemand != demand || lastWritten?.connectionId != id || lastWritten?.chief != chief) {
                            publish(WidgetSnapshot(clock(), id, chief = chief), demand)
                        }
                        return@collect
                    }
                    publish(
                        input.state.widgetSnapshot(
                            id, input.detail, clock(), sinceClock,
                            routines = input.routines, prompts = if (changed) emptyList() else input.prompts,
                            scheduleText = scheduleText,
                            includeRows = demand == WidgetDemand.UPDATES,
                        ),
                        demand,
                    )
                }
        }
    }

    private data class Input(
        val connectionId: String?,
        val live: Boolean,
        val state: bot.seira.companion.core.CompanionState,
        val detail: ActivityDetail,
        val routines: List<Routine>,
        val prompts: List<WidgetSnapshot.Prompt>,
    )

    private fun current(id: String) = session.connection.value?.id == id &&
        session.restoreState.value is Session.RestoreState.Ready

    private suspend fun publish(snapshot: WidgetSnapshot, demand: WidgetDemand) {
        if (lastDemand == demand && !snapshot.shouldReplace(lastWritten)) return
        try {
            if (demand == WidgetDemand.UPDATES) faces(snapshot.rows)
            if (!current(snapshot.connectionId)) return
            store.write(snapshot)
        } catch (_: Exception) {
            return
        }
        lastWritten = snapshot
        lastDemand = demand
        if (demand == WidgetDemand.TILE) {
            sinceClock = WidgetSinceClock()
            return
        }
        try {
            freshness.schedule(snapshot.writtenAt, clock())
            snapshot.routines.firstOrNull()?.let { freshness.scheduleAt(it.nextRunAt + ROUTINE_REDRAW_DELAY_MS, clock()) }
        } catch (_: Exception) {
        }
        redraw()
    }

    private suspend fun clear() {
        lastWritten = null
        lastDemand = null
        knownConnectionId = null
        sinceClock = WidgetSinceClock()
        clearPrompts()
        store.remove()
        redraw()
    }

    private suspend fun redraw() {
        try {
            refresh()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
    }

    companion object {
        const val WINDOW_MS = 400L
        private const val ROUTINE_REDRAW_DELAY_MS = 1_000L
    }
}

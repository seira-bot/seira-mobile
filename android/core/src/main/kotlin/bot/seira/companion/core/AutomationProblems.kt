package bot.seira.companion.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** A failed or missed run that nobody has looked at. [botId] is the bot of its automation. */
data class UnseenProblemRun(val id: String, val botId: String)

val RoutineRun.isProblem: Boolean get() = status == "failed" || status == "missed"

/** The problem runs with no [RoutineRun.seenAt] whose automation is still listed. A run of a deleted one never asks for attention. */
fun RoutinesResponse.unseenProblemRuns(): List<UnseenProblemRun> {
    val botOf = routines.associate { it.id to it.botId }
    return runs.filter { it.isProblem && it.seenAt == null }
        .mapNotNull { run -> botOf[run.routineId]?.let { UnseenProblemRun(run.id, it) } }
        .distinct()
}

/** The runs of an automation whose bot still exists, the rule of the desktop's dot. */
fun List<UnseenProblemRun>.ofBots(bots: List<Bot>): List<UnseenProblemRun> {
    val known = bots.mapTo(HashSet()) { it.id }
    return filter { it.botId in known }
}

/** The unseen problem runs of the active computer, and what this phone already marked as seen. */
internal class AutomationProblems {
    private val _unseen = MutableStateFlow<List<UnseenProblemRun>>(emptyList())
    val unseen: StateFlow<List<UnseenProblemRun>> = _unseen.asStateFlow()

    private var started = 0
    private var applied = 0
    private val sending = mutableSetOf<String>()

    /** A marked run, with the number of the last read that can still carry it as unseen. */
    private val marked = mutableMapOf<String, Int>()

    @Synchronized
    fun reset() {
        applied = started
        sending.clear()
        marked.clear()
        _unseen.value = emptyList()
    }

    @Synchronized
    fun startRead(): Int = ++started

    @Synchronized
    fun finishRead(read: Int, answer: RoutinesResponse) {
        if (read <= applied) return
        applied = read
        marked.values.removeAll { it < read }
        _unseen.value = answer.unseenProblemRuns().filter { it.id !in marked }
    }

    /**
     * Sends each unseen run of [bots] once. A run whose call failed stays unseen. When the computer does not answer,
     * the rest waits for the next time.
     */
    suspend fun markSeen(bots: List<Bot>, send: suspend (String) -> Unit) {
        for (run in unseen.value.ofBots(bots)) {
            if (!startMark(run.id)) continue
            var seen = false
            try {
                send(run.id)
                seen = true
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (error !is APIError.Status || error.isUnauthorized) return
            } finally {
                finishMark(run.id, seen)
            }
        }
    }

    @Synchronized
    private fun startMark(id: String): Boolean = _unseen.value.any { it.id == id } && sending.add(id)

    @Synchronized
    private fun finishMark(id: String, seen: Boolean) {
        if (!sending.remove(id) || !seen) return
        marked[id] = started
        _unseen.value = _unseen.value.filter { it.id != id }
    }
}

/** Whether an automation or one of its runs can have changed. */
internal val Frame.changesAutomations: Boolean
    get() = this is Frame.Unknown && (kind == "routine" || kind == "routine.run" || kind == "routine.deleted")

/** Reads the automations again when one changed, also while no screen shows them, so that the dot on their tab stays right. */
class AutomationsKeeper(private val session: Session) {
    suspend fun run() {
        combine(session.status, session.runtimeEpoch) { status, runtime -> (status is Session.Status.Live) to runtime }
            .distinctUntilChanged()
            .collectLatest { (live, _) ->
                if (!live) return@collectLatest
                session.automationSignals.collect {
                    var tries = 1
                    while (!session.refreshAutomations() && tries < MOST_TRIES) {
                        delay(REREAD_MILLIS * tries)
                        tries += 1
                    }
                    delay(REREAD_MILLIS)
                }
            }
    }

    private companion object {
        /** The shortest time between two reads. */
        const val REREAD_MILLIS = 2_000L

        const val MOST_TRIES = 3
    }
}

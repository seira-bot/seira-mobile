package bot.seira.companion.core

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** What the department menu says after a pause or a resume. */
sealed interface DepartmentPauseNote {
    data object Paused : DepartmentPauseNote

    /** The pause holds, and some work may not have stopped. The same request tries again. */
    data object MayStillRun : DepartmentPauseNote

    data object Resumed : DepartmentPauseNote

    /** The department is resumed, and [bots] of its bots were also paused by themselves. */
    data class ResumedSomeHeld(val bots: Int) : DepartmentPauseNote

    /** The department is resumed, and every bot is still paused. */
    data object ResumedAllHeld : DepartmentPauseNote

    data object PauseFailed : DepartmentPauseNote

    data object ResumeFailed : DepartmentPauseNote

    /** The request failed, and the state could not be read after it. */
    data object Unknown : DepartmentPauseNote

    val failed: Boolean get() = this == PauseFailed || this == ResumeFailed || this == Unknown
}

/** [paused] is null until the computer has said what is paused; the menu then has no row. */
data class DepartmentPauseView(
    val department: String? = null,
    val paused: Boolean? = null,
    val busy: Boolean = false,
    val note: DepartmentPauseNote? = null,
)

/**
 * The Pause or Resume row of a department's menu. It shows only what the computer said, never a state that was
 * only asked for. Call it from one thread.
 */
class DepartmentPause(
    /** What is paused, or null when it cannot be read. */
    private val load: suspend () -> PauseState?,
    /** Pauses or resumes one department, or null when no usable answer came. */
    private val change: suspend (department: String, paused: Boolean) -> PauseState?,
    private val botIdsOf: (department: String) -> List<String>,
) {
    private val _view = MutableStateFlow(DepartmentPauseView())
    val view: StateFlow<DepartmentPauseView> = _view.asStateFlow()

    /** Grows with every read and every answer, so that an older read cannot replace what came after it. */
    private var version = 0
    private var shown: String? = null

    /** What the person has not seen yet, because the menu closed before the answer came. */
    private val unseen = mutableMapOf<String, DepartmentPauseNote>()

    /** Reads the state for the menu of [department]. */
    suspend fun open(department: String) {
        shown = department
        val current = _view.value
        if (current.busy && current.department == department) return
        val missed = unseen.remove(department)?.takeIf { it.failed || it == DepartmentPauseNote.MayStillRun }
        _view.value = DepartmentPauseView(department, busy = current.busy, note = missed)
        val mine = ++version
        val state = load()
        if (mine != version) return
        show(state)
        if (_view.value.paused == false && missed == DepartmentPauseNote.MayStillRun) {
            _view.value = _view.value.copy(note = null)
        }
    }

    /** The menu is closed. An answer that comes now is kept for the next time it opens. */
    fun close() {
        shown = null
    }

    /** A confirmed request runs to its end, also when the screen goes away. */
    suspend fun set(department: String, paused: Boolean) {
        if (_view.value.busy) return
        _view.value = _view.value.copy(busy = true, note = null)
        try {
            withContext(NonCancellable) {
                val answer = change(department, paused)
                val state = answer ?: load()
                version++
                show(state)
                val note = noteFor(department, paused, state, answered = answer != null)
                if (_view.value.department == department) _view.value = _view.value.copy(note = note)
                if (shown != department) unseen[department] = note
            }
        } finally {
            _view.value = _view.value.copy(busy = false)
        }
    }

    private fun show(state: PauseState?) {
        val department = _view.value.department ?: return
        _view.value = _view.value.copy(paused = state?.departments?.contains(department))
    }

    private fun noteFor(department: String, paused: Boolean, state: PauseState?, answered: Boolean): DepartmentPauseNote {
        if (state == null) return DepartmentPauseNote.Unknown
        if ((department in state.departments) != paused) {
            return if (paused) DepartmentPauseNote.PauseFailed else DepartmentPauseNote.ResumeFailed
        }
        if (paused) {
            // Without an answer, nothing says that the running work stopped.
            return if (!answered || state.mayStillRun > 0) DepartmentPauseNote.MayStillRun else DepartmentPauseNote.Paused
        }
        if (state.everyBotPaused) return DepartmentPauseNote.ResumedAllHeld
        val held = botIdsOf(department).count(state::pausedHere)
        return if (held > 0) DepartmentPauseNote.ResumedSomeHeld(held) else DepartmentPauseNote.Resumed
    }
}

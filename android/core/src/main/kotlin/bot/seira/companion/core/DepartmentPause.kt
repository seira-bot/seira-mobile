package bot.seira.companion.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    private var changes = 0

    /** Reads the state for the menu of [department]. */
    suspend fun open(department: String) {
        val current = _view.value
        if (current.busy && current.department == department) return
        _view.value = DepartmentPauseView(department, busy = current.busy)
        val seen = changes
        val state = load()
        if (seen == changes) show(state)
    }

    suspend fun set(department: String, paused: Boolean) {
        if (_view.value.busy) return
        _view.value = _view.value.copy(busy = true, note = null)
        try {
            changes++
            val answer = change(department, paused)
            val state = answer ?: load()
            changes++
            show(state)
            if (_view.value.department == department) {
                _view.value = _view.value.copy(note = noteFor(department, paused, state, answered = answer != null))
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

package bot.seira.companion.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The line under the name of a picker row. */
enum class WorkspaceStatus { NONE, OPEN, WAITING, UNAVAILABLE }

/** One row of the picker. [WorkspacePickerState.opens] says whether a tap on it opens the workspace. */
data class WorkspaceRow(
    val workspace: PhoneWorkspace,
    val status: WorkspaceStatus,
)

object WorkspacePicker {
    fun currentId(workspaces: List<PhoneWorkspace>): String? = workspaces.firstOrNull { it.current }?.id

    fun isWaiting(workspaces: List<PhoneWorkspace>): Boolean =
        workspaces.any { it.availability == WorkspaceAvailability.WAITING }

    /** The rows of the picker. */
    fun rows(workspaces: List<PhoneWorkspace>): List<WorkspaceRow> =
        WorkspacePolicy.normalized(workspaces).map { workspace ->
            val status = when {
                workspace.current -> WorkspaceStatus.OPEN
                workspace.availability == WorkspaceAvailability.UNAVAILABLE -> WorkspaceStatus.UNAVAILABLE
                workspace.availability == WorkspaceAvailability.WAITING -> WorkspaceStatus.WAITING
                else -> WorkspaceStatus.NONE
            }
            WorkspaceRow(workspace, status)
        }

    /** The name a row shows next to "Waiting for"; null when the computer named nobody. */
    fun waitingFor(workspace: PhoneWorkspace): String? = workspace.waitingFor?.trim()?.takeIf { it.isNotEmpty() }
}

/** What the picker model reads from the session. Every call names the pairing it is for. */
interface WorkspaceSource {
    /**
     * The list, or null when the computer offers no picker (404, or 403 for a pairing that may not read it). It throws
     * when [pairingId] is not the active pairing, before or after the read: a list of another computer is never returned.
     */
    suspend fun workspaces(pairingId: String): List<PhoneWorkspace>?

    /**
     * The computer now serves another workspace: drop what the old one showed and read the new one. A stale pairing does
     * nothing. [environmentId] is the identity of the new workspace, or null when the list does not say.
     */
    suspend fun workspaceChanged(pairingId: String, environmentId: String?)

    /**
     * Whether this phone may ask for a switch. Security invariant: only for a pairing with a pinned key, whose traffic
     * goes through the encrypted session.
     */
    fun canOpen(pairingId: String): Boolean

    /**
     * Asks the computer to open [workspaceId]. When this returns [WorkspaceSwitchResult.Switched], the phone already
     * dropped what the old workspace showed. It throws when a request fails and when [pairingId] is not the active pairing.
     * With [now], the computer stops the work that the workspace waits for.
     */
    suspend fun openWorkspace(pairingId: String, workspaceId: String, now: Boolean = false): WorkspaceSwitchResult

    /** Cancels the switch of this phone to [workspaceId] that waits, and no other switch. It answers as [openWorkspace]. */
    suspend fun cancelSwitch(pairingId: String, workspaceId: String): WorkspaceSwitchResult

    /** Whether the computer can cancel the switch of this phone that waits. */
    fun canCancelSwitch(pairingId: String): Boolean

    /** Reads the switch of this phone that waits, as [openWorkspace] answers. Null when none waits. */
    suspend fun finishSwitch(pairingId: String): WorkspaceSwitchResult?

    /** The workspace of the switch of this phone that waits, or null. */
    fun switchTarget(pairingId: String): String?
}

/** Why a workspace that the person picked did not open. */
enum class WorkspaceNotice { NOT_ALLOWED, GONE, UNAVAILABLE, NOT_STARTED_YET, CANCELLED, SUPERSEDED, ENDED, UNCONFIRMED, FAILED }

data class WorkspacePickerState(
    val workspaces: List<PhoneWorkspace> = emptyList(),
    /** Whether this pairing may open a workspace. Without it the picker is read-only. */
    val canOpen: Boolean = false,
    /** The workspace that this phone asked for, until the computer opened it or ended the switch. */
    val opening: String? = null,
    /** Whether the computer can cancel the switch to [opening]. */
    val canCancel: Boolean = false,
    /** True until the computer answers the request itself. It can answer that the switch waits. */
    val asking: Boolean = false,
    /** How many switches of this phone finished. The sheet closes on each one. */
    val finished: Int = 0,
    val notice: WorkspaceNotice? = null,
) {
    /** One entry, or none, gets no picker. */
    val visible: Boolean get() = WorkspacePolicy.showsPicker(workspaces)
    val rows: List<WorkspaceRow> get() = WorkspacePicker.rows(workspaces)
    val current: PhoneWorkspace? get() = WorkspacePolicy.normalized(workspaces).firstOrNull { it.current }

    /** A notice stays readable when the list has nothing to pick any more. */
    val showsSheet: Boolean get() = visible || notice != null

    /** True while a switch waits, so the sheet reads the list again until it ends. */
    val polling: Boolean get() = opening != null || (visible && WorkspacePicker.isWaiting(workspaces))

    /** Whether a tap on [row] opens its workspace. */
    fun opens(row: WorkspaceRow): Boolean =
        canOpen && !asking && row.status == WorkspaceStatus.NONE && row.workspace.id != opening

    /** Whether [row] waits and may open at once, which stops the work it waits for. */
    fun opensNow(row: WorkspaceRow): Boolean = canOpen && row.status == WorkspaceStatus.WAITING

    /** Whether [row] waits for a switch that this phone asked for and may cancel. */
    fun cancels(row: WorkspaceRow): Boolean = opensNow(row) && canCancel && row.workspace.id == opening
}

/**
 * The state of the workspace picker for one pairing. A model never outlives its pairing: the screen makes a new one when
 * the pairing changes, and a model that is still alive drops every answer that arrives after its pairing is no longer the
 * active one ([activePairing]).
 */
class WorkspacePickerModel(
    private val pairingId: String,
    private val source: WorkspaceSource,
    private val activePairing: () -> String?,
) {
    private val _state = MutableStateFlow(WorkspacePickerState())
    val state: StateFlow<WorkspacePickerState> = _state.asStateFlow()

    /** A list that was read before a switch must not be taken as the news after it. */
    private val turn = Mutex()

    private val current: Boolean get() = activePairing() == pairingId

    /**
     * Reads the switch that waits, then the list. A read that fails keeps the last list of this pairing; an answer for
     * another pairing is dropped.
     */
    suspend fun refresh() {
        turn.withLock {
            if (!current) return
            _state.update { it.copy(canOpen = source.canOpen(pairingId)) }
            // The reload after a switch restarts the caller. The result must still reach the state.
            withContext(NonCancellable) { finishWaiting() }
            read()
        }
    }

    /**
     * Opens the workspace that the person picked. True when the phone shows it now. Pass [now] only after the person agreed
     * that running work stops.
     */
    suspend fun open(workspaceId: String, now: Boolean = false): Boolean {
        if (!current || !source.canOpen(pairingId)) return false
        return ask(workspaceId, workspaceId) { source.openWorkspace(pairingId, workspaceId, now) }
    }

    /** Cancels the switch of this phone to [workspaceId]. True when it finished first and the phone shows the workspace. */
    suspend fun cancel(workspaceId: String): Boolean {
        if (!current || !source.canCancelSwitch(pairingId) || source.switchTarget(pairingId) != workspaceId) return false
        return ask(workspaceId, null) { source.cancelSwitch(pairingId, workspaceId) }
    }

    /** One request at a time. [picked] is the workspace a refusal is about, or null for a switch that waited. */
    private suspend fun ask(
        workspaceId: String,
        picked: String?,
        request: suspend () -> WorkspaceSwitchResult,
    ): Boolean {
        if (_state.getAndUpdate { it.copy(asking = true) }.asking) return false
        _state.update { it.copy(opening = workspaceId, notice = null) }
        // The computer switches also when the person leaves the screen.
        return withContext(NonCancellable) {
            turn.withLock {
                // A read that was still running can have written the switch before this one.
                _state.update { it.copy(opening = workspaceId, notice = null) }
                try {
                    val result = request()
                    current && settle(result, picked)
                } catch (error: Exception) {
                    if (current) _state.update { it.copy(notice = noticeOf(error)) }
                    false
                } finally {
                    _state.update { it.copy(asking = false).following() }
                }
            }
        }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    private suspend fun finishWaiting() {
        val result = try {
            source.finishSwitch(pairingId)
        } catch (error: Exception) {
            // Other failures keep the switch, and the next read asks again.
            if (current && (error as? APIError.Status)?.code == 403) notice(WorkspaceNotice.NOT_ALLOWED)
            null
        }
        if (!current) return
        if (result != null) settle(result, null)
        _state.update { it.following() }
    }

    private fun WorkspacePickerState.following() =
        copy(opening = source.switchTarget(pairingId), canCancel = source.canCancelSwitch(pairingId))

    /** [workspaceId] is the workspace that was just asked for, or null for a switch that waited. */
    private suspend fun settle(result: WorkspaceSwitchResult, workspaceId: String?): Boolean {
        when (result) {
            is WorkspaceSwitchResult.Switched -> {
                show(result.environmentId)
                return true
            }
            is WorkspaceSwitchResult.Waiting -> if (result.workspaces.isNotEmpty()) adopt(result.workspaces)
            is WorkspaceSwitchResult.Ended -> notice(
                when (result.state) {
                    "cancelled" -> WorkspaceNotice.CANCELLED
                    "superseded" -> WorkspaceNotice.SUPERSEDED
                    else -> WorkspaceNotice.ENDED
                },
            )
            WorkspaceSwitchResult.NeedsPairing -> notice(refusal(workspaceId, WorkspaceNotice.NOT_STARTED_YET))
            is WorkspaceSwitchResult.Rejected -> when (result.reason) {
                WorkspaceSwitchOutcome.Reason.NO_PENDING_SWITCH, WorkspaceSwitchOutcome.Reason.PAIRING_CHANGED -> Unit
                WorkspaceSwitchOutcome.Reason.WRONG_WORKSPACE ->
                    if (workspaceId == null) notice(WorkspaceNotice.UNCONFIRMED)
                    else notice(refusal(workspaceId, WorkspaceNotice.UNAVAILABLE))
                else -> notice(WorkspaceNotice.UNCONFIRMED)
            }
        }
        return false
    }

    /** The session already reloaded for this workspace, so the next list must not count as a change. */
    private fun show(environmentId: String) = _state.update { state ->
        state.copy(
            notice = null,
            finished = state.finished + 1,
            workspaces = state.workspaces.map {
                val isOpen = it.environmentId == environmentId
                if (isOpen) it.copy(current = true, state = "ready", waitingFor = null) else it.copy(current = false)
            },
        )
    }

    /** Why the computer would not open [workspaceId], by its newest list. Null when it is open already. */
    private suspend fun refusal(workspaceId: String?, otherwise: WorkspaceNotice): WorkspaceNotice? {
        read()
        val listed = _state.value.workspaces
        val target = listed.firstOrNull { it.id == workspaceId }
        return when {
            // A computer that does not let this phone open workspaces lists only the open one, or none.
            target == null && listed.size <= 1 -> WorkspaceNotice.NOT_ALLOWED
            target == null -> WorkspaceNotice.GONE
            target.current -> null
            // The open workspace is the one without an identity.
            otherwise == WorkspaceNotice.NOT_STARTED_YET && target.environmentId != null -> WorkspaceNotice.UNAVAILABLE
            else -> otherwise
        }
    }

    private fun notice(notice: WorkspaceNotice?) = _state.update { it.copy(notice = notice) }

    private fun noticeOf(error: Exception): WorkspaceNotice = when ((error as? APIError.Status)?.code) {
        403 -> WorkspaceNotice.NOT_ALLOWED
        404 -> WorkspaceNotice.GONE
        409 -> WorkspaceNotice.UNAVAILABLE
        else -> WorkspaceNotice.FAILED
    }

    private suspend fun read() {
        val list = try {
            source.workspaces(pairingId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return
        }
        if (!current) return
        adopt(list.orEmpty())
    }

    private suspend fun adopt(list: List<PhoneWorkspace>) {
        val normalized = WorkspacePolicy.normalized(list)
        val before = WorkspacePicker.currentId(_state.value.workspaces)
        val after = WorkspacePicker.currentId(normalized)
        _state.update { it.copy(workspaces = normalized) }
        if (before != null && after != null && before != after && current) {
            // The request can have arrived although its answer was lost. The other notices still tell why.
            _state.update { if (it.notice == WorkspaceNotice.FAILED) it.copy(notice = null) else it }
            source.workspaceChanged(pairingId, normalized.firstOrNull { it.current }?.environmentId)
        }
    }
}

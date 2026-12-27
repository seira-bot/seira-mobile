package bot.seira.companion.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a switch the person asked for on this phone came to. */
sealed interface WorkspaceSwitchResult {
    /** The computer started it, but it waits (for a bot to finish its turn). Call [WorkspaceSwitchFlow.finish] later. */
    data class Waiting(val workspaces: List<PhoneWorkspace>) : WorkspaceSwitchResult

    /** The computer ended the switch without opening the workspace. */
    data class Ended(val state: String) : WorkspaceSwitchResult

    /** The paired computer proved that it now shows [environmentId]. */
    data class Switched(val environmentId: String) : WorkspaceSwitchResult

    /** The computer did not name the identity of a workspace in advance, so nothing started. The person pairs again. */
    data object NeedsPairing : WorkspaceSwitchResult

    /** The check failed. The phone keeps what it knew. */
    data class Rejected(val reason: WorkspaceSwitchOutcome.Reason) : WorkspaceSwitchResult
}

/**
 * The computer of one pairing, as a switch sees it.
 *
 * Security invariant: every answer comes from the computer that holds the pinned key, so only an [E2eLink] can be one.
 * A plain client cannot: after a switch its address can show another server.
 */
internal interface WorkspaceSwitchTransport {
    /** Differs for each computer key and for each time the phone paired. */
    val pairing: String

    suspend fun workspaces(): List<PhoneWorkspace>?
    suspend fun startWorkspaceSwitch(id: String, now: Boolean): PhoneWorkspaceSwitchResponse
    suspend fun cancelWorkspaceSwitch(operationId: String): PhoneWorkspaceSwitchResponse?
    suspend fun workspaceSwitch(operationId: String): PhoneWorkspaceSwitch?
    suspend fun prove(finished: PhoneWorkspaceSwitch, now: () -> Long): WorkspaceSwitchCompletion?
}

/** Differs for each computer key and for each time the phone paired, also when the phone keeps the id of the connection. */
internal val Connection.switchPairing: String
    get() = "$id $transportPublicKey $companionDeviceId"

private class LinkSwitchTransport(private val link: E2eLink) : WorkspaceSwitchTransport {
    override val pairing: String get() = link.client.connection.switchPairing

    override suspend fun workspaces() = link.client.workspaces()
    override suspend fun startWorkspaceSwitch(id: String, now: Boolean) = link.client.startWorkspaceSwitch(id, now)
    override suspend fun cancelWorkspaceSwitch(operationId: String) = link.client.cancelWorkspaceSwitch(operationId)
    override suspend fun workspaceSwitch(operationId: String) = link.client.workspaceSwitch(operationId)
    override suspend fun prove(finished: PhoneWorkspaceSwitch, now: () -> Long) = link.proveWorkspaceSwitch(finished, now)
}

/**
 * A workspace switch that this phone starts, inside the encrypted session with the paired computer.
 *
 * The session names the computer by its pinned key and not by the workspace it shows, so the same link stays good after
 * the switch. [WorkspaceSwitchGuard] alone decides whether the switch counts, and it needs the proof of the computer.
 *
 * Open risk: the computer refuses the bearer of a phone on the plain local listener from the first encrypted session on.
 * Do not open a link for a switch alone: the rest of the phone must use the encrypted session too.
 */
class WorkspaceSwitchFlow(private val now: () -> Long = System::currentTimeMillis) {
    private class Attempt(
        val guard: WorkspaceSwitchGuard,
        val pairing: String,
        val operationId: String,
        val workspaceId: String,
        val endsAt: Long,
    ) {
        @Volatile
        var canCancel = false
    }

    private val turn = Mutex()

    @Volatile
    private var attempt: Attempt? = null

    /** The workspace of an accepted switch of this phone that has no result yet. */
    val target: String? get() = attempt?.workspaceId

    /** Whether the computer said that it can end the switch of [target] now. */
    val canCancel: Boolean get() = attempt?.canCancel == true

    /**
     * Opens [workspaceId]. An accepted switch replaces one of this phone that still waits. A request that fails throws.
     * With [now], a workspace that waits opens at once and the computer stops the work it waits for.
     */
    suspend fun start(workspaceId: String, link: E2eLink, now: Boolean = false): WorkspaceSwitchResult =
        start(workspaceId, LinkSwitchTransport(link), now)

    /**
     * Reads the switch that waits, once. Call it again later while it answers [WorkspaceSwitchResult.Waiting]. A read that
     * fails throws and keeps the switch, so a new link of the same pairing can finish it. A computer that no longer lets
     * this phone switch (403) ends it.
     */
    suspend fun finish(link: E2eLink): WorkspaceSwitchResult = finish(LinkSwitchTransport(link))

    /**
     * Cancels the switch of this phone to [workspaceId] while it waits.
     *
     * Security invariant: the request names the operation of that switch. Without one that the computer offers to cancel
     * nothing is sent, so a switch of the computer or of another phone stays. The computer can answer that the switch
     * finished first; then it counts as in [finish].
     */
    suspend fun cancel(workspaceId: String, link: E2eLink): WorkspaceSwitchResult =
        cancel(workspaceId, LinkSwitchTransport(link))

    internal suspend fun start(
        workspaceId: String,
        transport: WorkspaceSwitchTransport,
        openNow: Boolean = false,
    ): WorkspaceSwitchResult =
        turn.withLock {
            val listed = transport.workspaces() ?: return WorkspaceSwitchResult.NeedsPairing
            val open = listed.firstOrNull { it.current }
            val target = listed.firstOrNull { it.id == workspaceId }
            // The computer reads a request for the open workspace as a cancel of the switch that waits.
            if (target == null || !WorkspacePolicy.canSwitch(target)) {
                return WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.WRONG_WORKSPACE)
            }
            val pin = open?.environmentId ?: return WorkspaceSwitchResult.NeedsPairing
            val guard = WorkspaceSwitchGuard(pin, now, OPERATION_TTL_MILLIS)
            if (guard.begin(transport.pairing, workspaceId, target.environmentId) is WorkspaceSwitchStart.NeedsPairing) {
                return WorkspaceSwitchResult.NeedsPairing
            }
            val response = transport.startWorkspaceSwitch(workspaceId, openNow)
            val accepted = response.switch
            if (accepted == null ||
                !guard.bind(transport.pairing, accepted.id, accepted.workspaceId, accepted.environmentId)
            ) {
                return WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.WRONG_OPERATION)
            }
            attempt = Attempt(guard, transport.pairing, accepted.id, workspaceId, now() + OPERATION_TTL_MILLIS)
            settle(accepted, response.workspaces, transport)
        }

    internal suspend fun finish(transport: WorkspaceSwitchTransport): WorkspaceSwitchResult = turn.withLock {
        val waiting = attempt
            ?: return WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.NO_PENDING_SWITCH)
        followUp(waiting, transport) {
            transport.workspaceSwitch(waiting.operationId)?.let { PhoneWorkspaceSwitchResponse(switch = it) }
        }
    }

    internal suspend fun cancel(workspaceId: String, transport: WorkspaceSwitchTransport): WorkspaceSwitchResult =
        turn.withLock {
            val waiting = attempt?.takeIf { it.workspaceId == workspaceId && it.canCancel }
                ?: return WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.NO_PENDING_SWITCH)
            followUp(waiting, transport) { transport.cancelWorkspaceSwitch(waiting.operationId) }
        }

    /** Asks the computer about [waiting] and takes the answer. Null means that the computer does not know the switch. */
    private suspend fun followUp(
        waiting: Attempt,
        transport: WorkspaceSwitchTransport,
        ask: suspend () -> PhoneWorkspaceSwitchResponse?,
    ): WorkspaceSwitchResult {
        if (waiting.pairing != transport.pairing) {
            attempt = null
            return WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.PAIRING_CHANGED)
        }
        val answer = try {
            ask()
        } catch (error: APIError.Status) {
            if (error.code == 403) attempt = null
            throw error
        }
        val status = answer?.switch
        if (status == null) {
            attempt = null
            return WorkspaceSwitchResult.Ended("expired")
        }
        return settle(status, answer.workspaces, transport)
    }

    /** The attempt ends before the proof is asked for, because the computer answers that question once. */
    private suspend fun settle(
        status: PhoneWorkspaceSwitch,
        workspaces: List<PhoneWorkspace>,
        transport: WorkspaceSwitchTransport,
    ): WorkspaceSwitchResult {
        val current = checkNotNull(attempt)
        val isPending = !status.isDone && !status.isEnded
        current.canCancel = isPending && status.canCancel
        if (isPending && now() < current.endsAt) return WorkspaceSwitchResult.Waiting(workspaces)
        attempt = null
        if (isPending) return WorkspaceSwitchResult.Ended("expired")
        if (status.isEnded) return WorkspaceSwitchResult.Ended(status.state)
        return when (val outcome = current.guard.complete(transport.pairing, transport.prove(status, now))) {
            is WorkspaceSwitchOutcome.Rejected -> WorkspaceSwitchResult.Rejected(outcome.reason)
            is WorkspaceSwitchOutcome.Repinned -> WorkspaceSwitchResult.Switched(outcome.environmentId)
        }
    }

    private companion object {
        /** The computer forgets a switch after 30 minutes. A switch can wait that long for a bot. */
        const val OPERATION_TTL_MILLIS = 30 * 60_000L
    }
}

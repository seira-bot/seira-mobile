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
    suspend fun startWorkspaceSwitch(id: String): PhoneWorkspaceSwitchResponse
    suspend fun workspaceSwitch(operationId: String): PhoneWorkspaceSwitch?
    suspend fun prove(finished: PhoneWorkspaceSwitch, now: () -> Long): WorkspaceSwitchCompletion?
}

/** Differs for each computer key and for each time the phone paired, also when the phone keeps the id of the connection. */
internal val Connection.switchPairing: String
    get() = "$id $transportPublicKey $companionDeviceId"

private class LinkSwitchTransport(private val link: E2eLink) : WorkspaceSwitchTransport {
    override val pairing: String get() = link.client.connection.switchPairing

    override suspend fun workspaces() = link.client.workspaces()
    override suspend fun startWorkspaceSwitch(id: String) = link.client.startWorkspaceSwitch(id)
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
    )

    private val turn = Mutex()

    @Volatile
    private var attempt: Attempt? = null

    /** The workspace of an accepted switch of this phone that has no result yet. */
    val target: String? get() = attempt?.workspaceId

    /** Opens [workspaceId]. An accepted switch replaces one of this phone that still waits. A request that fails throws. */
    suspend fun start(workspaceId: String, link: E2eLink): WorkspaceSwitchResult =
        start(workspaceId, LinkSwitchTransport(link))

    /**
     * Reads the switch that waits, once. Call it again later while it answers [WorkspaceSwitchResult.Waiting]. A read that
     * fails throws and keeps the switch, so a new link of the same pairing can finish it. A computer that no longer lets
     * this phone switch (403) ends it.
     */
    suspend fun finish(link: E2eLink): WorkspaceSwitchResult = finish(LinkSwitchTransport(link))

    internal suspend fun start(workspaceId: String, transport: WorkspaceSwitchTransport): WorkspaceSwitchResult =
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
            val response = transport.startWorkspaceSwitch(workspaceId)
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
        if (waiting.pairing != transport.pairing) {
            attempt = null
            return WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.PAIRING_CHANGED)
        }
        val status = try {
            transport.workspaceSwitch(waiting.operationId)
        } catch (error: APIError.Status) {
            if (error.code == 403) attempt = null
            throw error
        }
        if (status == null) {
            attempt = null
            return WorkspaceSwitchResult.Ended("expired")
        }
        settle(status, emptyList(), transport)
    }

    /** The attempt ends before the proof is asked for, because the computer answers that question once. */
    private suspend fun settle(
        status: PhoneWorkspaceSwitch,
        workspaces: List<PhoneWorkspace>,
        transport: WorkspaceSwitchTransport,
    ): WorkspaceSwitchResult {
        val current = checkNotNull(attempt)
        val isPending = !status.isDone && !status.isEnded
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

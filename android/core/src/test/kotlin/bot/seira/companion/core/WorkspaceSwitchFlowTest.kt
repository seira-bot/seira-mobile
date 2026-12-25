package bot.seira.companion.core

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

private typealias Reason = WorkspaceSwitchOutcome.Reason

/** A switch the phone starts, through [WorkspaceSwitchFlow]. The Swift twin is `WorkspaceSwitchFlowTests.swift`. */
class WorkspaceSwitchFlowTest {
    private class Computer : WorkspaceSwitchTransport {
        override var pairing = "pairing-1"
        var listed: List<PhoneWorkspace>? = listOf(
            PhoneWorkspace("default", OLD, current = true),
            PhoneWorkspace("trading", NEW),
            PhoneWorkspace("empty"),
            PhoneWorkspace("gone", "env-gone", state = "unavailable"),
        )
        var accepted: PhoneWorkspaceSwitch? = switch("pending")
        var status: PhoneWorkspaceSwitch? = switch("pending")
        var failure: Exception? = null
        var proof: (PhoneWorkspaceSwitch) -> WorkspaceSwitchCompletion? = {
            WorkspaceSwitchCompletion(it.id, it.workspaceId, it.environmentId.orEmpty(), authenticatedByPairing = true)
        }
        /** Holds the answer to a start and to a status read. */
        var hold: CompletableDeferred<Unit>? = null
        val calls = mutableListOf<String>()

        override suspend fun workspaces() = listed.also { calls += "list" }

        var cancelled: PhoneWorkspaceSwitchResponse? = null

        override suspend fun cancelWorkspaceSwitch(operationId: String): PhoneWorkspaceSwitchResponse? {
            calls += "cancel $operationId"
            failure?.let { throw it }
            return cancelled
        }

        override suspend fun startWorkspaceSwitch(id: String, now: Boolean): PhoneWorkspaceSwitchResponse {
            calls += if (now) "start now" else "start"
            hold?.await()
            failure?.let { throw it }
            return PhoneWorkspaceSwitchResponse(listed.orEmpty(), accepted)
        }

        override suspend fun workspaceSwitch(operationId: String): PhoneWorkspaceSwitch? {
            calls += "status $operationId"
            hold?.await()
            failure?.let { throw it }
            return status
        }

        override suspend fun prove(finished: PhoneWorkspaceSwitch, now: () -> Long): WorkspaceSwitchCompletion? {
            calls += "prove"
            return proof(finished)
        }
    }

    private val computer = Computer()
    private var clock = 1_000L
    private val flow = WorkspaceSwitchFlow { clock }

    private fun rejected(reason: Reason) = WorkspaceSwitchResult.Rejected(reason)

    @Test
    fun aFinishedSwitchCountsOnceAndOnlyWithItsProof() = runBlocking<Unit> {
        computer.accepted = switch("done")
        assertEquals(WorkspaceSwitchResult.Switched(NEW), flow.start("trading", computer))
        assertEquals(listOf("list", "start", "prove"), computer.calls)
        assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.finish(computer))
    }

    @Test
    fun aSwitchThatWaitsEndsWhenThePhoneMayNotSwitchAnyMoreOrAfterHalfAnHour() = runBlocking<Unit> {
        flow.start("trading", computer)
        assertEquals("trading", flow.target)
        computer.failure = IOException("offline")
        assertFailsWith<IOException> { flow.finish(computer) }
        assertEquals("trading", flow.target)
        computer.failure = APIError.Status(403)
        assertFailsWith<APIError.Status> { flow.finish(computer) }
        assertEquals(null, flow.target)

        computer.failure = null
        flow.start("trading", computer)
        clock += 30 * 60_000
        assertEquals(WorkspaceSwitchResult.Ended("expired"), flow.finish(computer))
        assertEquals(null, flow.target)
    }

    @Test
    fun aProofThatDoesNotFitTheSwitchIsRejected() = runBlocking<Unit> {
        val good = WorkspaceSwitchCompletion(OPERATION, "trading", NEW, authenticatedByPairing = true)
        val answers = mapOf(
            Reason.VERIFICATION_FAILED to null,
            Reason.NOT_AUTHENTICATED to good.copy(authenticatedByPairing = false),
            Reason.WRONG_OPERATION to good.copy(operationId = "f".repeat(32)),
            Reason.WRONG_WORKSPACE to good.copy(workspaceId = "default"),
            Reason.WRONG_ENVIRONMENT to good.copy(environmentId = "env-other"),
        )
        computer.accepted = switch("done")
        for ((reason, answer) in answers) {
            computer.proof = { answer }
            assertEquals(rejected(reason), flow.start("trading", computer))
            assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.finish(computer))
        }
    }

    @Test
    fun aWorkspaceThatCannotBeOpenedStartsNothing() = runBlocking<Unit> {
        for (id in listOf("default", "gone", "unknown", "")) {
            assertEquals(rejected(Reason.WRONG_WORKSPACE), flow.start(id, computer), id)
        }
        assertEquals(WorkspaceSwitchResult.NeedsPairing, flow.start("empty", computer))
        computer.listed = computer.listed.orEmpty().map { if (it.current) it.copy(environmentId = null) else it }
        assertEquals(WorkspaceSwitchResult.NeedsPairing, flow.start("trading", computer))
        computer.listed = null
        assertEquals(WorkspaceSwitchResult.NeedsPairing, flow.start("trading", computer))
        assertTrue(computer.calls.all { it == "list" }, "${computer.calls}")
    }

    @Test
    fun anAnswerThatNamesAnotherSwitchIsRejected() = runBlocking<Unit> {
        val answers = listOf(
            null, switch("done").copy(environmentId = "env-other"), switch("done").copy(environmentId = null),
            switch("done").copy(workspaceId = "default"), switch("done").copy(id = " "),
        )
        for (answer in answers) {
            computer.accepted = answer
            assertEquals(rejected(Reason.WRONG_OPERATION), flow.start("trading", computer))
        }
        assertTrue("prove" !in computer.calls)
    }

    @Test
    fun aSwitchThatWaitsFinishesAfterTheWorkspaceChanged() = runBlocking<Unit> {
        assertEquals(WorkspaceSwitchResult.Waiting(computer.listed.orEmpty()), flow.start("trading", computer))
        clock += 29 * 60_000
        assertEquals(WorkspaceSwitchResult.Waiting(emptyList()), flow.finish(computer))
        assertTrue("prove" !in computer.calls)
        computer.status = switch("done")
        assertEquals(WorkspaceSwitchResult.Switched(NEW), flow.finish(computer))
        assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.finish(computer))
        assertEquals(1, computer.calls.count { it == "prove" })
        assertTrue("status $OPERATION" in computer.calls)
    }

    @Test
    fun aSwitchThatEndedOrExpiredDoesNotCount() = runBlocking<Unit> {
        for (state in listOf("failed", "cancelled", "superseded")) {
            computer.accepted = switch(state)
            assertEquals(WorkspaceSwitchResult.Ended(state), flow.start("trading", computer))
            computer.accepted = switch("pending")
            flow.start("trading", computer)
            computer.status = switch(state)
            assertEquals(WorkspaceSwitchResult.Ended(state), flow.finish(computer))
            assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.finish(computer))
        }
        flow.start("trading", computer)
        computer.status = null
        assertEquals(WorkspaceSwitchResult.Ended("expired"), flow.finish(computer))
        assertTrue("prove" !in computer.calls)

        flow.start("trading", computer)
        clock += 30 * 60_000
        computer.status = switch("done")
        assertEquals(rejected(Reason.EXPIRED), flow.finish(computer))
    }

    @Test
    fun aReadThatFailsKeepsTheSwitchForALaterTry() = runBlocking<Unit> {
        flow.start("trading", computer)
        computer.failure = IOException("offline")
        assertFailsWith<IOException> { flow.finish(computer) }
        assertFailsWith<IOException> { flow.start("trading", computer) }
        computer.failure = null
        computer.status = switch("done")
        assertEquals(WorkspaceSwitchResult.Switched(NEW), flow.finish(computer))
    }

    @Test
    fun aRefusedStartKeepsTheSwitchThatWaits() = runBlocking<Unit> {
        flow.start("trading", computer)
        computer.accepted = null
        assertEquals(rejected(Reason.WRONG_OPERATION), flow.start("trading", computer))
        assertEquals(WorkspaceSwitchResult.Waiting(emptyList()), flow.finish(computer))
    }

    @Test
    fun anotherPairingEndsTheSwitchBeforeAnyRequest() = runBlocking<Unit> {
        flow.start("trading", computer)
        val other = Computer().apply { pairing = "pairing-2" }
        assertEquals(rejected(Reason.PAIRING_CHANGED), flow.finish(other))
        assertTrue(other.calls.isEmpty())
        assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.finish(computer))
    }

    private val offered = switch("pending").copy(canCancel = true)

    @Test
    fun openNowReplacesTheSwitchThatWaitsAndStillNeedsItsOwnProof() = runBlocking<Unit> {
        flow.start("trading", computer)
        val hurried = switch("done").copy(id = "a".repeat(32))
        computer.accepted = hurried
        computer.listed = computer.listed.orEmpty().map { if (it.id == "trading") it.copy(state = "waiting") else it }
        computer.calls.clear()
        computer.proof = { null }
        assertEquals(rejected(Reason.VERIFICATION_FAILED), flow.start("trading", computer, openNow = true))
        assertEquals(listOf("list", "start now", "prove"), computer.calls)

        computer.proof = { WorkspaceSwitchCompletion(it.id, "trading", NEW, authenticatedByPairing = true) }
        assertEquals(WorkspaceSwitchResult.Switched(NEW), flow.start("trading", computer, openNow = true))
        assertEquals(null, flow.target)
    }

    @Test
    fun aCancelNamesTheSwitchOfThisPhoneAndEndsIt() = runBlocking<Unit> {
        computer.accepted = offered
        flow.start("trading", computer)
        assertTrue(flow.canCancel)
        computer.cancelled = PhoneWorkspaceSwitchResponse(computer.listed.orEmpty(), switch("cancelled"))
        computer.calls.clear()
        assertEquals(WorkspaceSwitchResult.Ended("cancelled"), flow.cancel("trading", computer))
        assertEquals(listOf("cancel $OPERATION"), computer.calls)
        assertEquals(null, flow.target)
        assertEquals(false, flow.canCancel)
    }

    @Test
    fun aCancelAfterTheSwitchFinishedCountsTheSwitchWithItsProof() = runBlocking<Unit> {
        computer.accepted = offered
        computer.cancelled = PhoneWorkspaceSwitchResponse(switch = switch("done"))
        flow.start("trading", computer)
        assertEquals(WorkspaceSwitchResult.Switched(NEW), flow.cancel("trading", computer))

        flow.start("trading", computer)
        computer.proof = { null }
        assertEquals(rejected(Reason.VERIFICATION_FAILED), flow.cancel("trading", computer))
    }

    @Test
    fun aSwitchThatIsNotOfThisPhoneOrNotOfferedIsNeverCancelled() = runBlocking<Unit> {
        assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.cancel("trading", computer))
        flow.start("trading", computer)
        computer.calls.clear()
        assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.cancel("trading", computer), "an older computer offers none")
        computer.status = offered
        flow.finish(computer)
        assertTrue(flow.canCancel)
        assertEquals(rejected(Reason.NO_PENDING_SWITCH), flow.cancel("default", computer))
        val other = Computer().apply { pairing = "pairing-2" }
        assertEquals(rejected(Reason.PAIRING_CHANGED), flow.cancel("trading", other))
        assertTrue(other.calls.isEmpty())
        assertEquals(listOf("status $OPERATION"), computer.calls)
    }

    @Test
    fun aCancelThatFailsKeepsTheSwitchAndOneThatTheComputerForgotEndsIt() = runBlocking<Unit> {
        computer.accepted = offered
        flow.start("trading", computer)
        computer.failure = IOException("offline")
        assertFailsWith<IOException> { flow.cancel("trading", computer) }
        assertEquals("trading", flow.target)
        computer.failure = null
        computer.cancelled = PhoneWorkspaceSwitchResponse(computer.listed.orEmpty(), switch("pending"))
        assertEquals(WorkspaceSwitchResult.Waiting(computer.listed.orEmpty()), flow.cancel("trading", computer))
        assertEquals(false, flow.canCancel, "the switch opens now")
        computer.status = offered
        flow.finish(computer)
        computer.cancelled = null
        assertEquals(WorkspaceSwitchResult.Ended("expired"), flow.cancel("trading", computer))
        assertEquals(null, flow.target)

        flow.start("trading", computer)
        computer.failure = APIError.Status(403)
        assertFailsWith<APIError.Status> { flow.cancel("trading", computer) }
        assertEquals(null, flow.target)
    }

    @Test
    fun aCallWaitsForTheOneBeforeIt() = runBlocking<Unit> {
        var gate = CompletableDeferred<Unit>()
        computer.hold = gate
        val first = async(start = CoroutineStart.UNDISPATCHED) { flow.start("trading", computer) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { flow.start("trading", computer) }
        val third = async(start = CoroutineStart.UNDISPATCHED) { flow.finish(computer) }
        assertEquals(listOf("list", "start"), computer.calls)
        gate.complete(Unit)
        first.await()
        second.await()
        assertEquals(WorkspaceSwitchResult.Waiting(emptyList()), third.await())
        assertEquals(listOf("list", "start", "list", "start", "status $OPERATION"), computer.calls)

        computer.calls.clear()
        gate = CompletableDeferred()
        computer.hold = gate
        val read = async(start = CoroutineStart.UNDISPATCHED) { flow.finish(computer) }
        val next = async(start = CoroutineStart.UNDISPATCHED) { flow.start("trading", computer) }
        assertEquals(listOf("status $OPERATION"), computer.calls)
        gate.complete(Unit)
        read.await()
        next.await()
        assertEquals(listOf("status $OPERATION", "list", "start"), computer.calls)
    }

    @Test
    fun eachPartOfAPairingCounts() {
        val pairing = Connection(
            name = "Computer", host = "192.0.2.1", port = 8810, id = "connection-1", companionDeviceId = "device-1",
            transportPublicKey = "key-1",
        )
        val others = listOf(
            pairing.copy(id = "connection-2"), pairing.copy(companionDeviceId = "device-2"),
            pairing.copy(transportPublicKey = "key-2"),
        )
        for (other in others) assertNotEquals(pairing.switchPairing, other.switchPairing)
        assertEquals(pairing.switchPairing, pairing.copy(host = "192.0.2.2", port = 8811).switchPairing)
    }

    private companion object {
        const val OLD = "env-old"
        const val NEW = "env-new"
        const val OPERATION = "0123456789abcdef0123456789abcdef"

        fun switch(state: String) = PhoneWorkspaceSwitch(OPERATION, "trading", NEW, state)
    }
}

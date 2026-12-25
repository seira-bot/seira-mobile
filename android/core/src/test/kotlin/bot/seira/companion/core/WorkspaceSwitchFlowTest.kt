package bot.seira.companion.core

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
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
        val calls = mutableListOf<String>()

        override suspend fun workspaces() = listed.also { calls += "list" }

        override suspend fun startWorkspaceSwitch(id: String): PhoneWorkspaceSwitchResponse {
            calls += "start"
            failure?.let { throw it }
            return PhoneWorkspaceSwitchResponse(listed.orEmpty(), accepted)
        }

        override suspend fun workspaceSwitch(operationId: String): PhoneWorkspaceSwitch? {
            calls += "status $operationId"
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

    private companion object {
        const val OLD = "env-old"
        const val NEW = "env-new"
        const val OPERATION = "0123456789abcdef0123456789abcdef"

        fun switch(state: String) = PhoneWorkspaceSwitch(OPERATION, "trading", NEW, state)
    }
}

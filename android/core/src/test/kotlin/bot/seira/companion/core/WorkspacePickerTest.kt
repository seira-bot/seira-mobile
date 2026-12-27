package bot.seira.companion.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The state of the workspace picker. The iOS picker is still read-only. The Swift twin is `WorkspacePickerTests.swift`. */
class WorkspacePickerTest {
    private class FakeSource(var list: List<PhoneWorkspace>? = emptyList()) : WorkspaceSource {
        val reads = mutableListOf<String>()
        val changes = mutableListOf<String>()
        var listFails = false

        /** Runs inside a read, before it answers: a place to change the active pairing mid-read. */
        var duringRead: () -> Unit = {}

        override suspend fun workspaces(pairingId: String): List<PhoneWorkspace>? {
            // A real request ends when its caller is cancelled.
            currentCoroutineContext().ensureActive()
            reads += pairingId
            duringRead()
            if (listFails) throw IOException("offline")
            return list
        }

        override suspend fun workspaceChanged(pairingId: String, environmentId: String?) {
            changes += pairingId
        }

        var isPinned = true
        val opened = mutableListOf<String>()
        var opening: suspend () -> WorkspaceSwitchResult = { WorkspaceSwitchResult.Waiting(emptyList()) }
        var finished: () -> WorkspaceSwitchResult = { WorkspaceSwitchResult.Waiting(emptyList()) }

        override fun canOpen(pairingId: String) = isPinned

        val cancels = mutableListOf<String>()
        var offersCancel = false
        var cancelling: suspend () -> WorkspaceSwitchResult = { WorkspaceSwitchResult.Ended("cancelled") }

        override fun canCancelSwitch(pairingId: String) = offersCancel && target != null

        override suspend fun cancelSwitch(pairingId: String, workspaceId: String): WorkspaceSwitchResult {
            cancels += workspaceId
            return cancelling().also { if (it !is WorkspaceSwitchResult.Waiting) target = null }
        }

        override suspend fun openWorkspace(
            pairingId: String,
            workspaceId: String,
            now: Boolean,
        ): WorkspaceSwitchResult {
            opened += if (now) "$workspaceId now" else workspaceId
            return opening().also { target = workspaceId.takeIf { _ -> it is WorkspaceSwitchResult.Waiting } }
        }

        override suspend fun finishSwitch(pairingId: String) =
            if (target == null) null else finished().also { if (it !is WorkspaceSwitchResult.Waiting) target = null }

        var target: String? = null
        override fun switchTarget(pairingId: String) = target
    }

    private val home = PhoneWorkspace(id = "home", name = "Home", current = true)
    private val trading = PhoneWorkspace(id = "trading", name = "Trading")
    private val pentest = PhoneWorkspace(id = "pentest", name = "Pentest", state = "waiting", waitingFor = "Nadia")
    private val locked = PhoneWorkspace(id = "locked", name = "Locked", state = "unavailable")

    private fun model(source: FakeSource, pairing: String = "p1", active: () -> String? = { pairing }) =
        WorkspacePickerModel(pairing, source, active)

    @Test
    fun oneEntryGetsNoPicker() = runBlocking {
        val m = model(FakeSource(listOf(home)))
        m.refresh()
        assertFalse(m.state.value.visible)
    }

    @Test
    fun noListGetsNoPicker() = runBlocking {
        val m = model(FakeSource(null))
        m.refresh()
        assertFalse(m.state.value.visible)
        assertTrue(m.state.value.workspaces.isEmpty())
    }

    @Test
    fun onlyAReadyRowOpens() = runBlocking {
        val m = model(FakeSource(listOf(home, trading, pentest, locked)))
        m.refresh()

        val rows = m.state.value.rows.associateBy { it.workspace.id }
        assertEquals(WorkspaceStatus.OPEN, rows.getValue("home").status)
        assertEquals(WorkspaceStatus.NONE, rows.getValue("trading").status)
        assertEquals(WorkspaceStatus.WAITING, rows.getValue("pentest").status)
        assertEquals("Nadia", WorkspacePicker.waitingFor(rows.getValue("pentest").workspace))
        assertEquals(WorkspaceStatus.UNAVAILABLE, rows.getValue("locked").status)
        assertTrue(m.state.value.polling)
        assertEquals(listOf("trading"), rows.values.filter(m.state.value::opens).map { it.workspace.id })
    }

    @Test
    fun aPairingWithoutAPinnedKeyOpensNothing() = runBlocking {
        val source = FakeSource(listOf(home, trading)).also { it.isPinned = false }
        val m = model(source)
        m.refresh()
        assertTrue(m.state.value.rows.none(m.state.value::opens))
        assertFalse(m.open("trading"))
        assertTrue(source.opened.isEmpty())
    }

    private val work = trading.copy(environmentId = "env-trading")

    @Test
    fun aSwitchOfThisPhoneIsNotTakenAsAChangeAgain() = runBlocking {
        val source = FakeSource(listOf(home, work))
        val m = model(source)
        m.refresh()
        source.opening = { WorkspaceSwitchResult.Switched("env-trading") }
        assertTrue(m.open("trading"))
        assertEquals("trading", m.state.value.current?.id)
        source.list = listOf(home.copy(current = false), work.copy(current = true))
        m.refresh()
        assertTrue(source.changes.isEmpty(), "the session reloaded already")
        assertNull(m.state.value.notice)
    }

    @Test
    fun aSwitchThatWaitsIsReadWithEachList() = runBlocking {
        val source = FakeSource(listOf(home, work))
        val m = model(source)
        m.refresh()
        assertFalse(m.state.value.polling)
        assertFalse(m.open("trading"))
        assertTrue(m.state.value.polling)
        assertEquals("trading", m.state.value.opening)
        assertTrue(m.state.value.rows.none(m.state.value::opens), "a second tap would ask again")
        assertEquals(0, m.state.value.finished)
        source.finished = { throw IOException("offline") }
        m.refresh()
        assertTrue(m.state.value.polling, "a read that fails keeps the switch")
        source.finished = { WorkspaceSwitchResult.Switched("env-trading") }
        source.list = listOf(home.copy(current = false), work.copy(current = true))
        m.refresh()
        assertEquals("trading", m.state.value.current?.id)
        assertFalse(m.state.value.polling)
        assertNull(m.state.value.opening)
        assertEquals(1, m.state.value.finished, "the sheet closes")
        assertTrue(source.changes.isEmpty())
    }

    @Test
    fun aCallerThatIsCancelledByTheReloadStillKeepsTheResult() = runBlocking<Unit> {
        val source = FakeSource(listOf(home, work))
        val m = model(source)
        m.refresh()
        source.target = "trading"
        val caller = Job()
        source.finished = { WorkspaceSwitchResult.Switched("env-trading").also { caller.cancel() } }
        launch(caller) { m.refresh() }.join()
        assertEquals("trading", m.state.value.current?.id)
    }

    @Test
    fun eachRefusalSaysWhy() = runBlocking {
        fun rejected(reason: WorkspaceSwitchOutcome.Reason) = WorkspaceSwitchResult.Rejected(reason)
        val cases = listOf<Pair<suspend () -> WorkspaceSwitchResult, WorkspaceNotice?>>(
            suspend { throw APIError.Status(403) } to WorkspaceNotice.NOT_ALLOWED,
            suspend { throw APIError.Status(404) } to WorkspaceNotice.GONE,
            suspend { throw APIError.Status(409) } to WorkspaceNotice.UNAVAILABLE,
            suspend { throw IOException("offline") } to WorkspaceNotice.FAILED,
            suspend { WorkspaceSwitchResult.Ended("failed") } to WorkspaceNotice.ENDED,
            suspend { WorkspaceSwitchResult.Ended("expired") } to WorkspaceNotice.ENDED,
            suspend { WorkspaceSwitchResult.Ended("cancelled") } to WorkspaceNotice.CANCELLED,
            suspend { WorkspaceSwitchResult.Ended("superseded") } to WorkspaceNotice.SUPERSEDED,
            suspend { WorkspaceSwitchResult.NeedsPairing } to WorkspaceNotice.NOT_STARTED_YET,
            suspend { rejected(WorkspaceSwitchOutcome.Reason.VERIFICATION_FAILED) } to WorkspaceNotice.UNCONFIRMED,
            suspend { rejected(WorkspaceSwitchOutcome.Reason.WRONG_OPERATION) } to WorkspaceNotice.UNCONFIRMED,
            suspend { rejected(WorkspaceSwitchOutcome.Reason.PAIRING_CHANGED) } to null,
        )
        val source = FakeSource(listOf(home, trading, locked))
        val m = model(source)
        m.refresh()
        for ((answer, notice) in cases) {
            source.opening = answer
            assertFalse(m.open("trading"))
            assertEquals(notice, m.state.value.notice)
            assertNull(m.state.value.opening)
            m.dismissNotice()
            assertNull(m.state.value.notice)
        }
    }

    @Test
    fun aWorkspaceThatIsNotListedAnyMoreSaysWhy() = runBlocking {
        val cases = listOf(
            listOf(home) to WorkspaceNotice.NOT_ALLOWED,
            null to WorkspaceNotice.NOT_ALLOWED,
            listOf(home, locked) to WorkspaceNotice.GONE,
            listOf(home, trading.copy(state = "unavailable")) to WorkspaceNotice.UNAVAILABLE,
        )
        for ((now, notice) in cases) {
            val source = FakeSource(listOf(home, trading, locked))
            val m = model(source)
            m.refresh()
            source.list = now
            source.opening = { WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.WRONG_WORKSPACE) }
            assertFalse(m.open("trading"))
            assertEquals(notice, m.state.value.notice)
            assertTrue(m.state.value.showsSheet, "the text stays readable without a list")
        }
    }

    @Test
    fun aSecondTapWhileOneIsOnItsWayAsksNothing() = runBlocking<Unit> {
        val source = FakeSource(listOf(home, work, pentest.copy(state = "ready")))
        val m = model(source)
        m.refresh()
        val gate = CompletableDeferred<Unit>()
        source.opening = {
            gate.await()
            WorkspaceSwitchResult.Waiting(emptyList())
        }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { m.open("trading") }
        assertEquals("trading", m.state.value.opening)
        assertTrue(m.state.value.rows.none(m.state.value::opens))
        assertFalse(m.open("pentest"))
        gate.complete(Unit)
        first.join()
        assertEquals(listOf("trading"), source.opened)
        assertEquals("trading", m.state.value.opening)
        source.opening = { throw IOException("offline") }
        assertFalse(m.open("pentest"), "another workspace can take its place")
        assertEquals(listOf("trading", "pentest"), source.opened)
        assertEquals("trading", m.state.value.opening, "a request that fails keeps the switch that waits")
    }

    private fun WorkspacePickerModel.row(id: String) = state.value.rows.first { it.workspace.id == id }

    @Test
    fun onlyARowThatWaitsOpensNow() = runBlocking {
        val source = FakeSource(listOf(home, trading, pentest, locked))
        val m = model(source)
        m.refresh()
        assertEquals(listOf("pentest"), m.state.value.rows.filter(m.state.value::opensNow).map { it.workspace.id })
        source.opening = { WorkspaceSwitchResult.Switched("env-pentest") }
        assertTrue(m.open("pentest", now = true))
        assertEquals(listOf("pentest now"), source.opened)
        source.isPinned = false
        m.refresh()
        assertFalse(m.state.value.opensNow(m.row("pentest")), "a pairing without a pinned key only reads")
    }

    @Test
    fun onlyTheSwitchOfThisPhoneThatTheComputerOffersToCancelIsCancelled() = runBlocking {
        val source = FakeSource(listOf(home, trading, pentest))
        val m = model(source)
        source.offersCancel = true
        m.refresh()
        assertFalse(m.state.value.cancels(m.row("pentest")), "the switch of someone else")
        assertFalse(m.cancel("pentest"))
        source.target = "pentest"
        source.offersCancel = false
        m.refresh()
        assertFalse(m.state.value.cancels(m.row("pentest")), "an older computer")
        assertFalse(m.cancel("pentest"))
        source.offersCancel = true
        m.refresh()
        assertTrue(m.state.value.cancels(m.row("pentest")))
        assertFalse(m.cancel("trading"))
        assertTrue(source.cancels.isEmpty())

        source.list = listOf(home, trading, pentest.copy(state = "ready", waitingFor = null))
        assertFalse(m.cancel("pentest"))
        assertEquals(listOf("pentest"), source.cancels)
        assertEquals(WorkspaceNotice.CANCELLED, m.state.value.notice)
        assertNull(m.state.value.opening)
        assertFalse(m.state.value.canCancel)
        assertFalse(m.state.value.asking)
    }

    @Test
    fun aCancelThatComesAfterTheSwitchFinishedShowsTheNewWorkspace() = runBlocking {
        val source = FakeSource(listOf(home, work.copy(state = "waiting"))).also { it.offersCancel = true }
        val m = model(source)
        source.target = "trading"
        m.refresh()
        source.cancelling = { throw IOException("offline") }
        assertFalse(m.cancel("trading"))
        assertEquals(WorkspaceNotice.FAILED, m.state.value.notice)
        assertEquals("trading", m.state.value.opening, "a cancel that fails keeps the switch")
        source.cancelling = { WorkspaceSwitchResult.Switched("env-trading") }
        assertTrue(m.cancel("trading"))
        assertEquals("trading", m.state.value.current?.id)
        assertEquals(1, m.state.value.finished)
        assertNull(m.state.value.notice)
    }

    @Test
    fun aTapKeepsItsResultWhenThePersonLeavesTheScreen() = runBlocking<Unit> {
        val source = FakeSource(listOf(home, work))
        val m = model(source)
        m.refresh()
        val caller = Job()
        source.opening = {
            caller.cancel()
            yield()
            WorkspaceSwitchResult.Switched("env-trading")
        }
        launch(caller) { m.open("trading") }.join()
        assertEquals("trading", m.state.value.current?.id)
        assertFalse(m.state.value.asking)
    }

    @Test
    fun aNoticeGoesWhenTheComputerShowsAnotherWorkspace() = runBlocking {
        val source = FakeSource(listOf(home, work))
        val m = model(source)
        m.refresh()
        source.opening = { throw IOException("the answer was lost") }
        m.open("trading")
        assertEquals(WorkspaceNotice.FAILED, m.state.value.notice)
        source.list = listOf(home.copy(current = false), work.copy(current = true))
        m.refresh()
        assertNull(m.state.value.notice)
    }

    @Test
    fun aNoticeThatSaysWhyAnotherWorkspaceIsOpenStays() = runBlocking {
        val source = FakeSource(listOf(home, work, pentest.copy(state = "ready")))
        val m = model(source)
        m.refresh()
        m.open("trading")
        source.finished = { WorkspaceSwitchResult.Ended("superseded") }
        source.list = listOf(home.copy(current = false), work, pentest.copy(state = "ready", current = true))
        m.refresh()
        assertEquals("pentest", m.state.value.current?.id)
        assertEquals(WorkspaceNotice.SUPERSEDED, m.state.value.notice)
    }

    @Test
    fun aTapDuringAReadStillSaysThatItOpens() = runBlocking<Unit> {
        val source = FakeSource(listOf(home, work))
        val m = model(source)
        m.refresh()
        source.target = "pentest"
        val answer = CompletableDeferred<Unit>()
        source.opening = {
            answer.await()
            WorkspaceSwitchResult.Waiting(emptyList())
        }
        lateinit var tap: Job
        source.finished = {
            tap = launch(start = CoroutineStart.UNDISPATCHED) { m.open("trading") }
            WorkspaceSwitchResult.Ended("cancelled")
        }
        m.refresh()
        yield()
        assertEquals("trading", m.state.value.opening)
        assertNull(m.state.value.notice)
        answer.complete(Unit)
        tap.join()
    }

    @Test
    fun aResultAfterThePairingChangedShowsNothing() = runBlocking {
        var active: String? = "p1"
        val source = FakeSource(listOf(home, work))
        val m = model(source, active = { active })
        m.refresh()
        source.opening = {
            active = "p2"
            WorkspaceSwitchResult.Switched("env-trading")
        }
        assertFalse(m.open("trading"))
        assertEquals("home", m.state.value.current?.id)
        assertNull(m.state.value.notice)
    }

    @Test
    fun aChangeOfTheOpenWorkspaceReloadsOnceForThatPairing() = runBlocking {
        val source = FakeSource(listOf(home, pentest))
        val m = model(source)
        m.refresh()
        assertTrue(m.state.value.polling)

        source.list = listOf(home.copy(current = false), pentest.copy(current = true, state = "ready", waitingFor = null))
        m.refresh()

        assertEquals("pentest", m.state.value.current?.id)
        assertEquals(listOf("p1"), source.changes)
        assertFalse(m.state.value.polling)
    }

    @Test
    fun aListReadThatFailsKeepsTheLastList() = runBlocking {
        val source = FakeSource(listOf(home, trading))
        val m = model(source)
        m.refresh()
        source.listFails = true
        m.refresh()
        assertTrue(m.state.value.visible)
        assertEquals("home", m.state.value.current?.id)
    }

    @Test
    fun aListThatArrivesAfterThePairingChangedIsDropped() = runBlocking {
        var active: String? = "p1"
        val source = FakeSource(listOf(home, trading))
        val m = model(source, active = { active })
        m.refresh()
        assertEquals(2, m.state.value.workspaces.size)

        source.list = listOf(home.copy(current = false), trading.copy(current = true))
        source.duringRead = { active = "p2" }
        m.refresh()

        assertEquals("home", m.state.value.current?.id, "the stale answer did not replace the list")
        assertTrue(source.changes.isEmpty(), "a stale answer never reloads the session")
    }

    @Test
    fun aModelOfAnOldPairingNeverReadsAgain() = runBlocking {
        val source = FakeSource(listOf(home, trading))
        val m = model(source, active = { "p2" })
        m.refresh()
        assertTrue(source.reads.isEmpty())
        assertTrue(m.state.value.workspaces.isEmpty())
    }

    @Test
    fun aNewPairingStartsFromAnEmptyListAndReadsItsOwn() = runBlocking {
        val source = FakeSource(listOf(home, trading))
        val first = model(source, pairing = "p1")
        first.refresh()
        val second = model(FakeSource(listOf(PhoneWorkspace(id = "other", name = "Other", current = true), trading)), pairing = "p2")

        assertTrue(second.state.value.workspaces.isEmpty(), "nothing of the first computer is shown")
        second.refresh()
        assertEquals("other", second.state.value.current?.id)
    }

    @Test
    fun aFailedReadAfterAPairingChangeLeavesTheOldListUnusedByTheNewModel() = runBlocking {
        val source = FakeSource(listOf(home, trading))
        val first = model(source, pairing = "p1")
        first.refresh()
        source.listFails = true
        val second = model(source, pairing = "p2")
        second.refresh()
        assertTrue(second.state.value.workspaces.isEmpty(), "a failed refresh never falls back to another computer's list")
    }
}

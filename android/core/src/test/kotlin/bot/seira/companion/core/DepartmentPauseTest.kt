package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DepartmentPauseTest {
    private var stored: PauseState? = PauseState()
    private var answer: (String, Boolean) -> PauseState? = { name, paused ->
        PauseState(departments = if (paused) listOf(name) else emptyList()).also { stored = it }
    }
    private val sent = mutableListOf<Pair<String, Boolean>>()
    private var loads = 0

    private val control = DepartmentPause(
        load = {
            loads++
            stored
        },
        change = { name, paused ->
            sent += name to paused
            answer(name, paused)
        },
        botIdsOf = { if (it == "Sales") listOf("b1", "b2", "b3") else emptyList() },
    )

    private val view get() = control.view.value

    @Test
    fun theRowWaitsForTheStateAndStaysAwayWhenItCannotBeRead() = runTest {
        assertNull(view.paused)
        control.open("Sales")
        assertEquals(DepartmentPauseView("Sales", paused = false), view)

        stored = PauseState(departments = listOf("Sales"))
        control.open("Sales")
        assertEquals(true, view.paused)

        stored = null
        control.open("Sales")
        assertNull(view.paused)
        assertNull(view.note)
    }

    @Test
    fun aPauseSendsOneRequestAndShowsNothingEarly() = runTest {
        val gate = CompletableDeferred<PauseState?>()
        val slow = DepartmentPause(
            load = { PauseState() },
            change = { name, paused ->
                sent += name to paused
                gate.await()
            },
            botIdsOf = { listOf("b1", "b2") },
        )
        slow.open("Sales")
        launch(UnconfinedTestDispatcher(testScheduler)) { slow.set("Sales", true) }
        assertEquals(DepartmentPauseView("Sales", paused = false, busy = true), slow.view.value)

        slow.set("Sales", true)
        slow.open("Sales")
        assertTrue(slow.view.value.busy)
        gate.complete(PauseState(departments = listOf("Sales"), heldBots = listOf("b1", "b2")))
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("Sales" to true), sent)
        assertEquals(DepartmentPauseView("Sales", paused = true, note = DepartmentPauseNote.Paused), slow.view.value)
    }

    @Test
    fun unfinishedStopsAreSaidAndCanBeTriedAgain() = runTest {
        control.open("Sales")
        answer = { name, _ -> PauseState(departments = listOf(name), mayStillRun = 1) }
        control.set("Sales", true)
        assertEquals(DepartmentPauseView("Sales", paused = true, note = DepartmentPauseNote.MayStillRun), view)

        answer = { name, _ -> PauseState(departments = listOf(name)) }
        control.set("Sales", true)
        assertEquals(DepartmentPauseNote.Paused, view.note)
        assertEquals(listOf("Sales" to true, "Sales" to true), sent)
    }

    @Test
    fun aLostAnswerReadsTheStateAgainAndNeverRepeatsTheRequest() = runTest {
        control.open("Sales")
        answer = { name, _ ->
            stored = PauseState(departments = listOf(name))
            null
        }
        control.set("Sales", true)
        assertEquals(DepartmentPauseView("Sales", paused = true, note = DepartmentPauseNote.MayStillRun), view)

        answer = { _, _ -> null }
        control.set("Sales", false)
        assertEquals(DepartmentPauseView("Sales", paused = true, note = DepartmentPauseNote.ResumeFailed), view)
        assertEquals(2, sent.size)
        assertEquals(3, loads)
    }

    @Test
    fun aFailureWithNoStateHidesTheRowAndSaysSo() = runTest {
        control.open("Sales")
        answer = { _, _ -> null }
        stored = null
        control.set("Sales", true)
        assertEquals(DepartmentPauseView("Sales", note = DepartmentPauseNote.Unknown), view)
    }

    @Test
    fun aResumeSaysWhatIsStillPaused() = runTest {
        control.open("Sales")
        answer = { _, _ -> PauseState(bots = listOf("b1", "b3", "elsewhere"), heldBots = listOf("b1", "b3", "elsewhere")) }
        control.set("Sales", false)
        assertEquals(DepartmentPauseNote.ResumedSomeHeld(2), view.note)

        answer = { _, _ -> PauseState(bots = listOf("b1"), all = true, heldBots = listOf("b1", "b2", "b3")) }
        control.set("Sales", false)
        assertEquals(DepartmentPauseNote.ResumedAllHeld, view.note)

        answer = { _, _ -> PauseState(bots = listOf("elsewhere")) }
        control.set("Sales", false)
        assertEquals(DepartmentPauseNote.Resumed, view.note)
    }

    @Test
    fun anAnswerForOneDepartmentLeavesNoNoteOnAnother() = runTest {
        val gate = CompletableDeferred<PauseState?>()
        val slow = DepartmentPause({ PauseState() }, { _, _ -> gate.await() }, { emptyList() })
        slow.open("Sales")
        launch(UnconfinedTestDispatcher(testScheduler)) { slow.set("Sales", true) }
        slow.open("Support")
        assertEquals(DepartmentPauseView("Support", paused = false, busy = true), slow.view.value)
        gate.complete(PauseState(departments = listOf("Sales")))
        testScheduler.advanceUntilIdle()
        assertEquals(DepartmentPauseView("Support", paused = false), slow.view.value)
    }

    @Test
    fun anOlderReadDoesNotReplaceANewerOne() = runTest {
        val late = CompletableDeferred<PauseState?>()
        var reads = 0
        val slow = DepartmentPause(
            load = { if (reads++ == 0) late.await() else PauseState(departments = listOf("Sales")) },
            change = { _, _ -> null },
            botIdsOf = { emptyList() },
        )
        launch(UnconfinedTestDispatcher(testScheduler)) { slow.open("Sales") }
        slow.open("Sales")
        late.complete(null)
        testScheduler.advanceUntilIdle()
        assertEquals(DepartmentPauseView("Sales", paused = true), slow.view.value)
    }

    @Test
    fun aReadThatStartedDuringAPauseDoesNotUndoItOnScreen() = runTest {
        val late = CompletableDeferred<PauseState?>()
        val gate = CompletableDeferred<PauseState?>()
        var reads = 0
        val slow = DepartmentPause({ if (reads++ == 1) late.await() else PauseState() }, { _, _ -> gate.await() }, { emptyList() })
        slow.open("Sales")
        launch(UnconfinedTestDispatcher(testScheduler)) { slow.set("Sales", true) }
        launch(UnconfinedTestDispatcher(testScheduler)) { slow.open("Support") }
        gate.complete(PauseState(departments = listOf("Sales", "Support")))
        testScheduler.advanceUntilIdle()
        late.complete(PauseState())
        testScheduler.advanceUntilIdle()
        assertEquals(DepartmentPauseView("Support", paused = true), slow.view.value)
    }

    @Test
    fun aWarningThatNobodySawWaitsForTheMenu() = runTest {
        control.open("Sales")
        control.close()
        answer = { name, _ -> PauseState(departments = listOf(name), mayStillRun = 1).also { stored = it } }
        control.set("Sales", true)

        control.open("Support")
        assertNull(view.note)
        control.close()
        control.open("Sales")
        assertEquals(DepartmentPauseView("Sales", paused = true, note = DepartmentPauseNote.MayStillRun), view)
        control.close()
        control.open("Sales")
        assertNull(view.note)

        control.close()
        control.set("Sales", true)
        stored = PauseState()
        control.open("Sales")
        assertEquals(DepartmentPauseView("Sales", paused = false), view)
    }

    @Test
    fun aConfirmedPauseIsSentToTheEndWhenTheScreenGoesAway() = runTest {
        val gate = CompletableDeferred<Unit>()
        var finished = false
        val slow = DepartmentPause(
            load = { PauseState() },
            change = { name, _ ->
                gate.await()
                finished = true
                PauseState(departments = listOf(name))
            },
            botIdsOf = { emptyList() },
        )
        slow.open("Sales")
        val screen = launch(UnconfinedTestDispatcher(testScheduler)) { slow.set("Sales", true) }
        screen.cancel()
        gate.complete(Unit)
        screen.join()
        assertTrue(finished)
        assertEquals(false, slow.view.value.busy)
    }

    @Test
    fun aReadThatStartedBeforeAPauseDoesNotUndoItOnScreen() = runTest {
        val late = CompletableDeferred<PauseState?>()
        var reads = 0
        val slow = DepartmentPause(
            load = { if (reads++ == 1) late.await() else PauseState() },
            change = { name, _ -> PauseState(departments = listOf(name)) },
            botIdsOf = { emptyList() },
        )
        slow.open("Sales")
        launch(UnconfinedTestDispatcher(testScheduler)) { slow.open("Sales") }
        slow.set("Sales", true)
        late.complete(PauseState())
        testScheduler.advanceUntilIdle()
        assertEquals(true, slow.view.value.paused)
    }
}

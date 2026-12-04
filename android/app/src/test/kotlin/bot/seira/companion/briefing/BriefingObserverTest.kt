package bot.seira.companion.briefing

import bot.seira.companion.core.BriefingAction
import bot.seira.companion.core.BriefingActionAnswer
import bot.seira.companion.core.BriefingCard
import bot.seira.companion.core.BriefingRules
import bot.seira.companion.core.BriefingView
import bot.seira.companion.core.Session
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingObserverTest {
    private class FakeAlarms : MorningAlarmSink {
        val scheduled = mutableListOf<Long>()
        var cancels = 0
        override fun schedule(at: Long) { scheduled += at }
        override fun cancel() { cancels++ }
    }

    private val now = 1_000L
    private val alarms = FakeAlarms()
    private var loadResult: Result<BriefingView?> = Result.success(null)
    private var actResult: Result<BriefingActionAnswer> = Result.success(BriefingActionAnswer(ok = true))
    private val actions = mutableListOf<Pair<String, BriefingAction>>()
    private val first = Session.RuntimeBinding("c1", 1)
    private val second = Session.RuntimeBinding("c1", 2)
    private var current: Session.RuntimeBinding? = first
    private var duringLoad: () -> Unit = {}
    private var duringAct: () -> Unit = {}

    private fun observer() = BriefingObserver(
        load = { duringLoad(); loadResult },
        act = { id, action -> actions += id to action; duringAct(); actResult },
        alarms = alarms,
        binding = { current },
        isCurrent = { it == current },
        now = { now },
    )

    private fun deck(vararg ids: String, morningAt: Long? = null) =
        BriefingView(cards = ids.map { BriefingCard(id = it, swipe = "act", accept = "Go") }, morningAt = morningAt)

    @Test
    fun aMorningInTheFutureSchedulesOneAlarm() = runTest {
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        val observer = observer()
        observer.refresh()
        assertEquals(listOf(5_000L), alarms.scheduled)
        assertEquals(0, alarms.cancels)
    }

    @Test
    fun aNewReadReplacesTheAlarm() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()
        loadResult = Result.success(deck("a", morningAt = 9_000L))
        observer.refresh()
        assertEquals(listOf(5_000L, 9_000L), alarms.scheduled)
    }

    @Test
    fun aMorningInThePastOrNoMorningSchedulesNothing() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 500L))
        observer.refresh()
        loadResult = Result.success(deck("a"))
        observer.refresh()
        assertTrue(alarms.scheduled.isEmpty())
        assertEquals(2, alarms.cancels)
    }

    @Test
    fun aComputerWithoutTheDeckHidesTheEntryAndClearsTheAlarm() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()
        assertTrue(BriefingRules.showsEntry(observer.view.value))

        loadResult = Result.success(null)
        observer.refresh()

        assertNull(observer.view.value)
        assertFalse(BriefingRules.showsEntry(observer.view.value))
        assertEquals(1, alarms.cancels)
    }

    @Test
    fun aFailedReadKeepsTheDeckAndTheAlarm() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()
        loadResult = Result.failure(java.io.IOException("offline"))
        observer.refresh()
        assertEquals(listOf("a"), observer.view.value?.cards?.map { it.id })
        assertEquals(0, alarms.cancels)
    }

    @Test
    fun anAnswerWithoutTheDeckTakesTheCardOutLocally() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()

        observer.perform("a", BriefingAction.SKIP)

        assertEquals(listOf("a" to BriefingAction.SKIP), actions)
        assertEquals(listOf("b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun anAnswerWithTheDeckReplacesIt() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()
        actResult = Result.success(BriefingActionAnswer(ok = true, view = deck("b", "c")))

        observer.perform("a", BriefingAction.ACCEPT)

        assertEquals(listOf("b", "c"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun undoReadsTheDeckAgain() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("b"))
        observer.refresh()
        loadResult = Result.success(deck("a", "b"))

        observer.perform("a", BriefingAction.UNDO)

        assertEquals(listOf("a", "b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun aFailedActionLeavesTheDeckAlone() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a"))
        observer.refresh()
        actResult = Result.failure(java.io.IOException("offline"))

        assertTrue(observer.perform("a", BriefingAction.SKIP).isFailure)

        assertEquals(listOf("a"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun aDeckLoadedForARuntimeThatRetiresIsNotShownOrScheduled() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        duringLoad = { current = second }

        observer.refresh()

        assertNull(observer.view.value)
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test
    fun aRuntimeChangeClearsTheShownDeckAndCancelsTheAlarm() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()
        assertEquals(listOf(5_000L), alarms.scheduled)

        current = second
        observer.clearIfRetired()

        assertNull(observer.view.value)
        assertEquals(1, alarms.cancels)
    }

    @Test
    fun aDeckOfTheCurrentRuntimeSurvivesTheCheck() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()

        observer.clearIfRetired()

        assertEquals(listOf("a"), observer.view.value?.cards?.map { it.id })
        assertEquals(0, alarms.cancels)
    }

    @Test
    fun withoutAPairedRuntimeTheDeckIsCleared() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()

        current = null
        observer.refresh()

        assertNull(observer.view.value)
        assertEquals(1, alarms.cancels)
    }

    @Test
    fun anActionAnswerNotDoneKeepsTheCard() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()
        actResult = Result.success(BriefingActionAnswer(ok = false, open = bot.seira.companion.core.BriefingThread("b", "t")))

        assertTrue(observer.perform("a", BriefingAction.ACCEPT).isFailure)

        assertEquals(listOf("a", "b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun anActionAnswerFromARetiredRuntimeChangesNothing() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()
        actResult = Result.success(BriefingActionAnswer(ok = true, view = deck("c")))
        duringAct = { current = second }

        assertTrue(observer.perform("a", BriefingAction.SKIP).isFailure)

        assertEquals(listOf("a", "b"), observer.view.value?.cards?.map { it.id })
    }
}

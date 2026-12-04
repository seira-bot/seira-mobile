package bot.seira.companion.briefing

import bot.seira.companion.core.BriefingAction
import bot.seira.companion.core.BriefingActionAnswer
import bot.seira.companion.core.BriefingCard
import bot.seira.companion.core.BriefingRefused
import bot.seira.companion.core.BriefingRules
import bot.seira.companion.core.BriefingView
import bot.seira.companion.core.Session
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BriefingObserverTest {
    private class FakeAlarms : MorningAlarmSink {
        val scheduled = mutableListOf<Long>()
        val generations = mutableListOf<Int>()
        var cancels = 0
        var withdrawals = 0
        var planned: String? = null
        var posted: String? = null
        var postedWithdrawals = 0
        override fun schedule(at: Long, generation: Int, connectionId: String?) {
            scheduled += at; generations += generation; planned = connectionId
        }
        override fun plannedConnection(): String? = planned
        override fun postedConnection(): String? = posted
        override fun withdrawPosted() { postedWithdrawals++; posted = null }
        override fun cancel() { cancels++; planned = null }
        override fun withdraw() { withdrawals++; cancel(); withdrawPosted() }
    }

    private val now = 1_000L
    private val alarms = FakeAlarms()
    private var loadResult: Result<BriefingView?> = Result.success(null)
    private var actResult: Result<BriefingActionAnswer> = Result.success(BriefingActionAnswer(ok = true))
    private val actions = mutableListOf<Pair<String, BriefingAction>>()
    private val first = Session.RuntimeBinding("c1", 1)
    private val second = Session.RuntimeBinding("c1", 2)
    private var runtime: Session.RuntimeBinding? = first
    private var access = 1
    private var authorized = true
    private val shownBinding get() = BriefBinding(Session.AccessBinding(first, 1), 0)
    private var duringLoad: suspend () -> Unit = {}
    private var duringAct: suspend () -> Unit = {}

    private fun observer() = BriefingObserver(
        load = { _ -> duringLoad(); loadResult },
        act = { _, id, action -> actions += id to action; duringAct(); actResult },
        alarms = alarms,
        binding = { runtime?.takeIf { authorized }?.let { Session.AccessBinding(it, access) } },
        isServing = { authorized && runtime == it.runtime && access == it.access },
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

        observer.perform(shownBinding, "a", BriefingAction.SKIP)

        assertEquals(listOf("a" to BriefingAction.SKIP), actions)
        assertEquals(listOf("b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun anAnswerWithTheDeckReplacesIt() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()
        actResult = Result.success(BriefingActionAnswer(ok = true, view = deck("b", "c")))

        observer.perform(shownBinding, "a", BriefingAction.ACCEPT)

        assertEquals(listOf("b", "c"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun undoReadsTheDeckAgain() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("b"))
        observer.refresh()
        loadResult = Result.success(deck("a", "b"))

        observer.perform(shownBinding, "a", BriefingAction.UNDO)

        assertEquals(listOf("a", "b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun aFailedActionLeavesTheDeckAlone() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a"))
        observer.refresh()
        actResult = Result.failure(java.io.IOException("offline"))

        assertTrue(observer.perform(shownBinding, "a", BriefingAction.SKIP).isFailure)

        assertEquals(listOf("a"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun aDeckLoadedForARuntimeThatRetiresIsNotShownOrScheduled() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        duringLoad = { runtime = second }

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

        runtime = second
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

        runtime = null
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

        assertTrue(observer.perform(shownBinding, "a", BriefingAction.ACCEPT).isFailure)

        assertEquals(listOf("a", "b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun anActionAnswerFromARetiredRuntimeChangesNothing() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()
        actResult = Result.success(BriefingActionAnswer(ok = true, view = deck("c")))
        duringAct = { runtime = second }

        assertTrue(observer.perform(shownBinding, "a", BriefingAction.SKIP).isFailure)

        assertEquals(listOf("a", "b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun accessLostWhileALoadIsInFlightShowsNoDeckAndSchedulesNoAlarm() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        duringLoad = { authorized = false; access = 2 }

        observer.refresh()

        assertNull(observer.view.value)
        assertNull(observer.deck.value)
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test
    fun accessLostAfterTheDeckShowedClearsItAndTheAlarm() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()

        authorized = false
        access = 2
        observer.clearIfRetired()

        assertNull(observer.view.value)
        assertEquals(1, alarms.cancels)
    }

    @Test
    fun accessThatCameBackKeepsTheOldDeckRetired() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()

        access = 2
        observer.clearIfRetired()

        assertNull(observer.view.value)
    }

    @Test
    fun anUndoAfterARuntimeChangeIsRefusedAndSendsNothing() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("b"))
        observer.refresh()
        val bound = observer.deck.value!!.binding

        runtime = second

        assertTrue(observer.perform(bound, "a", BriefingAction.UNDO).isFailure)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun anActionAnswerAfterAccessLossChangesNothing() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()
        actResult = Result.success(BriefingActionAnswer(ok = true, view = deck("c")))
        duringAct = { authorized = false; access = 2 }

        assertTrue(observer.perform(shownBinding, "a", BriefingAction.SKIP).isFailure)

        assertEquals(listOf("a", "b"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun theShownDeckCarriesTheBindingItCameFrom() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a"))
        observer.refresh()

        assertEquals(shownBinding, observer.deck.value?.binding)
        assertTrue(observer.serves(shownBinding))

        runtime = second
        observer.clearIfRetired()

        assertNull(observer.deck.value)
        assertFalse(observer.serves(shownBinding))
    }

    @Test
    fun theAccessSubscriptionDropsARetiredDeckEvenWhenTheReplacementReadFails() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        val status = MutableStateFlow<Session.Status>(Session.Status.Live)
        val epoch = MutableStateFlow(1)
        val generation = MutableStateFlow(1)
        observer.start(backgroundScope, status, MutableStateFlow(Session.RestoreState.Ready), epoch, generation)
        runCurrent()
        assertEquals(listOf("a"), observer.view.value?.cards?.map { it.id })
        val cancelsBefore = alarms.cancels

        loadResult = Result.failure(java.io.IOException("offline"))
        access = 2
        generation.value = 2
        runCurrent()

        assertNull(observer.view.value)
        assertNull(observer.deck.value)
        assertEquals(cancelsBefore + 1, alarms.cancels)
    }

    @Test
    fun aLiveStatusDropsARetiredDeckBeforeItsFailedRead() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()
        val cancelsBefore = alarms.cancels

        access = 2
        loadResult = Result.failure(java.io.IOException("offline"))
        observer.refresh()

        assertNull(observer.view.value)
        assertEquals(cancelsBefore + 1, alarms.cancels)
    }

    @Test
    fun theRuntimeSubscriptionDropsADeckOfARetiredRuntime() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()
        val epoch = MutableStateFlow(1)
        observer.start(backgroundScope, MutableStateFlow<Session.Status>(Session.Status.Connecting), MutableStateFlow(Session.RestoreState.Ready), epoch, MutableStateFlow(1))
        runCurrent()

        runtime = second
        epoch.value = 2
        runCurrent()

        assertNull(observer.deck.value)
        assertEquals(1, alarms.cancels)
    }

    @Test
    fun aBriefingRefusalAtAnActionClearsTheDeckAndTheAlarmButNotTheAccess() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b", morningAt = 5_000L))
        observer.refresh()
        actResult = Result.failure(BriefingRefused())

        assertTrue(observer.perform(shownBinding, "a", BriefingAction.SKIP).isFailure)

        assertNull(observer.view.value)
        assertNull(observer.deck.value)
        assertEquals(1, alarms.cancels)
        assertEquals(1, alarms.withdrawals)
        assertTrue(authorized)
        assertFalse(observer.serves(shownBinding))
        assertTrue(observer.perform(shownBinding, "b", BriefingAction.UNDO).isFailure)
        assertEquals(1, actions.size)
    }

    @Test
    fun aDeckReadAfterARefusalIsShownAgain() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a"))
        observer.refresh()
        actResult = Result.failure(BriefingRefused())
        observer.perform(shownBinding, "a", BriefingAction.SKIP)

        observer.refresh()

        assertEquals(listOf("a"), observer.view.value?.cards?.map { it.id })
        assertFalse(observer.serves(shownBinding))
        assertTrue(observer.serves(observer.deck.value!!.binding))
    }

    @Test
    fun aRefusedReadClearsTheDeckAndRefusesLaterActions() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer.refresh()
        loadResult = Result.success(null)

        observer.refresh()

        assertNull(observer.deck.value)
        assertEquals(1, alarms.cancels)
        assertFalse(observer.serves(shownBinding))
        assertTrue(observer.perform(shownBinding, "a", BriefingAction.UNDO).isFailure)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun aCallbackKeptWithAnOldBindingIsRefusedAfterTheBindingChanges() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a"))
        observer.refresh()
        val kept = observer.deck.value!!.binding

        runtime = second
        loadResult = Result.success(deck("a"))
        observer.refresh()

        assertEquals(second, observer.deck.value?.binding?.access?.runtime)
        assertTrue(observer.perform(kept, "a", BriefingAction.ACCEPT).isFailure)
        assertTrue(actions.isEmpty())
        assertEquals(listOf("a"), observer.view.value?.cards?.map { it.id })
    }

    @Test
    fun aReadThatStartedBeforeARefusalDoesNotRestoreTheDeckOrTheAlarm() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a"))
        observer.refresh()
        val old = observer.deck.value!!.binding
        actResult = Result.failure(BriefingRefused())
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        duringLoad = {
            duringLoad = {}
            observer.perform(old, "a", BriefingAction.SKIP)
        }

        observer.refresh()

        assertNull(observer.view.value)
        assertNull(observer.deck.value)
        assertTrue(alarms.scheduled.isEmpty())
        assertEquals(1, alarms.withdrawals)
    }

    @Test
    fun aReadStartedAfterTheRefusalRestoresTheDeckForTheNewRenderOnly() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b"))
        observer.refresh()
        val old = observer.deck.value!!.binding
        actResult = Result.failure(BriefingRefused())
        observer.perform(old, "a", BriefingAction.SKIP)
        assertNull(observer.deck.value)

        loadResult = Result.success(deck("a", "b", morningAt = 5_000L))
        observer.refresh()
        val fresh = observer.deck.value!!.binding

        assertEquals(old.access, fresh.access)
        assertEquals(old.generation + 1, fresh.generation)
        assertEquals(listOf(5_000L), alarms.scheduled)
        assertEquals(listOf(fresh.generation), alarms.generations)
        val sent = actions.size
        assertTrue(observer.perform(old, "a", BriefingAction.SKIP).isFailure)
        assertEquals(sent, actions.size)
        actResult = Result.success(BriefingActionAnswer(ok = true))
        assertTrue(observer.perform(fresh, "a", BriefingAction.SKIP).isSuccess)
        assertEquals(listOf("b"), observer.view.value?.cards?.map { it.id })
        assertEquals(fresh, observer.deck.value?.binding)
    }

    @Test
    fun anActionAnswerThatArrivesAfterARefusalIsDropped() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("a", "b", morningAt = 5_000L))
        observer.refresh()
        val old = observer.deck.value!!.binding
        actResult = Result.success(BriefingActionAnswer(ok = true, view = deck("c", morningAt = 9_000L)))
        duringAct = {
            duringAct = {}
            loadResult = Result.success(null)
            observer.refresh()
        }

        assertTrue(observer.perform(old, "a", BriefingAction.SKIP).isFailure)

        assertNull(observer.view.value)
        assertNull(observer.deck.value)
        assertEquals(listOf(5_000L), alarms.scheduled)
        assertEquals(1, alarms.withdrawals)
    }

    @Test
    fun anUndoReadThatStartedBeforeARefusalIsDropped() = runTest {
        val observer = observer()
        loadResult = Result.success(deck("b"))
        observer.refresh()
        val old = observer.deck.value!!.binding
        loadResult = Result.success(deck("a", "b", morningAt = 5_000L))
        actResult = Result.success(BriefingActionAnswer(ok = true))
        duringLoad = {
            duringLoad = {}
            actResult = Result.failure(BriefingRefused())
            observer.perform(old, "b", BriefingAction.SKIP)
        }

        observer.perform(old, "a", BriefingAction.UNDO)

        assertNull(observer.view.value)
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test
    fun aSavedPlanWithNoDeckIsWithdrawnByALossBeforeTheFirstRead() = runTest {
        alarms.planned = "c1"
        val losses = MutableStateFlow(3)
        observer().start(
            backgroundScope,
            MutableStateFlow<Session.Status>(Session.Status.Connecting),
            MutableStateFlow(Session.RestoreState.Ready),
            MutableStateFlow(0),
            losses,
        )
        runCurrent()
        assertEquals(0, alarms.withdrawals)

        losses.value = 4
        runCurrent()

        assertEquals(1, alarms.withdrawals)
        assertNull(alarms.planned)
    }

    @Test
    fun aSavedPlanWithNoDeckIsWithdrawnWhenTheActiveConnectionChanges() = runTest {
        alarms.planned = "c1"
        val epoch = MutableStateFlow(0)
        observer().start(
            backgroundScope,
            MutableStateFlow<Session.Status>(Session.Status.Connecting),
            MutableStateFlow(Session.RestoreState.Ready),
            epoch,
            MutableStateFlow(0),
        )
        runCurrent()
        assertEquals(0, alarms.withdrawals)

        runtime = Session.RuntimeBinding("c2", 2)
        epoch.value = 1
        runCurrent()

        assertEquals(1, alarms.withdrawals)
    }

    @Test
    fun aSavedPlanOfTheSameConnectionIsKeptWhileTheRuntimeEpochMoves() = runTest {
        alarms.planned = "c1"
        val epoch = MutableStateFlow(0)
        val restore = MutableStateFlow<Session.RestoreState>(Session.RestoreState.Pending)
        runtime = Session.RuntimeBinding("c2", 1)
        observer().start(
            backgroundScope,
            MutableStateFlow<Session.Status>(Session.Status.Connecting),
            restore,
            epoch,
            MutableStateFlow(0),
        )
        runCurrent()

        epoch.value = 1
        runCurrent()
        assertEquals(0, alarms.withdrawals)

        runtime = first
        epoch.value = 2
        restore.value = Session.RestoreState.Ready
        runCurrent()

        assertEquals(0, alarms.withdrawals)
        assertEquals("c1", alarms.planned)
    }

    @Test
    fun aSavedPlanOfAnotherConnectionIsWithdrawnWhenTheRestoreBecomesReady() = runTest {
        alarms.planned = "c9"
        val restore = MutableStateFlow<Session.RestoreState>(Session.RestoreState.Pending)
        observer().start(
            backgroundScope,
            MutableStateFlow<Session.Status>(Session.Status.Connecting),
            restore,
            MutableStateFlow(0),
            MutableStateFlow(0),
        )
        runCurrent()
        assertEquals(0, alarms.withdrawals)

        restore.value = Session.RestoreState.Ready
        runCurrent()

        assertEquals(1, alarms.withdrawals)
    }

    @Test
    fun aSwitchWhileTheBindingIsMissingIsCaughtWhenTheNewRuntimeGoesLiveWithAFailedRead() = runTest {
        alarms.planned = "c1"
        runtime = null
        val epoch = MutableStateFlow(0)
        val status = MutableStateFlow<Session.Status>(Session.Status.Connecting)
        observer().start(backgroundScope, status, MutableStateFlow(Session.RestoreState.Ready), epoch, MutableStateFlow(0))
        runCurrent()

        epoch.value = 1
        runCurrent()
        assertEquals(0, alarms.withdrawals)

        runtime = Session.RuntimeBinding("c2", 2)
        loadResult = Result.failure(java.io.IOException("offline"))
        status.value = Session.Status.Live
        runCurrent()

        assertEquals(1, alarms.withdrawals)
        assertNull(alarms.planned)
    }

    @Test
    fun aSwitchWhileTheBindingStillNamesTheOldRuntimeIsCaughtOnLive() = runTest {
        alarms.planned = "c1"
        val epoch = MutableStateFlow(0)
        val status = MutableStateFlow<Session.Status>(Session.Status.Connecting)
        observer().start(backgroundScope, status, MutableStateFlow(Session.RestoreState.Ready), epoch, MutableStateFlow(0))
        runCurrent()

        epoch.value = 1
        runCurrent()
        assertEquals(0, alarms.withdrawals)

        runtime = Session.RuntimeBinding("c2", 2)
        loadResult = Result.failure(java.io.IOException("offline"))
        status.value = Session.Status.Live
        runCurrent()

        assertEquals(1, alarms.withdrawals)
    }

    @Test
    fun aSwitchIsCaughtOnAnOfflineStatusOnceTheConnectionIsKnown() = runTest {
        alarms.planned = "c1"
        runtime = null
        val status = MutableStateFlow<Session.Status>(Session.Status.Connecting)
        observer().start(backgroundScope, status, MutableStateFlow(Session.RestoreState.Ready), MutableStateFlow(0), MutableStateFlow(0))
        runCurrent()

        runtime = Session.RuntimeBinding("c2", 2)
        status.value = Session.Status.Offline("down")
        runCurrent()

        assertEquals(1, alarms.withdrawals)
    }

    @Test
    fun aShownReminderOfAnotherConnectionIsTakenDownWithNoDeckAndNoPlan() = runTest {
        alarms.posted = "c1"
        val epoch = MutableStateFlow(0)
        observer().start(
            backgroundScope,
            MutableStateFlow<Session.Status>(Session.Status.Connecting),
            MutableStateFlow(Session.RestoreState.Ready),
            epoch,
            MutableStateFlow(0),
        )
        runCurrent()
        assertEquals(0, alarms.postedWithdrawals)

        runtime = Session.RuntimeBinding("c2", 2)
        epoch.value = 1
        runCurrent()

        assertEquals(1, alarms.postedWithdrawals)
        assertNull(alarms.posted)
        assertEquals(0, alarms.withdrawals)
    }

    @Test
    fun aShownReminderOfTheSameConnectionIsKept() = runTest {
        alarms.posted = "c1"
        val epoch = MutableStateFlow(0)
        observer().start(
            backgroundScope,
            MutableStateFlow<Session.Status>(Session.Status.Connecting),
            MutableStateFlow(Session.RestoreState.Ready),
            epoch,
            MutableStateFlow(0),
        )
        runCurrent()

        runtime = second
        epoch.value = 1
        runCurrent()

        assertEquals(0, alarms.postedWithdrawals)
        assertEquals("c1", alarms.posted)
    }

    @Test
    fun theDeckPlanCarriesTheConnectionOfItsBinding() = runTest {
        loadResult = Result.success(deck("a", morningAt = 5_000L))
        observer().refresh()

        assertEquals("c1", alarms.planned)
    }

    @Test
    fun aSwitchIsCaughtFromTheSelectedConnectionWhileTheStatusStaysConnecting() = runTest {
        alarms.planned = "c1"
        alarms.posted = "c1"
        runtime = null
        var selected: String? = "c1"
        val selection = MutableStateFlow<String?>("c1")
        val status = MutableStateFlow<Session.Status>(Session.Status.Connecting)
        BriefingObserver(
            load = { _ -> loadResult },
            act = { _, _, _ -> actResult },
            alarms = alarms,
            binding = { null },
            isServing = { false },
            now = { now },
            activeConnection = { selected },
        ).start(
            backgroundScope,
            status,
            MutableStateFlow(Session.RestoreState.Ready),
            MutableStateFlow(0),
            MutableStateFlow(0),
            selection,
        )
        runCurrent()
        assertEquals(0, alarms.withdrawals + alarms.postedWithdrawals)

        selected = "c2"
        selection.value = "c2"
        status.value = Session.Status.Connecting
        runCurrent()

        assertNull(alarms.posted)
        assertNull(alarms.planned)
    }

    @Test
    fun aSelectedConnectionChangeWithdrawsNothingWhileTheRestoreIsPending() = runTest {
        alarms.planned = "c1"
        alarms.posted = "c1"
        var selected: String? = "c1"
        val selection = MutableStateFlow<String?>("c1")
        BriefingObserver(
            load = { _ -> loadResult },
            act = { _, _, _ -> actResult },
            alarms = alarms,
            binding = { null },
            isServing = { false },
            now = { now },
            activeConnection = { selected },
        ).start(
            backgroundScope,
            MutableStateFlow<Session.Status>(Session.Status.Connecting),
            MutableStateFlow(Session.RestoreState.Pending),
            MutableStateFlow(0),
            MutableStateFlow(0),
            selection,
        )
        runCurrent()

        selected = "c2"
        selection.value = "c2"
        runCurrent()

        assertEquals("c1", alarms.posted)
        assertEquals("c1", alarms.planned)
    }
}

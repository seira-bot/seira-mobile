package bot.seira.companion.briefing

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import bot.seira.companion.core.BriefingCard
import bot.seira.companion.core.BriefingView
import bot.seira.companion.core.Session
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BriefingColdStartTest {
    private lateinit var context: Application
    private lateinit var manager: NotificationManager
    private lateinit var alarms: MorningAlarms

    private val status = MutableStateFlow<Session.Status>(Session.Status.Unpaired)
    private val restore = MutableStateFlow<Session.RestoreState>(Session.RestoreState.Pending)
    private var restored = false

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        MorningPlan.clear(context)
        alarms = MorningAlarms(context)
    }

    private fun reminderShown() = manager.activeNotifications.any { it.id == MorningNotification.NOTIFICATION_ID }

    private fun alarm(at: Long, generation: Int) = Intent(MorningAlarms.ACTION_ALARM)
        .putExtra(MorningAlarms.EXTRA_AT, at)
        .putExtra(MorningAlarms.EXTRA_GENERATION, generation)
        .putExtra(MorningAlarms.EXTRA_PLAN, MorningPlan.id(context))

    private fun observer() = BriefingObserver(
        load = {
            Result.success(
                BriefingView(cards = listOf(BriefingCard(id = "a", swipe = "act", accept = "Go")), morningAt = 5_000L),
            )
        },
        act = { _, _, _ -> Result.failure(IllegalStateException("unused")) },
        alarms = alarms,
        binding = { if (restored) Session.AccessBinding(Session.RuntimeBinding("c1", 1), 1) else null },
        isServing = { restored },
        now = { 1_000L },
    )

    private fun TestScope.processStart(observer: BriefingObserver) {
        observer.start(backgroundScope, status, restore, MutableStateFlow(0), MutableStateFlow(0))
        runCurrent()
    }

    @Test
    fun aRestoreInProgressKeepsTheSavedPlanAndTheShownReminder() = runTest {
        alarms.schedule(5_000L, 0, "c1")
        MorningNotification.post(context)

        processStart(observer())

        assertTrue(MorningPlan.matches(context, 5_000L, 0, MorningPlan.id(context)))
        assertTrue(reminderShown())

        restored = true
        restore.value = Session.RestoreState.Ready
        status.value = Session.Status.Live
        runCurrent()

        assertTrue(MorningPlan.matches(context, 5_000L, 0, MorningPlan.id(context)))
        assertTrue(reminderShown())
    }

    @Test
    fun anAlarmThatStartsTheProcessPostsTheReminderAndTheFirstReadKeepsIt() = runTest {
        alarms.schedule(5_000L, 0, "c1")
        val observer = observer()
        processStart(observer)

        assertTrue(MorningNotification.deliver(context, alarm(5_000L, 0)))
        observer.refresh()

        assertTrue(reminderShown())
    }

    @Test
    fun aRestoreToTheSameConnectionKeepsThePlanAndTheAlarmStartedDelivery() = runTest {
        alarms.schedule(5_000L, 0, "c1")
        val epoch = MutableStateFlow(0)
        val observer = observer()
        observer.start(backgroundScope, status, restore, epoch, MutableStateFlow(0))
        runCurrent()

        restored = true
        epoch.value = 1
        restore.value = Session.RestoreState.Ready
        runCurrent()

        assertTrue(MorningPlan.matches(context, 5_000L, 0, MorningPlan.id(context)))
        assertTrue(MorningNotification.deliver(context, alarm(5_000L, 0)))
        assertTrue(reminderShown())
    }

    @Test
    fun aRestoreToAnotherComputerWithdrawsAPlanWithNoDeck() = runTest {
        alarms.schedule(5_000L, 0, "c9")
        val epoch = MutableStateFlow(0)
        val observer = observer()
        observer.start(backgroundScope, status, restore, epoch, MutableStateFlow(0))
        runCurrent()
        assertTrue(MorningPlan.matches(context, 5_000L, 0, MorningPlan.id(context)))

        restored = true
        epoch.value = 1
        restore.value = Session.RestoreState.Ready
        runCurrent()

        assertNull(MorningPlan.id(context))
    }

    @Test
    fun aRestoreThatEndsWithNoPairingWithdrawsThePlan() = runTest {
        alarms.schedule(5_000L, 0, "c1")
        val planned = alarm(5_000L, 0)
        MorningNotification.post(context)
        processStart(observer())
        assertTrue(MorningPlan.matches(context, 5_000L, 0, MorningPlan.id(context)))

        restore.value = Session.RestoreState.Unpaired
        runCurrent()

        assertNull(MorningPlan.id(context))
        assertFalse(reminderShown())
        assertFalse(MorningNotification.deliver(context, planned))
    }

    @Test
    fun aLossOfAccessAfterTheRestoreWithdrawsThePlan() = runTest {
        restored = true
        restore.value = Session.RestoreState.Ready
        status.value = Session.Status.Live
        alarms.schedule(5_000L, 0, "c1")
        processStart(observer())

        status.value = Session.Status.Unauthorized
        runCurrent()

        assertNull(MorningPlan.id(context))
    }
}

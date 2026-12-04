package bot.seira.companion.briefing

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MorningBriefingTest {
    private lateinit var context: Application
    private lateinit var manager: NotificationManager
    private lateinit var alarms: MorningAlarms

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        MorningPlan.clear(context)
        alarms = MorningAlarms(context)
    }

    private fun alarm(at: Long, generation: Int) = Intent(MorningAlarms.ACTION_ALARM)
        .putExtra(MorningAlarms.EXTRA_AT, at)
        .putExtra(MorningAlarms.EXTRA_GENERATION, generation)

    private fun reminderShown() = manager.activeNotifications.any { it.id == MorningNotification.NOTIFICATION_ID }

    @Test
    fun anAlarmOfTheCurrentPlanPostsTheReminder() {
        alarms.schedule(5_000L, 2)

        assertTrue(MorningNotification.deliver(context, alarm(5_000L, 2)))

        assertTrue(reminderShown())
    }

    @Test
    fun anAlarmOfAnOlderGenerationPostsNothing() {
        alarms.schedule(5_000L, 2)

        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 1)))

        assertFalse(reminderShown())
    }

    @Test
    fun anAlarmThatIsInDeliveryAfterACancelPostsNothing() {
        alarms.schedule(5_000L, 2)
        alarms.cancel()

        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 2)))

        assertFalse(reminderShown())
    }

    @Test
    fun aNewPlanReplacesTheOldOne() {
        alarms.schedule(5_000L, 1)
        alarms.schedule(9_000L, 2)

        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 1)))
        assertTrue(MorningNotification.deliver(context, alarm(9_000L, 2)))
    }

    @Test
    fun aPlanIsDeliveredOnce() {
        alarms.schedule(5_000L, 2)

        assertTrue(MorningNotification.deliver(context, alarm(5_000L, 2)))
        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 2)))
        assertEquals(1, manager.activeNotifications.count { it.id == MorningNotification.NOTIFICATION_ID })
    }

    @Test
    fun withdrawTakesDownAReminderThatIsAlreadyShown() {
        alarms.schedule(5_000L, 2)
        MorningNotification.deliver(context, alarm(5_000L, 2))
        assertTrue(reminderShown())

        alarms.withdraw()

        assertFalse(reminderShown())
    }

    @Test
    fun cancelKeepsAReminderThatIsAlreadyShown() {
        alarms.schedule(5_000L, 2)
        MorningNotification.deliver(context, alarm(5_000L, 2))

        alarms.cancel()

        assertTrue(reminderShown())
    }

    @Test
    fun withdrawAlsoEndsThePlan() {
        alarms.schedule(5_000L, 2)
        alarms.withdraw()

        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 2)))
    }
}

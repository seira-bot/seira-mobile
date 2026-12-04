package bot.seira.companion.briefing

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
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
        MorningPlan.clearPosted(context)
        alarms = MorningAlarms(context)
    }

    @After
    fun restoreWriter() {
        MorningPlan.writer = { it.commit() }
    }

    private fun alarm(at: Long, generation: Int, plan: String? = MorningPlan.id(context)) =
        Intent(MorningAlarms.ACTION_ALARM)
            .putExtra(MorningAlarms.EXTRA_AT, at)
            .putExtra(MorningAlarms.EXTRA_GENERATION, generation)
            .putExtra(MorningAlarms.EXTRA_PLAN, plan)

    private fun scheduledAlarms() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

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
        val old = alarm(5_000L, 1)
        alarms.schedule(9_000L, 2)

        assertFalse(MorningNotification.deliver(context, old))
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

    @Test
    fun aReplacementOfTheSameGenerationRefusesTheOldPlan() {
        alarms.schedule(5_000L, 2)
        val old = alarm(5_000L, 2)
        alarms.schedule(5_000L, 2)

        assertFalse(MorningNotification.deliver(context, old))
        assertFalse(reminderShown())
        assertTrue(MorningNotification.deliver(context, alarm(5_000L, 2)))
    }

    @Test
    fun anAlarmWithoutAPlanIdIsRefused() {
        alarms.schedule(5_000L, 2)

        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 2, plan = null)))
        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 2, plan = "other")))
    }

    @Test
    fun aNewAlarmObjectReadsThePersistedPlanAndCancelsIt() {
        alarms.schedule(5_000L, 2)
        val before = alarm(5_000L, 2)
        val id = MorningPlan.id(context)

        val restarted = MorningAlarms(context)

        assertEquals(id, MorningPlan.id(context))
        restarted.withdraw()
        assertEquals(0, scheduledAlarms().size)
        assertFalse(MorningNotification.deliver(context, before))
    }

    @Test
    fun everyPlanGetsANewIdThatIsNeverReused() {
        alarms.schedule(5_000L, 2)
        val first = MorningPlan.id(context)
        alarms.schedule(5_000L, 2)
        val second = MorningPlan.id(context)
        alarms.withdraw()
        alarms.schedule(5_000L, 2)

        assertTrue(first != second)
        assertTrue(MorningPlan.id(context) != first)
        assertTrue(MorningPlan.id(context) != second)
    }

    @Test
    fun aReplacementCancelsTheAlarmOfTheOldPlanAndWithdrawCancelsTheLast() {
        alarms.schedule(5_000L, 2)
        alarms.schedule(5_000L, 2)
        assertEquals(1, scheduledAlarms().size)

        alarms.withdraw()

        assertEquals(0, scheduledAlarms().size)
    }

    @Test
    fun aPlanThatCannotBeSavedSetsNoAlarmAndLeavesNoPendingIntent() {
        MorningPlan.writer = { false }

        alarms.schedule(5_000L, 2, "c1")

        assertEquals(0, scheduledAlarms().size)
        assertNull(MorningPlan.id(context))
        val intent = Intent(context, MorningBriefingReceiver::class.java).apply {
            action = MorningAlarms.ACTION_ALARM
            data = Uri.parse("seira://briefing/alarm/any")
        }
        assertNull(PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE))
    }

    @Test
    fun aPlanThatCannotBeClearedPostsNothing() {
        alarms.schedule(5_000L, 2)
        MorningPlan.writer = { false }

        assertFalse(MorningNotification.deliver(context, alarm(5_000L, 2)))

        assertFalse(reminderShown())
    }

    @Test
    fun theSavedPlanKeepsTheConnectionItWasMadeFor() {
        alarms.schedule(5_000L, 2, "c1")

        assertEquals("c1", alarms.plannedConnection())
        alarms.cancel()
        assertNull(alarms.plannedConnection())
    }

    @Test
    fun aDeliveredReminderKeepsItsConnectionAfterThePlanIsGone() {
        alarms.schedule(5_000L, 2, "c1")
        MorningNotification.deliver(context, alarm(5_000L, 2))

        assertNull(alarms.plannedConnection())
        assertEquals("c1", alarms.postedConnection())
        alarms.cancel()
        assertEquals("c1", alarms.postedConnection())
        assertTrue(reminderShown())
    }

    @Test
    fun aSwitchTakesDownAReminderThatWasDeliveredBeforeTheFirstRead() {
        alarms.schedule(5_000L, 2, "c1")
        MorningNotification.deliver(context, alarm(5_000L, 2))
        assertTrue(reminderShown())

        alarms.withdrawPosted()

        assertFalse(reminderShown())
        assertNull(alarms.postedConnection())
    }

    @Test
    fun withdrawForgetsTheConnectionOfAShownReminder() {
        alarms.schedule(5_000L, 2, "c1")
        MorningNotification.deliver(context, alarm(5_000L, 2))

        alarms.withdraw()

        assertNull(alarms.postedConnection())
    }

    @Test
    fun aNewPlanKeepsTheConnectionOfAShownReminder() {
        alarms.schedule(5_000L, 2, "c1")
        MorningNotification.deliver(context, alarm(5_000L, 2))

        alarms.schedule(9_000L, 3, "c2")

        assertEquals("c1", alarms.postedConnection())
        assertTrue(reminderShown())
    }

    private fun legacyAlarm(create: Boolean): PendingIntent? {
        val intent = Intent(context, MorningBriefingReceiver::class.java).apply {
            action = MorningAlarms.ACTION_ALARM
            data = Uri.parse("seira://briefing/alarm")
        }
        val flags = if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    @Test
    fun scheduleCancelAndWithdrawEachDropTheAlarmOfTheOlderBuild() {
        val actions = listOf<(MorningAlarms) -> Unit>(
            { it.schedule(5_000L, 2) },
            { it.cancel() },
            { it.withdraw() },
        )
        for (action in actions) {
            legacyAlarm(create = true)
            assertNotNull(legacyAlarm(create = false))

            action(alarms)

            assertNull(legacyAlarm(create = false))
            alarms.withdraw()
        }
    }

    private fun failWrite(number: Int) {
        var calls = 0
        MorningPlan.writer = { editor ->
            calls++
            if (calls == number) false else editor.commit()
        }
    }

    private fun olderReminderOfAnotherConnection(): Intent {
        alarms.schedule(5_000L, 1, "c1")
        MorningNotification.deliver(context, alarm(5_000L, 1))
        alarms.schedule(9_000L, 2, "c2")
        return alarm(9_000L, 2)
    }

    @Test
    fun aFailedPlanClearKeepsTheOlderReminderAndItsOwner() {
        val next = olderReminderOfAnotherConnection()
        failWrite(1)

        assertFalse(MorningNotification.deliver(context, next))

        assertTrue(reminderShown())
        assertEquals("c1", alarms.postedConnection())
    }

    @Test
    fun aFailedOwnerWriteTakesDownTheOlderReminderAndPostsNothing() {
        val next = olderReminderOfAnotherConnection()
        failWrite(2)

        assertFalse(MorningNotification.deliver(context, next))

        assertFalse(reminderShown())
        assertNull(MorningPlan.id(context))
    }
}

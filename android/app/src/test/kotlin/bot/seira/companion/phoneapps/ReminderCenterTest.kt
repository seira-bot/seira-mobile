package bot.seira.companion.phoneapps

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderList
import bot.seira.companion.core.ReminderRules
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderCenterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var context: Application
    private lateinit var alarms: AlarmManager
    private lateinit var manager: NotificationManager
    private lateinit var center: ReminderCenter
    private var now = 1_800_000_000_000L

    @BeforeTest
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        alarms = context.getSystemService(AlarmManager::class.java)
        manager = context.getSystemService(NotificationManager::class.java)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        center = ReminderCenter(
            PhoneReminderStore(File(folder.root, "reminders.json")),
            ReminderAlarms(context),
            ReminderNotifications(context),
        ) { now }
    }

    private fun set(id: String, due: Long?, list: ReminderList = ReminderList.REMINDERS) {
        center.store.update { ReminderRules.add(it, PhoneReminder(id, "Title $id", list = list.title, due = due, connectionId = "air"), now) }
        center.schedule()
    }

    private fun shown(id: String): Notification? = shadowOf(manager).getNotification(id, ReminderNotifications.NOTIFICATION_ID)

    private fun scheduled() = shadowOf(alarms).scheduledAlarms

    private fun press(action: String, id: String) = ReminderReceiver().handle(center, Intent(action, Uri.parse("seira://reminder/$id")))

    @Test
    fun oneSystemAlarmWaitsForTheNextReminder() {
        set("later", now + 2 * MINUTE)
        set("sooner", now + MINUTE, ReminderList.ALARMS)
        assertEquals(now + MINUTE, scheduled().single().triggerAtMs)
        assertNotNull(alarms.nextAlarmClock)

        center.delete("sooner")
        assertEquals(now + 2 * MINUTE, scheduled().single().triggerAtMs)
        center.delete("later")
        assertTrue(scheduled().isEmpty())
    }

    @Test
    fun withoutExactAlarmsItStillAlerts() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        set("a", now + MINUTE, ReminderList.ALARMS)
        assertEquals(now + MINUTE, scheduled().single().triggerAtMs)
        assertNull(alarms.nextAlarmClock)
    }

    @Test
    fun anAlarmRingsUntilThePersonActsAndAReminderDoesNot() {
        set("ring", now + MINUTE, ReminderList.ALARMS)
        set("note", now + MINUTE)
        now += MINUTE
        ReminderReceiver().handle(center, Intent(ReminderReceiver.ACTION_DUE))

        val ring = assertNotNull(shown("ring"))
        val note = assertNotNull(shown("note"))
        assertNotEquals(0, ring.flags and Notification.FLAG_INSISTENT)
        assertEquals(0, note.flags and Notification.FLAG_INSISTENT)
        assertEquals(ReminderNotifications.ALARMS, ring.channelId)
        assertEquals(ReminderNotifications.REMINDERS, note.channelId)
        assertTrue(scheduled().isEmpty())
    }

    @Test
    fun theLockScreenDoesNotShowTheTitle() {
        set("a", now + MINUTE)
        now += MINUTE
        center.alertDue()

        val notification = assertNotNull(shown("a"))
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertEquals("Reminder", notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test
    fun anAlarmThatIsMuchTooLateDoesNotRing() {
        set("a", now + MINUTE, ReminderList.ALARMS)
        now += MINUTE + ReminderRules.LATE_MS + 1
        ReminderReceiver().handle(center, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertEquals(ReminderNotifications.REMINDERS, assertNotNull(shown("a")).channelId)
    }

    @Test
    fun snoozeAlertsAgainAndDoneDoesNot() {
        set("a", now + MINUTE)
        now += MINUTE
        center.alertDue()

        press(ReminderReceiver.ACTION_SNOOZE, "a")
        assertNull(shown("a"))
        assertEquals(now + ReminderRules.SNOOZE_MS, scheduled().single().triggerAtMs)

        now += ReminderRules.SNOOZE_MS
        center.alertDue()
        assertNotNull(shown("a"))
        press(ReminderReceiver.ACTION_DONE, "a")
        assertNull(shown("a"))
        assertTrue(center.reminders.value.none { it.open })
        assertTrue(scheduled().isEmpty())
    }

    @Test
    fun aButtonOfADeletedReminderOnlyClosesIt() {
        press(ReminderReceiver.ACTION_DONE, "gone")
        press(ReminderReceiver.ACTION_SNOOZE, "gone")
        assertTrue(center.reminders.value.isEmpty())
    }

    @Test
    fun anAlertThatCannotBeSavedStillShowsOnce() {
        set("a", now + MINUTE)
        now += MINUTE
        folder.delete()
        val before = scheduled().size
        center.alertDue()

        assertNotNull(shown("a"))
        assertEquals(before, scheduled().size)
    }

    @Test
    fun aRemovedComputerLeavesNothingBehind() {
        set("a", now + MINUTE, ReminderList.ALARMS)
        set("b", now + 2 * MINUTE)
        now += MINUTE
        center.alertDue()
        center.keepOnly(setOf("air"))
        assertNotNull(shown("a"))

        center.keepOnly(emptySet())
        assertNull(shown("a"))
        assertTrue(center.reminders.value.isEmpty())
        assertTrue(scheduled().isEmpty())

        center.update { it + PhoneReminder("late", "A job that ends after the removal", due = now + MINUTE, connectionId = "air") }
        assertTrue(center.reminders.value.isEmpty())
        assertTrue(scheduled().isEmpty())
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}

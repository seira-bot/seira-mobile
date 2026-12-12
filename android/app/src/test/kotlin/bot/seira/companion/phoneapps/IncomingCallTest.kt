package bot.seira.companion.phoneapps

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import bot.seira.companion.MainActivity
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderList
import bot.seira.companion.core.ReminderRules
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IncomingCallTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var context: Application
    private lateinit var alarms: AlarmManager
    private lateinit var manager: NotificationManager
    private var now = 1_800_000_000_000L
    private var inCall = false

    @BeforeTest
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        alarms = context.getSystemService(AlarmManager::class.java)
        manager = context.getSystemService(NotificationManager::class.java)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @AfterTest
    fun tearDown() {
        IncomingCallAnswer.take(IncomingCallAnswer.requests.value)
    }

    private fun center(callsEnabled: Boolean = true) = ReminderCenter(
        PhoneReminderStore(File(folder.root, "reminders.json")),
        ReminderAlarms(context),
        ReminderNotifications(context),
        callsEnabled = callsEnabled,
        inCall = { inCall },
    ) { now }

    private fun ReminderCenter.set(id: String, due: Long = now + 1) = store.update {
        ReminderRules.add(it, PhoneReminder(id, "Stand up $id", list = ReminderList.CALLS.title, due = due), now)
    }

    private fun shown(id: String): Notification? = shadowOf(manager).getNotification(id, ReminderNotifications.NOTIFICATION_ID)

    private fun ringEnds() = shadowOf(alarms).scheduledAlarms.map { it.triggerAtMs }

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    @Test
    fun aDueCallRingsOverTheLockScreenUntilSomeoneActs() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()

        val ring = assertNotNull(shown("a"))
        assertEquals("a", center.ringing.value?.id)
        assertEquals(ReminderNotifications.CALLS, ring.channelId)
        assertEquals(Notification.CATEGORY_CALL, ring.category)
        assertNotNull(ring.fullScreenIntent)
        assertNotEquals(0, ring.flags and Notification.FLAG_INSISTENT)
        assertFalse(ring.publicVersion.extras.toString().contains("Stand up"))
        assertEquals(listOf(now + ReminderCenter.RING_MS), ringEnds())
    }

    @Test
    fun noAnswerBecomesAMissedCallThatCanBeSnoozed() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        now += ReminderCenter.RING_MS
        ReminderReceiver().handle(center, Intent(ReminderReceiver.ACTION_MISSED, Uri.parse("seira://reminder/a")))

        val missed = assertNotNull(shown("a"))
        assertNull(center.ringing.value)
        assertEquals(ReminderNotifications.REMINDERS, missed.channelId)
        assertTrue("Missed call" in missed.title())
        center.snooze("a")
        assertEquals(listOf(now + ReminderRules.SNOOZE_MS), ringEnds())
        now += ReminderRules.SNOOZE_MS
        center.alertDue()
        assertEquals("a", center.ringing.value?.id)
    }

    @Test
    fun declineEndsTheCall() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        center.done("a")
        assertNull(center.ringing.value)
        assertNull(shown("a"))
        assertTrue(ringEnds().isEmpty())
        center.missed("a")
        assertNull(shown("a"))
    }

    @Test
    fun aCallDoesNotRingOverAnotherOneOrLongAfterItsTime() {
        val center = center().apply {
            set("a")
            set("b")
        }
        now += 1
        center.alertDue()
        assertEquals("a", center.ringing.value?.id)
        assertTrue("Missed call" in assertNotNull(shown("b")).title())

        center.done("a")
        center.set("c")
        inCall = true
        now += 1
        center.alertDue()
        assertNull(center.ringing.value)
        assertTrue("Missed call" in assertNotNull(shown("c")).title())

        inCall = false
        center.set("d")
        now += ReminderRules.LATE_MS + 2
        center.alertDue()
        assertNull(center.ringing.value)
    }

    @Test
    fun aBotThatDeletesTheCallStopsTheRing() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        center.changed()
        assertEquals("a", center.ringing.value?.id)
        center.store.update { emptyList() }
        center.changed()
        assertNull(center.ringing.value)
        assertNull(shown("a"))
    }

    @Test
    fun aBuildWithoutLiveCallsShowsANotification() {
        val center = center(callsEnabled = false).apply { set("a") }
        now += 1
        center.alertDue()
        assertNull(center.ringing.value)
        assertEquals(ReminderNotifications.REMINDERS, assertNotNull(shown("a")).channelId)
    }

    @Test
    fun anAnswerIsUsedOnceAndGetsOld() {
        IncomingCallAnswer.request(100)
        assertFalse(IncomingCallAnswer.take(99, now = 100))
        assertTrue(IncomingCallAnswer.take(100, now = 200))
        assertFalse(IncomingCallAnswer.take(100, now = 200))
        IncomingCallAnswer.request(100)
        assertFalse(IncomingCallAnswer.take(100, now = 100_000))
    }

    private fun ringInApp(): ReminderCenter {
        val center = (context as SeiraApp).phoneApps.reminders
        val real = System.currentTimeMillis()
        center.store.update { listOf(PhoneReminder("x", "Stand up", list = ReminderList.CALLS.title, due = real - 1)) }
        center.alertDue()
        assertEquals("x", center.ringing.value?.id)
        return center
    }

    private fun answer() = Robolectric.buildActivity(
        IncomingCallActivity::class.java,
        IncomingCallActivity.intent(context, IncomingCallActivity.ACTION_ANSWER, "x"),
    ).create().get()

    @Test
    fun answerOpensTheAppWithARequestInMemoryOnly() {
        val center = ringInApp()
        val activity = answer()

        val opened = assertNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals(MainActivity::class.java.name, opened.component?.className)
        assertNull(opened.extras)
        assertNull(opened.data)
        assertNotEquals(0L, IncomingCallAnswer.requests.value)
        assertNull(center.ringing.value)
        assertTrue(center.reminders.value.none { it.open })
        assertTrue(activity.isFinishing)
    }

    @Test
    fun aLockedPhoneMustBeUnlockedFirst() {
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val center = ringInApp()
        val activity = answer()

        assertNull(center.ringing.value)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(0L, IncomingCallAnswer.requests.value)
        assertTrue(center.reminders.value.single().open)

        keyguard.setKeyguardLocked(false)
        assertNotNull(shadowOf(activity).nextStartedActivity)
        assertNotEquals(0L, IncomingCallAnswer.requests.value)
    }
}

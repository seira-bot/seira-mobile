package bot.seira.companion.phoneapps

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import bot.seira.companion.MainActivity
import bot.seira.companion.SeiraApp
import bot.seira.companion.core.Connection
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderList
import bot.seira.companion.core.ReminderRules
import bot.seira.companion.ui.WiringScene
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
import kotlinx.coroutines.runBlocking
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
        IncomingCallAnswer.requests.value?.let(IncomingCallAnswer::take)
    }

    private fun center(callsEnabled: Boolean = true) = ReminderCenter(
        PhoneReminderStore(File(folder.root, "reminders.json")),
        ReminderAlarms(context),
        ReminderNotifications(context),
        callsEnabled = callsEnabled,
        inCall = { inCall },
    ) { now }

    private fun ReminderCenter.set(id: String, due: Long = now + 1) = store.update {
        ReminderRules.add(it, PhoneReminder(id, "Stand up $id", list = ReminderList.CALLS.title, due = due, scheduledCall = true), now)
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
        val due = now
        now += ReminderCenter.RING_MS
        ReminderReceiver().handle(center, Intent(ReminderReceiver.ACTION_MISSED, reminderUri("a", due)))

        val missed = assertNotNull(shown("a"))
        assertNull(center.ringing.value)
        assertEquals(ReminderNotifications.REMINDERS, missed.channelId)
        assertTrue("Missed call" in missed.title())
        center.snooze("a", due)
        assertEquals(listOf(now + ReminderRules.SNOOZE_MS), ringEnds())
        now += ReminderRules.SNOOZE_MS
        center.alertDue()
        assertEquals("a", center.ringing.value?.id)
    }

    @Test
    fun aMissedCallCannotStartFromAnOldAnswerAction() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        center.missed("a", now)
        assertFalse(center.silenceCall("a", now))
        assertNull(center.answer("a", now))
        assertTrue("Missed call" in assertNotNull(shown("a")).title())
    }

    @Test
    fun anUnlockAfterTheRingDeadlineCannotStartACall() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        val due = now
        assertTrue(center.silenceCall("a", due))
        assertFalse(center.silenceCall("a", due))
        assertEquals(listOf(due + ReminderCenter.RING_MS), ringEnds())
        now += ReminderCenter.RING_MS
        assertNull(center.answer("a", due))
        assertTrue("Missed call" in assertNotNull(shown("a")).title())
        assertTrue(center.reminders.value.single().open)
    }

    @Test
    fun declineEndsTheCall() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        center.done("a", now)
        assertNull(center.ringing.value)
        assertNull(shown("a"))
        assertTrue(ringEnds().isEmpty())
        center.missed("a", now)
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

        center.done("a", now)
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
        center.update { all -> all.map { it.copy(title = "New title") } }
        assertEquals("a", center.ringing.value?.id)
        center.update { emptyList() }
        assertNull(center.ringing.value)
        assertNull(shown("a"))
    }

    @Test
    fun aBotThatMovesTheCallStopsTheRingAndLeavesNoMissedCall() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        center.update { all -> all.map { it.copy(due = now + 60_000) } }
        assertNull(center.ringing.value)
        center.missed("a", now)
        assertNull(shown("a"))
        assertEquals(listOf(now + 60_000), ringEnds())
    }

    @Test
    fun anAnswerIsForTheCallThatRangOnly() {
        val center = center().apply { set("a") }
        val first = now + 1
        now += 1
        center.alertDue()
        center.update { all -> all.map { it.copy(due = now + 1) } }
        now += 1
        center.alertDue()

        assertNull(center.answer("a", first))
        assertEquals("a", center.ringing.value?.id)
        assertEquals("a", center.answer("a", now)?.id)
        assertNull(center.ringing.value)
        assertNull(center.answer("a", now))
    }

    @Test
    fun staleNotificationActionsAndRingEndLeaveTheRescheduledCallRinging() {
        val center = center().apply { set("a") }
        now += 1
        center.alertDue()
        val first = reminderUri("a", now)
        center.update { all -> all.map { it.copy(due = now + 1) } }
        now += 1
        center.alertDue()

        val receiver = ReminderReceiver()
        receiver.handle(center, Intent(ReminderReceiver.ACTION_DONE, first))
        receiver.handle(center, Intent(ReminderReceiver.ACTION_SNOOZE, first))
        receiver.handle(center, Intent(ReminderReceiver.ACTION_MISSED, first))

        assertEquals(now, center.ringing.value?.due)
        assertTrue(center.reminders.value.single().open)
        assertEquals(ReminderNotifications.CALLS, assertNotNull(shown("a")).channelId)
        assertEquals(listOf(now + ReminderCenter.RING_MS), ringEnds())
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
        val request = IncomingCallAnswer.Request("air", 100)
        IncomingCallAnswer.request("air", now = 100)
        assertFalse(IncomingCallAnswer.take(IncomingCallAnswer.Request("pro", 100), now = 100))
        assertTrue(IncomingCallAnswer.take(request, now = 200))
        assertFalse(IncomingCallAnswer.take(request, now = 200))
        IncomingCallAnswer.request("air", now = 100)
        assertFalse(IncomingCallAnswer.take(request, now = 100_000))
        IncomingCallAnswer.request("air", now = 100)
        assertFalse(IncomingCallAnswer.take(request, now = 99))
    }

    private fun ringInApp(): ReminderCenter {
        val center = (context as SeiraApp).phoneApps.reminders
        val real = System.currentTimeMillis()
        center.store.update { listOf(PhoneReminder("x", "Stand up", list = ReminderList.CALLS.title, due = real - 1, connectionId = "air", scheduledCall = true)) }
        center.alertDue()
        assertEquals("x", center.ringing.value?.id)
        return center
    }

    private fun answer() = Robolectric.buildActivity(
        IncomingCallActivity::class.java,
        IncomingCallActivity.intent(
            context,
            IncomingCallActivity.ACTION_ANSWER,
            (context as SeiraApp).phoneApps.reminders.reminders.value.single(),
        ),
    ).create().get()

    @Test
    fun answerOpensTheAppWithARequestInMemoryOnly() {
        val center = ringInApp()
        val activity = answer()

        val opened = assertNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals(MainActivity::class.java.name, opened.component?.className)
        assertNull(opened.extras)
        assertNull(opened.data)
        assertEquals("air", IncomingCallAnswer.requests.value?.connectionId)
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
        assertNull(IncomingCallAnswer.requests.value)
        assertTrue(center.reminders.value.single().open)

        keyguard.setKeyguardLocked(false)
        assertNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals("air", IncomingCallAnswer.requests.value?.connectionId)
    }

    /** The person taps Answer on a locked phone, then a bot changes the list, then the phone is unlocked. */
    private fun unlockAfter(change: (List<PhoneReminder>) -> List<PhoneReminder>) {
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val center = ringInApp()
        val activity = answer()
        center.store.update(change)

        keyguard.setKeyguardLocked(false)

        assertNull(IncomingCallAnswer.requests.value)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(activity.isFinishing)
        assertNull(shown("x"))
    }

    @Test
    fun cancellingTheOldUnlockLeavesTheRescheduledCallRinging() {
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val center = center().apply { set("x") }
        val apps = PhoneApps(
            preferences = PhoneAppsPreferences(context),
            reminders = center,
            calendar = PhoneCalendar(context.contentResolver),
            calendarGranted = { false },
            notificationsOn = { true },
            deviceName = { "Phone" },
            appVersion = "1.0",
        )
        SeiraApp::class.java.getDeclaredField("phoneApps").apply { isAccessible = true }.set(context, apps)
        now += 1
        center.alertDue()
        assertEquals(now, center.ringing.value?.due)
        val activity = answer()
        assertNull(center.ringing.value)

        val newDue = now + 1
        center.update { ReminderRules.change(it, "x", now) { call -> call.copy(due = newDue) } }
        now = newDue
        center.alertDue()
        assertEquals(newDue, center.ringing.value?.due)
        assertEquals(listOf(newDue + ReminderCenter.RING_MS), ringEnds())

        keyguard.setKeyguardLocked(true)

        assertEquals(newDue, center.ringing.value?.due)
        assertTrue(center.reminders.value.single().open)
        assertEquals(ReminderNotifications.CALLS, assertNotNull(shown("x")).channelId)
        assertEquals(listOf(newDue + ReminderCenter.RING_MS), ringEnds())
        assertNull(IncomingCallAnswer.requests.value)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun aCallThatIsCancelledDuringTheUnlockDoesNotStart() = unlockAfter { emptyList() }

    @Test
    fun aCallThatIsCompletedDuringTheUnlockDoesNotStart() = unlockAfter { ReminderRules.complete(it, "x", now) }

    @Test
    fun aCallThatIsMovedDuringTheUnlockDoesNotStart() = unlockAfter { listOf(it.single().copy(due = 4_000_000_000_000L)) }

    @Test
    fun aSwitchOfComputersDuringTheUnlockKeepsTheAnswerForTheComputerThatCalled() {
        val air = Connection(id = "air", name = "Desk", host = "127.0.0.1", port = 1)
        val pro = Connection(id = "pro", name = "Laptop", host = "127.0.0.1", port = 1)
        val session = WiringScene(connection = air, otherComputers = listOf(pro to "other-token")).session
        val app = context as SeiraApp
        SeiraApp::class.java.getDeclaredField("session").apply { isAccessible = true }.set(app, session)
        runBlocking { session.awaitRestored() }
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val call = ringInApp().reminders.value.single()
        assertNull(otherComputer(context, call))
        answer()

        runBlocking { session.activateComputer("pro") }
        assertEquals("Desk", callerName(context, call))
        keyguard.setKeyguardLocked(false)

        assertEquals("air", IncomingCallAnswer.requests.value?.connectionId)
        session.disconnect()
    }
}

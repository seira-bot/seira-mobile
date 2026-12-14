package bot.seira.companion.phoneapps

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import bot.seira.companion.core.Connection
import bot.seira.companion.core.PhoneCapability
import bot.seira.companion.core.PhoneJob
import bot.seira.companion.core.PhoneJobApi
import bot.seira.companion.core.PhoneJobCode
import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.PhoneJobOutcome
import bot.seira.companion.core.PhoneRegistration
import bot.seira.companion.ui.WiringScene
import java.io.File
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PhoneAppsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var context: Application
    private lateinit var apps: PhoneApps
    private var calendarGranted = true
    private var notificationsOn = true
    private var now = System.currentTimeMillis()
    private val air = Connection(id = "air", name = "Desk", host = "127.0.0.1", port = 1)
    private val pro = Connection(id = "pro", name = "Laptop", host = "127.0.0.1", port = 1)

    private class Computer : PhoneJobApi {
        val registrations = mutableListOf<PhoneRegistration>()
        var withdrawn = 0

        override suspend fun register(registration: PhoneRegistration) {
            registrations += registration
        }

        override suspend fun unregister() {
            withdrawn++
        }

        override suspend fun next(): PhoneJob? = awaitCancellation()
        override suspend fun lease(jobId: String) = true
        override suspend fun complete(jobId: String, outcome: PhoneJobOutcome) = Unit
    }

    @BeforeTest
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        apps = PhoneApps(
            preferences = PhoneAppsPreferences(context.getSharedPreferences("test", Context.MODE_PRIVATE)),
            reminders = ReminderCenter(
                PhoneReminderStore(File(folder.root, "reminders.json")),
                ReminderAlarms(context),
                ReminderNotifications(context),
            ) { now },
            calendar = PhoneCalendar(context.contentResolver),
            calendarGranted = { calendarGranted },
            notificationsOn = { notificationsOn },
            deviceName = { " ${"n".repeat(200)} " },
            appVersion = "1.0",
            io = Dispatchers.Unconfined,
        )
        apps.show(air)
    }

    private fun job(tool: String, vararg arguments: Pair<String, String>) =
        PhoneJob("j", tool, JsonObject(arguments.associate { (name, value) -> name to JsonPrimitive(value) }))

    private fun at(millis: Long) = Instant.ofEpochMilli(millis).toString()

    /** A bot of [computer] sets an alarm, one minute ahead. */
    private suspend fun alarm(title: String, computer: String, due: Long = now + 60_000): String {
        apps.run(job("PHONE_CREATE_REMINDER", "title" to title, "list" to "Alarms", "due" to at(due)), computer)
        return apps.savedReminders.value.single { it.title == title }.id
    }

    private fun shown(id: String) = shadowOf(context.getSystemService(NotificationManager::class.java))
        .getNotification(id, ReminderNotifications.NOTIFICATION_ID)

    private fun scheduled() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    private fun create() = PhoneJob("j", "PHONE_CREATE_REMINDER", JsonObject(mapOf("title" to JsonPrimitive("Milk"))))

    @Test
    fun everythingIsOffUntilThePersonTurnsItOn() = runTest {
        assertEquals(emptySet(), apps.state.value.allowed)
        val computer = Computer()
        apps.serve(computer, apps.state.value.allowed, "air")
        assertTrue(computer.registrations.isEmpty())
        assertEquals(0, computer.withdrawn)
    }

    @Test
    fun anAppNeedsTheChoiceAndThePermission() {
        calendarGranted = false
        notificationsOn = false
        apps.setCalendar("air", true)
        apps.setReminders("air", true)
        assertEquals(emptySet(), apps.state.value.allowed)

        calendarGranted = true
        notificationsOn = true
        apps.refresh()
        assertEquals(setOf(PhoneCapability.CALENDAR, PhoneCapability.REMINDERS), apps.state.value.allowed)
    }

    @Test
    fun registersWhatIsAllowedWithinTheLimitsOfTheServer() = runTest {
        apps.setReminders("air", true)
        val computer = Computer()
        repeat(2) {
            val serving = launch { apps.serve(computer, apps.state.value.allowed, "air") }
            runCurrent()
            serving.cancelAndJoin()
        }

        val registration = computer.registrations.first()
        assertEquals(mapOf("reminders" to "full"), registration.capabilities)
        assertEquals(120, registration.name.length)
        assertTrue(Regex("^[\\w-]{8,64}$").matches(registration.installId))
        assertEquals(registration, computer.registrations.last())
    }

    @Test
    fun turningTheLastAppOffWithdrawsThePhone() = runTest {
        apps.setReminders("air", true)
        val computer = Computer()
        val serving = launch { apps.serve(computer, apps.state.value.allowed, "air") }
        runCurrent()
        serving.cancelAndJoin()

        apps.setReminders("air", false)
        apps.serve(computer, apps.state.value.allowed, "air")
        assertEquals(1, computer.withdrawn)
    }

    @Test
    fun aJobForAnAppThatIsOffIsDenied() = runTest {
        val error = assertFailsWith<PhoneJobException> { apps.run(create(), "air") }
        assertEquals(PhoneJobCode.DENIED, error.code)
        assertTrue(apps.savedReminders.value.isEmpty())

        apps.setReminders("air", true)
        assertIs<PhoneJobOutcome.Ok>(apps.run(create(), "air"))
        assertEquals("Milk", apps.savedReminders.value.single().title)
    }

    @Test
    fun aToolOfAnotherPhoneAppIsUnsupported() = runTest {
        val error = assertFailsWith<PhoneJobException> { apps.run(PhoneJob("j", "PHONE_SEND_MESSAGE"), "air") }
        assertEquals(PhoneJobCode.UNSUPPORTED, error.code)
    }

    @Test
    fun theSystemQuestionIsAskedOnce() {
        assertTrue(apps.takeCalendarQuestion())
        assertEquals(false, apps.takeCalendarQuestion())
    }

    @Test
    fun aJobOfABotStopsTheAlarmThatRings() = runTest {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        apps.setReminders("air", true)
        val jobs = listOf<(String) -> PhoneJob>(
            { job("PHONE_COMPLETE_REMINDER", "id" to it) },
            { job("PHONE_DELETE_REMINDER", "id" to it) },
            { job("PHONE_UPDATE_REMINDER", "id" to it, "due" to at(now + 3_600_000)) },
        )
        jobs.forEachIndexed { index, change ->
            val rings = alarm("Rings $index", "air")
            now += 60_000
            val other = alarm("Waits $index", "air", due = now + 120_000)
            apps.reminders.alertDue()
            assertNotNull(shown(rings))

            assertIs<PhoneJobOutcome.Ok>(apps.run(change(rings), "air"))

            assertNull(shown(rings), "job $index")
            assertEquals(now + 120_000, scheduled().single().triggerAtMs)
            apps.deleteReminder(other)
        }
    }

    @Test
    fun aNewTitleLeavesTheAlarmRinging() = runTest {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        apps.setReminders("air", true)
        val id = alarm("Wake up", "air")
        now += 60_000
        apps.reminders.alertDue()
        apps.run(job("PHONE_UPDATE_REMINDER", "id" to id, "title" to "Get up"), "air")
        assertNotNull(shown(id))
    }

    @Test
    fun removingOneComputerKeepsTheRemindersOfTheOther() = runTest {
        val session = WiringScene(connection = air, otherComputers = listOf(pro to "other-token")).session
        apps.setReminders("air", true)
        apps.setReminders("pro", true)
        val kept = alarm("Pro", "pro", due = now + 120_000)
        alarm("Air", "air")
        val work = CoroutineScope(Dispatchers.Unconfined)
        apps.start(work, session)
        assertEquals(2, apps.savedReminders.value.size, "nothing is deleted before the session is restored")
        session.awaitRestored()
        assertEquals(2, apps.savedReminders.value.size)

        session.forgetConnection("air")
        assertEquals("pro", session.connection.value?.id)
        assertEquals(listOf(kept), apps.savedReminders.value.map { it.id })
        assertEquals(now + 120_000, scheduled().single().triggerAtMs)

        session.forgetConnection("pro")
        assertTrue(apps.savedReminders.value.isEmpty())
        assertTrue(scheduled().isEmpty())
        work.cancel()
        session.disconnect()
    }

    @Test
    fun anAppThatWasTurnedOffWithoutPermissionStaysOffAfterANewGrant() {
        apps.setCalendar("air", true)
        apps.setReminders("air", true)
        calendarGranted = false
        notificationsOn = false
        apps.refresh()
        assertTrue(apps.state.value.calendarWanted && apps.state.value.remindersWanted)

        apps.setCalendar("air", false)
        apps.setReminders("air", false)
        calendarGranted = true
        notificationsOn = true
        apps.refresh()
        assertEquals(emptySet(), apps.state.value.allowed)
    }

    @Test
    fun theCalendarOfOneComputerIsNotOpenToAnother() = runTest {
        val session = WiringScene(connection = air, otherComputers = listOf(pro to "other-token")).session
        val work = CoroutineScope(Dispatchers.Unconfined)
        apps.start(work, session)
        session.awaitRestored()
        apps.setCalendar("air", true)
        assertEquals(setOf(PhoneCapability.CALENDAR), apps.state.value.allowed)

        session.activateComputer("pro")

        assertEquals("pro", apps.state.value.computer?.id)
        assertEquals(false, apps.state.value.calendarWanted)
        val other = Computer()
        apps.serve(other, apps.allowed("pro"), "pro")
        assertTrue(other.registrations.isEmpty())
        assertEquals(0, other.withdrawn)
        val read = job("PHONE_LIST_EVENTS", "from" to at(now), "to" to at(now + 60_000))
        assertEquals(PhoneJobCode.DENIED, assertFailsWith<PhoneJobException> { apps.run(read, "pro") }.code)
        assertEquals(setOf(PhoneCapability.CALENDAR), apps.allowed("air"))

        session.activateComputer("air")
        assertTrue(apps.state.value.calendarWanted)
        work.cancel()
        session.disconnect()
    }

    @Test
    fun aComputerThatIsPairedAgainStartsWithEveryAppOff() = runTest {
        val session = WiringScene(connection = air, otherComputers = listOf(pro to "other-token")).session
        val work = CoroutineScope(Dispatchers.Unconfined)
        apps.setCalendar("air", true)
        apps.setCalendar("pro", true)
        apps.start(work, session)
        session.awaitRestored()
        assertEquals(setOf(PhoneCapability.CALENDAR), apps.allowed("air"))

        session.forgetConnection("air")

        assertEquals(emptySet(), apps.allowed("air"))
        assertEquals(setOf(PhoneCapability.CALENDAR), apps.allowed("pro"))
        work.cancel()
        session.disconnect()
    }
}

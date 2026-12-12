package bot.seira.companion.phoneapps

import android.app.Application
import android.content.Context
import bot.seira.companion.core.PhoneCapability
import bot.seira.companion.core.PhoneJob
import bot.seira.companion.core.PhoneJobApi
import bot.seira.companion.core.PhoneJobCode
import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.PhoneJobOutcome
import bot.seira.companion.core.PhoneRegistration
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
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
            ),
            calendar = PhoneCalendar(context.contentResolver),
            calendarGranted = { calendarGranted },
            notificationsOn = { notificationsOn },
            deviceName = { " ${"n".repeat(200)} " },
            appVersion = "1.0",
            io = Dispatchers.Unconfined,
        )
    }

    private fun create() = PhoneJob("j", "PHONE_CREATE_REMINDER", JsonObject(mapOf("title" to JsonPrimitive("Milk"))))

    @Test
    fun everythingIsOffUntilThePersonTurnsItOn() = runTest {
        assertEquals(emptySet(), apps.state.value.allowed)
        val computer = Computer()
        apps.serve(computer, apps.state.value.allowed)
        assertTrue(computer.registrations.isEmpty())
        assertEquals(0, computer.withdrawn)
    }

    @Test
    fun anAppNeedsTheChoiceAndThePermission() {
        calendarGranted = false
        notificationsOn = false
        apps.setCalendar(true)
        apps.setReminders(true)
        assertEquals(emptySet(), apps.state.value.allowed)

        calendarGranted = true
        notificationsOn = true
        apps.refresh()
        assertEquals(setOf(PhoneCapability.CALENDAR, PhoneCapability.REMINDERS), apps.state.value.allowed)
    }

    @Test
    fun registersWhatIsAllowedWithinTheLimitsOfTheServer() = runTest {
        apps.setReminders(true)
        val computer = Computer()
        repeat(2) {
            val serving = launch { apps.serve(computer, apps.state.value.allowed) }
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
        apps.setReminders(true)
        val computer = Computer()
        val serving = launch { apps.serve(computer, apps.state.value.allowed) }
        runCurrent()
        serving.cancelAndJoin()

        apps.setReminders(false)
        apps.serve(computer, apps.state.value.allowed)
        assertEquals(1, computer.withdrawn)
    }

    @Test
    fun aJobForAnAppThatIsOffIsDenied() = runTest {
        val error = assertFailsWith<PhoneJobException> { apps.run(create()) }
        assertEquals(PhoneJobCode.DENIED, error.code)
        assertTrue(apps.savedReminders.value.isEmpty())

        apps.setReminders(true)
        assertIs<PhoneJobOutcome.Ok>(apps.run(create()))
        assertEquals("Milk", apps.savedReminders.value.single().title)
    }

    @Test
    fun aToolOfAnotherPhoneAppIsUnsupported() = runTest {
        val error = assertFailsWith<PhoneJobException> { apps.run(PhoneJob("j", "PHONE_SEND_MESSAGE")) }
        assertEquals(PhoneJobCode.UNSUPPORTED, error.code)
    }

    @Test
    fun theSystemQuestionIsAskedOnce() {
        assertTrue(apps.takeCalendarQuestion())
        assertEquals(false, apps.takeCalendarQuestion())
    }
}

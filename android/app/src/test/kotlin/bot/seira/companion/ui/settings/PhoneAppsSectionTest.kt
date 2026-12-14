package bot.seira.companion.ui.settings

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.seira.companion.core.Connection
import bot.seira.companion.phoneapps.PhoneApps
import bot.seira.companion.phoneapps.PhoneAppsPreferences
import bot.seira.companion.phoneapps.PhoneCalendar
import bot.seira.companion.phoneapps.PhoneReminderStore
import bot.seira.companion.phoneapps.ReminderAlarms
import bot.seira.companion.phoneapps.ReminderCenter
import bot.seira.companion.phoneapps.ReminderNotifications
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.WiringScene
import java.io.File
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The switch shows the choice of the person. What Android allows has its own row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PhoneAppsSectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val folder = TemporaryFolder()

    private var calendarGranted = true
    private var notificationsOn = true

    private fun show(): PhoneApps {
        val context = compose.activity
        val apps = PhoneApps(
            preferences = PhoneAppsPreferences(context.getSharedPreferences("section", Context.MODE_PRIVATE)),
            reminders = ReminderCenter(
                PhoneReminderStore(File(folder.root, "reminders.json")),
                ReminderAlarms(context),
                ReminderNotifications(context),
            ),
            calendar = PhoneCalendar(context.contentResolver),
            calendarGranted = { calendarGranted },
            notificationsOn = { notificationsOn },
            deviceName = { "Pixel" },
            appVersion = "1.0",
        )
        val air = Connection(id = "air", name = "Desk", host = "127.0.0.1", port = 1)
        val scene = WiringScene(connection = air)
        apps.show(air)
        compose.setContent { CompanionTheme { Column { PhoneAppsSection(apps, scene.environment) } } }
        return apps
    }

    private fun switch(title: String) = compose.onNode(isToggleable() and hasText(title))

    @Test
    fun aWithdrawnPermissionKeepsTheChoiceAndTheOffAction() {
        val apps = show()
        switch("Calendar").performClick().assertIsOn()
        switch("Reminders and alarms").performClick().assertIsOn()
        compose.onNodeWithText("Allow calendar access").assertDoesNotExist()
        compose.onNodeWithText("Allow notifications").assertDoesNotExist()

        calendarGranted = false
        notificationsOn = false
        compose.runOnIdle { apps.refresh() }
        switch("Calendar").assertIsOn()
        switch("Reminders and alarms").assertIsOn()
        compose.onNodeWithText("Allow calendar access").assertExists()
        compose.onNodeWithText("Allow notifications").assertExists()

        switch("Calendar").performClick().assertIsOff()
        switch("Reminders and alarms").performClick().assertIsOff()
        compose.onNodeWithText("Allow calendar access").assertDoesNotExist()

        calendarGranted = true
        notificationsOn = true
        compose.runOnIdle { apps.refresh() }
        switch("Calendar").assertIsOff()
        switch("Reminders and alarms").assertIsOff()
        assertEquals(emptySet(), apps.state.value.allowed)
    }

    @Test
    fun theSwitchesAreForTheComputerThatIsNamed() {
        val apps = show()
        switch("Calendar").performClick().assertIsOn()
        compose.onNodeWithText("only for the bots on Desk", substring = true).assertExists()

        compose.runOnIdle { apps.show(Connection(id = "pro", name = "Laptop", host = "127.0.0.1", port = 1)) }

        compose.onNodeWithText("only for the bots on Laptop", substring = true).assertExists()
        switch("Calendar").assertIsOff()
    }
}

package bot.seira.companion.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Connection
import bot.seira.companion.core.NotificationTarget
import bot.seira.companion.notifications.NotificationFixture
import bot.seira.companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The paired app with a goal of one computer open, while the phone changes computers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComputerSwitchPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private val scene = WiringScene(
        connection = Connection(id = "first", name = "First", host = "127.0.0.1", port = 1),
        otherComputers = listOf(Connection(id = "second", name = "Second", host = "127.0.0.1", port = 1) to "second-token"),
    )
    private val session = scene.session
    private val goal = Destination.BoardGoal("goal:t1")
    private val restoration by lazy { StateRestorationTester(compose) }
    private var resolution by mutableStateOf<NotificationTapCoordinator.Resolution?>(null)

    private val navigator get() = requireNotNull(scene.environment.callUi.navigator.value)

    @Before
    fun openAGoal() {
        session.connect()
        compose.waitFor { session.connection.value?.id == "first" }
        restoration.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    PairedScreen(resolution = resolution, bondGeneration = 0, onCommit = { held, navigator ->
                        navigator.openFromNotification(held.chat)
                    })
                }
            }
        }
        compose.runOnIdle { navigator.push(goal) }
        compose.waitFor { goals() == 1 }
    }

    @After
    fun stop() = session.disconnect()

    private fun goals() = compose.onAllNodesWithTag("board-goal-screen").fetchSemanticsNodes().size

    private fun switchTo(id: String) {
        session.switchComputer(id)
        compose.waitFor { session.connection.value?.id == id }
        compose.waitForIdle()
    }

    @Test
    fun aGoalOfTheOldComputerCloses() {
        switchTo("second")
        compose.waitFor { goals() == 0 }
        assertEquals(listOf<Destination>(Destination.Roster), navigator.stack)
    }

    @Test
    fun theChatOfANotificationOfTheOtherComputerStaysOpen() {
        val bot = Chat.BotChat(NotificationFixture.bot("chief", "Maren", "chief-thread", chief = true))
        session.switchComputer("second")
        compose.waitFor { session.connection.value?.id == "second" }
        val target = requireNotNull(NotificationTarget.from("chief", "chief-thread", "second"))
        compose.runOnIdle { resolution = NotificationTapCoordinator.Resolution(1, bot, target) }
        // The chat waits for a fleet that never comes, and its spinner keeps Compose busy: no wait for idle from here on.
        compose.waitFor { navigator.current is Destination.Chat }

        val opened = CompanionNavigator().apply { openFromNotification(bot) }
        assertEquals(opened.stack, navigator.stack)
    }

    @Test
    fun aReconnectToTheSameComputerKeepsTheGoal() {
        session.disconnect()
        session.connect()
        switchTo("first")
        assertEquals(1, goals())
        assertEquals(goal, navigator.current)
    }

    @Test
    fun aRestartOfTheAppKeepsTheGoalOnTheSameComputerOnly() {
        restoration.emulateSavedInstanceStateRestore()
        compose.waitFor { goals() == 1 }
        assertEquals(goal, navigator.current)

        switchTo("second")
        compose.waitFor { goals() == 0 }
    }
}

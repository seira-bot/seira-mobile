package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouAndBotsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var answer = MockResponse().setResponseCode(500)

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/config") answer else MockResponse().setResponseCode(404)
        }
        server.start()
    }

    @After
    fun stop() {
        scene.session.disconnect()
        server.shutdown()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun mount(advanced: Boolean = true) {
        scene = WiringScene(
            connection = Connection(id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        scene.environment.chatPreferences.setAdvancedMode(advanced)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    if (showsPage) {
                        YouAndBotsScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenYouAndBots = { showsPage = true })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.status.value == Session.Status.Live }
    }

    private fun waitForText(text: String) =
        compose.waitFor { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun openPage() {
        compose.onNodeWithText("You and your bots").performScrollTo().performClick()
    }

    @Test
    fun `the page shows each value and no control`() {
        answer = json(
            """{"profile":{"name":"Ada Lovelace","email":""},"newBots":{"effort":"xhigh"},
                "rooms":{"turnTimeoutMinutes":1},"mcp":{"callTimeoutMinutes":10},
                "botMemory":{"gb":null,"autoGb":9.8,"machineGb":13.3,"protection":"slice","envGb":null},
                "threads":{"maxConcurrentPerBot":16}}""",
        )
        mount()
        openPage()
        waitForText("Ada Lovelace")
        val texts = listOf(
            "These are changed on the computer.", "About you", "Your name", "New bots", "Effort for new bots", "X-High",
            "Limits", "Stop a group turn after", "1 minute", "Tool time limit", "10 minutes",
            "Memory for bots", "Auto (9.8 GB)", "Parallel threads", "16",
        )
        for (text in texts) compose.onNodeWithText(text).assertExists()
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test
    fun `an older computer shows only the rows that it sends`() {
        answer = json("""{"profile":{"name":"Ada Lovelace","email":""},"rooms":{"turnTimeoutMinutes":5}}""")
        mount()
        openPage()
        waitForText("5 minutes")
        for (text in listOf("New bots", "Tool time limit", "Memory for bots", "Parallel threads")) {
            compose.onAllNodesWithText(text).assertCountEquals(0)
        }
    }

    @Test
    fun `simple mode has no row`() {
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("You and your bots").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("You and your bots")
    }

    @Test
    fun `a failed load says so and can be tried again`() {
        mount()
        openPage()
        waitForText("These settings could not be loaded.")
        answer = json("""{"threads":{"maxConcurrentPerBot":3}}""")
        compose.onNodeWithText("Try again").performClick()
        waitForText("Parallel threads")
        compose.onAllNodesWithText("These settings could not be loaded.").assertCountEquals(0)
    }
}

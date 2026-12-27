package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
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
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertTrue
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
class DesktopSettingsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val configMethods = CopyOnWriteArrayList<String>()
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var answer = MockResponse().setResponseCode(500)

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/config") {
                    configMethods += request.method.orEmpty()
                    answer
                } else {
                    MockResponse().setResponseCode(404)
                }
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
                        DesktopSettingsScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenDesktopSettings = { showsPage = true })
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
        waitForText("Desktops & browser")
        compose.onNodeWithText("Desktops & browser").performScrollTo().performClick()
    }

    private fun assertAbsent(vararg texts: String) =
        texts.forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }

    @Test
    fun `simple mode shows no row`() {
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        assertAbsent("Desktops & browser")
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("Desktops & browser")
    }

    @Test
    fun `a full answer shows every row and only reads`() {
        answer = json(
            """{"features":{"browser":true,"savedSteps":false,"savedStepsHere":true},"browserEngine":{"kind":"engine"},
                "browserProfiles":[{"id":"work","name":"Work"}],"localVm":{"mode":"per-bot"},
                "vps":{"configured":true},"box":{"configured":false}}""",
        )
        mount()
        openPage()
        waitForText("Built-in browser")
        val rows = listOf(
            "Built-in browser" to "Turned on",
            "Private desktops" to "Per bot",
            "Your own servers" to "Set up",
            "Cloud VM" to "Not set up",
            "Repeat computer tasks without AI" to "Turned off",
        )
        for ((name, value) in rows) {
            compose.onNodeWithText(name).assertTextContains(value)
        }
        compose.onNodeWithText("Work").assertExists()
        compose.onNodeWithText("To change these settings, open Settings → Desktops & browser in Seira on the computer.")
            .assertExists()
        for (name in listOf("Built-in browser", "Repeat computer tasks without AI")) {
            compose.onNodeWithText(name).performScrollTo().performClick()
        }
        compose.waitForIdle()
        assertTrue(configMethods.isNotEmpty() && configMethods.all { it == "GET" }, configMethods.toString())
    }

    @Test
    fun `an older answer hides the rows that it does not send`() {
        answer = json("""{"vps":{"configured":false}}""")
        mount()
        openPage()
        waitForText("Your own servers")
        compose.onNodeWithText("Your own servers").assertTextContains("Not set up")
        assertAbsent(
            "Built-in browser", "Private desktops", "Cloud VM", "Browser profiles", "Repeat computer tasks without AI",
        )
    }

    @Test
    fun `an answer with none of the settings says so`() {
        answer = json("{}")
        mount()
        openPage()
        waitForText("This computer does not send these settings. Update Seira on the computer to see them.")
    }

    @Test
    fun `a failed load has its own text and does not look like off`() {
        mount()
        openPage()
        waitForText("These settings could not be loaded.")
        assertAbsent("Built-in browser", "Turned off", "Not set up")

        answer = json("""{"features":{"browser":false},"browserEngine":{"kind":"unavailable","installable":true}}""")
        compose.onNodeWithText("Try again").performClick()
        waitForText("Built-in browser")
        compose.onNodeWithText("Built-in browser").assertTextContains("Turned off")
        compose.onNodeWithText("Not installed yet.").assertExists()
        assertAbsent("These settings could not be loaded.")
    }
}

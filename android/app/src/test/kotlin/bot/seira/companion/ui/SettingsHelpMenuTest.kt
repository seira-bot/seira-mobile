package bot.seira.companion.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsHelpMenuTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private var scene: WiringScene? = null
    private val healthReads = AtomicInteger(0)

    @Volatile
    private var healthBody = "{}"

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/health") {
                    healthReads.incrementAndGet()
                    MockResponse().setHeader("Content-Type", "application/json").setBody(healthBody)
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
    }

    @After
    fun stop() {
        scene?.session?.disconnect()
        server.shutdown()
    }

    private fun mount(advanced: Boolean, connection: Connection? = null): WiringScene {
        val mounted = WiringScene(
            connection = connection,
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        scene = mounted
        mounted.environment.chatPreferences.setAdvancedMode(advanced)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides mounted.environment) {
                CompanionTheme(darkTheme = false) { SettingsScreen(onBack = {}) }
            }
        }
        compose.waitForIdle()
        return mounted
    }

    private fun openAboutOnAConnectedPhone() {
        val mounted = mount(
            advanced = true,
            connection = Connection(id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port),
        )
        compose.runOnIdle { mounted.session.connect() }
        compose.waitFor { mounted.session.status.value == Session.Status.Live }
        compose.onNodeWithText("About Seira").performScrollTo().performClick()
        // The read starts when the sheet composes, and only a node read lets Compose catch up with the tap.
        compose.waitFor {
            compose.onAllNodesWithTag("about-sheet").fetchSemanticsNodes().isNotEmpty() && healthReads.get() > 0
        }
    }

    private fun assertOpens(label: String, url: String) {
        mount(advanced = true)
        compose.onNodeWithText(label).performScrollTo().performClick()
        val started: Intent? = Shadows.shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(Uri.parse(url), started.data)
    }

    @Test
    fun `simple mode shows none of the added entries`() {
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        for (label in listOf("Help Center", "What's new", "About Seira")) {
            compose.onAllNodesWithText(label).assertCountEquals(0)
        }
    }

    @Test
    fun `help center opens the docs that the desktop menu opens`() =
        assertOpens("Help Center", "https://github.com/seira-bot/seira/tree/main/docs")

    @Test
    fun `what's new opens the releases page`() =
        assertOpens("What's new", "https://github.com/seira-bot/seira/releases")

    @Test
    fun `about shows the version of the connected computer`() {
        healthBody = """{"app":"openmausbot","version":"0.1.55"}"""
        openAboutOnAConnectedPhone()
        compose.waitFor {
            compose.onAllNodesWithText("Connected to Fixture · version 0.1.55").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `about leaves out a computer that sends no version`() {
        healthBody = """{"app":"openmausbot"}"""
        openAboutOnAConnectedPhone()
        compose.waitForIdle()
        compose.onAllNodesWithText("Connected to Fixture", substring = true).assertCountEquals(0)
    }

    @Test
    fun `about without a computer asks nothing`() {
        mount(advanced = true)
        compose.onNodeWithText("About Seira").performScrollTo().performClick()
        compose.waitFor { compose.onAllNodesWithTag("about-sheet").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, healthReads.get())
    }
}

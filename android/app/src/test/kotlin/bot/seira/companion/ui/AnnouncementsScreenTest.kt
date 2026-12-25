package bot.seira.companion.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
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
class AnnouncementsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val reads = AtomicInteger(0)
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var answer = MockResponse().setResponseCode(404)

    private val card = """{"cards":[{"id":"hello","kind":"product","title":"Hello from Seira","body":"A new page.",
        "primary":{"label":"Read more","action":{"open_url":"https://example.com/hello"}},
        "starts":"2026-12-01T09:00:00Z","ends":"2099-01-01T00:00:00Z"}],
        "updatedAt":"2026-12-01T09:00:00Z","branded":false}"""

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/announcements") {
                    answer.also { reads.incrementAndGet() }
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
                        AnnouncementsScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenAnnouncements = { showsPage = true })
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

    private fun dots() = compose.onAllNodesWithContentDescription("New announcements", useUnmergedTree = true)

    @Test
    fun `the row has a dot until the person opens the page`() {
        answer = json(card)
        mount()
        waitForText("Announcements")
        dots().assertCountEquals(1)

        compose.onNodeWithText("Announcements").performScrollTo().performClick()
        waitForText("Hello from Seira")
        compose.onNodeWithText("A new page.").assertExists()
        compose.waitFor { scene.environment.chatPreferences.announcementsReadAt.value.containsKey("fx") }

        compose.runOnIdle { showsPage = false }
        waitForText("Announcements")
        dots().assertCountEquals(0)
    }

    @Test
    fun `a link of a card opens in the browser`() {
        answer = json(card)
        mount()
        waitForText("Announcements")
        compose.onNodeWithText("Announcements").performScrollTo().performClick()
        waitForText("Read more")
        compose.onNodeWithText("Read more").performClick()
        val started: Intent? = Shadows.shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(Uri.parse("https://example.com/hello"), started.data)
    }

    @Test
    fun `simple mode asks nothing and shows no row`() {
        answer = json(card)
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("Announcements").assertCountEquals(0)
        assertEquals(0, reads.get())
    }

    @Test
    fun `a computer without the page has no row`() {
        mount()
        compose.waitFor { reads.get() > 0 }
        compose.waitForIdle()
        compose.onAllNodesWithText("Announcements").assertCountEquals(0)
    }

    @Test
    fun `an empty list and a failed load each say so`() {
        answer = MockResponse().setResponseCode(500)
        mount()
        waitForText("Announcements")
        dots().assertCountEquals(0)
        compose.onNodeWithText("Announcements").performScrollTo().performClick()
        waitForText("Announcements could not be loaded.")
        assertEquals(emptyMap(), scene.environment.chatPreferences.announcementsReadAt.value)

        answer = json("""{"cards":[],"updatedAt":"2026-12-01T09:00:00Z","branded":false}""")
        compose.onNodeWithText("Try again").performClick()
        waitForText("Nothing has been announced here yet.")
        compose.onAllNodesWithText("Announcements could not be loaded.").assertCountEquals(0)
    }
}

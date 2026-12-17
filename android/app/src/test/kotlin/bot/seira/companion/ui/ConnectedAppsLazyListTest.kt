package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import bot.seira.companion.core.Connection
import bot.seira.companion.waitFor
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose UI test 1.9.4 resumes effects on an unconfined dispatcher. The
 * screen's effects would then resume on the HTTP client's thread, and a state
 * write there can leave the screen's derived state stale. A
 * [StandardTestDispatcher] resumes them on the main thread, as the app does.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectedAppsLazyListTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())

    private lateinit var server: MockWebServer
    private val hits = ConcurrentHashMap<String, AtomicInteger>()

    private val catalog = buildString {
        append("""{"configured":true,"cards":[""")
        append(
            (0 until 500).joinToString(",") { i ->
                """{"slug":"app$i","label":"App $i","blurb":"Blurb $i"}"""
            },
        )
        append("]}")
    }
    private val connected = """{"configured":true,"credentialStore":"ok","services":{}}"""

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                hits.getOrPut(path) { AtomicInteger(0) }.incrementAndGet()
                val body = when (path) {
                    "/api/connectors/catalog" -> catalog
                    "/api/connectors/connected" -> connected
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(body)
            }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun show() {
        val scene = WiringScene(connection = requireNotNull(Connection.parse(server.url("/").toString())))
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    ConnectedAppsScreen(onBack = {})
                }
            }
        }
        compose.waitFor {
            asked("/api/connectors/catalog") > 0 && asked("/api/connectors/connected") > 0 && composedCards() > 0
        }
        compose.waitForIdle()
    }

    private fun composedCards(): Int =
        compose.onAllNodesWithTag(CONNECTOR_CARD_TAG).fetchSemanticsNodes().size

    private fun asked(path: String): Int = hits[path]?.get() ?: 0

    @Test
    fun `a catalog of 500 cards composes only the cards that fit on screen`() {
        show()
        val composed = composedCards()
        assertTrue(composed in 1 until 50, "composed $composed of 500 cards")
    }

    @Test
    fun `typing filters the list and asks the computer for nothing more`() {
        show()
        assertEquals(1, asked("/api/connectors/catalog"))
        assertEquals(1, asked("/api/connectors/connected"))

        compose.onNode(hasSetTextAction()).performTextInput("app499")
        compose.waitForIdle()

        assertEquals(1, composedCards())
        compose.onNodeWithText("App 499").assertExists()
        compose.onNodeWithText("App 0").assertDoesNotExist()
        assertEquals(1, asked("/api/connectors/catalog"))
        assertEquals(1, asked("/api/connectors/connected"))
    }
}

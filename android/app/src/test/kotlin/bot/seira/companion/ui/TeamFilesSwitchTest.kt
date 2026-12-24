package bot.seira.companion.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import bot.seira.companion.core.Connection
import bot.seira.companion.ui.teamfiles.TeamFilesScreen
import bot.seira.companion.ui.theme.CompanionTheme
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Files page stays open while the phone changes computers, and must not carry one computer's folder over. */
@RunWith(RobolectricTestRunner::class)
class TeamFilesSwitchTest {
    @get:Rule
    val compose = createComposeRule()

    private val asked = CopyOnWriteArrayList<String>()
    private val first = computer(
        mapOf("" to entry("reports", "folder"), "reports" to entry("reports/q.txt", "file")),
    )
    private val second = computer(mapOf("" to entry("notes.txt", "file")), asked)
    private var scene: WiringScene? = null

    private fun entry(path: String, kind: String) =
        """{"name":"${path.substringAfterLast('/')}","path":"$path","kind":"$kind","size":1,"modifiedAt":1,"canDelete":false,"mine":false}"""

    private fun computer(folders: Map<String, String>, log: MutableList<String>? = null) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl
                if (url?.encodedPath != "/api/team-files") return MockResponse().setResponseCode(404)
                val path = url.queryParameter("path").orEmpty()
                log?.add(path)
                val entries = folders[path] ?: return MockResponse().setResponseCode(404)
                return MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"path":"$path","used":1,"cap":100,"uploadMax":50,"admin":false,"entries":[$entries]}""")
            }
        }
    }

    @Before
    fun start() {
        first.start()
        second.start()
    }

    @After
    fun stop() {
        scene?.session?.disconnect()
        first.shutdown()
        second.shutdown()
    }

    private fun openInsideAFolder(): WiringScene {
        val wiring = WiringScene(
            connection = Connection(id = "first", name = "First", host = "127.0.0.1", port = first.port),
            otherComputers = listOf(
                Connection(id = "second", name = "Second", host = "127.0.0.1", port = second.port) to "second-token",
            ),
        )
        scene = wiring
        wiring.session.connect()
        compose.waitUntil(TIMEOUT) { wiring.session.connection.value?.id == "first" }
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides wiring.environment) {
                CompanionTheme(darkTheme = false) { TeamFilesScreen(onBack = {}) }
            }
        }
        await("team-file-reports")
        compose.onNodeWithTag("team-file-reports").performClick()
        await("team-file-reports/q.txt")
        return wiring
    }

    private fun count(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun await(tag: String) = compose.waitUntil(TIMEOUT) { count(tag) == 1 }

    @Test
    fun anotherComputerStartsAtItsOwnTopFolder() {
        val wiring = openInsideAFolder()

        wiring.session.switchComputer("second")

        await("team-file-notes.txt")
        assertEquals(0, count("team-file-reports/q.txt"))
        assertEquals(emptyList<String>(), asked.filter { it.isNotEmpty() })
    }

    @Test
    fun reconnectingTheSameComputerKeepsTheFolder() {
        val wiring = openInsideAFolder()

        wiring.session.disconnect()
        wiring.session.connect()
        compose.waitForIdle()

        await("team-file-reports/q.txt")
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}

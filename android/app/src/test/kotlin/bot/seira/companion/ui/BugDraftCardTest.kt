package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Chat
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Message
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.decodeFromString
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w393dp-h852dp-xxhdpi")
class BugDraftCardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()
    private val forms = mutableListOf<URI>()
    private val server = MockWebServer()
    private lateinit var scene: WiringScene
    private val digest = "c".repeat(64)
    private val path = "/api/bug-reports/drafts/draft_001"

    @After
    fun close() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    private fun mount(
        direct: Boolean = true,
        browser: Boolean = true,
        reader: String = "member:7",
        description: String = "Full synthetic report",
    ): StateRestorationTester {
        val message = CompanionJson.decodeFromString<Message>(
            """{"id":"m","kind":"text","role":"user","at":1,"text":"Report this","bugOffer":{"id":"draft_001","for":"member:7","state":"offer","from":"devs"}}""",
        )
        val caller = bot().copy(messages = listOf(message))
        val form = "https://github.com/seira-bot/seira/issues/new?template=bug_report.yml&title=Example&version=2&what-happened=Short+copy"
        fun draft(state: String) = """{"id":"draft_001","from":"devs","state":"$state","title":"Example","description":"$description","diagnostics":"SYNTHETIC_MARKER","included":{"version":"2","platform":"test","activity":0},"direct":$direct,"formUrl":"$form","digest":"$digest"}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return when (request.path) {
                    "/api/config" -> MockResponse().setBody("""{"reader":"$reader"}""")
                    path -> MockResponse().setBody(draft("offer"))
                    "$path/send" -> MockResponse().setBody(draft(if (direct) "saved" else "opened"))
                    "$path/dismiss" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        scene = WiringScene(
            connection = Connection("fixture", "Fixture", "127.0.0.1", server.port),
            fleet = Fleet(listOf(caller), emptyList()),
            events = { flow { emit(StreamFrame(Frame.Hello("s:1", false))); awaitCancellation() } },
        )
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.status.value is Session.Status.Live }
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(
                LocalCompanion provides scene.environment,
                LocalConnectionPageOpener provides { url: URI -> forms.add(url); browser },
            ) {
                CompanionTheme(darkTheme = false) { MessageRow(Chat.BotChat(caller), message) }
            }
        }
        compose.waitFor { requests.any { it.path == "/api/config" } }
        return restoration
    }

    private fun visible(text: String) {
        compose.waitFor { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun review() {
        visible("Review")
        assertTrue(requests.none { it.path == path || it.method == "POST" })
        compose.onNodeWithText("Review").performClick()
        visible("SYNTHETIC_MARKER")
        visible("Full synthetic report")
        assertTrue(requests.none { it.method == "POST" })
        assertTrue(forms.isEmpty())
    }

    @Test
    fun restoringTheCardDropsThePrivatePreviewAndDoesNotRepeatActions() {
        val description = "Example ".repeat(1500) + "END_OF_REPORT"
        ShadowLog.clear()
        val restoration = mount(direct = false, description = description)
        visible("Review")
        compose.onNodeWithText("Review").performClick()
        visible(description)
        visible("Short copy")
        visible("SYNTHETIC_MARKER")
        restoration.emulateSavedInstanceStateRestore()
        visible("Review")
        compose.onAllNodesWithText("SYNTHETIC_MARKER").assertCountEquals(0)
        assertEquals(1, requests.count { it.path == path })
        assertTrue(requests.none { it.method == "POST" })
        assertTrue(forms.isEmpty())
        val markers = listOf("SYNTHETIC_MARKER", "END_OF_REPORT", "what-happened=Short+copy")
        val logged = ShadowLog.getLogs().joinToString("\n") { "${it.tag} ${it.msg}" }
        assertTrue(markers.none { it in logged })
        val app = compose.activity.applicationContext
        val stores = listOf(app.filesDir, app.cacheDir, app.noBackupFilesDir, app.dataDir.resolve("shared_prefs"))
        for (root in stores) {
            for (file in root.walkTopDown().filter { it.isFile }) {
                val contents = file.readText()
                assertTrue(markers.none { it in contents })
            }
        }
    }

    @Test
    fun onlyAnExplicitSendPostsTheReviewedDigest() {
        mount()
        review()
        compose.onNodeWithText("Send report").performScrollTo().performClick()
        visible("Queued on the computer. It will send the report later.")
        val post = requests.single { it.method == "POST" }
        assertEquals("$path/send", post.path)
        assertEquals("""{"digest":"$digest"}""", post.body.readUtf8())
        assertTrue(forms.isEmpty())
        compose.onAllNodesWithText("SYNTHETIC_MARKER").assertCountEquals(0)
    }

    @Test
    fun dismissClosesWithoutSending() {
        mount()
        review()
        compose.onNodeWithText("Dismiss").performScrollTo().performClick()
        compose.waitFor { requests.any { it.path == "$path/dismiss" } }
        assertEquals(1, requests.count { it.method == "POST" })
        assertTrue(requests.none { it.path == "$path/send" })
    }

    @Test
    fun aFormShowsTheActualShorterFieldsAndRequiresAnExplicitTap() {
        mount(direct = false)
        review()
        visible("Short copy")
        compose.onAllNodesWithText("Send report").assertCountEquals(0)
        compose.onNodeWithText("Open form").performScrollTo().performClick()
        visible("Form opened. Submit it on GitHub to publish.")
        assertEquals("github.com", forms.single().host)
        assertEquals(1, requests.count { it.path == "$path/send" })
    }

    @Test
    fun noBrowserDoesNotRecordAnOpening() {
        mount(direct = false, browser = false)
        review()
        compose.onNodeWithText("Open form").performScrollTo().performClick()
        visible("Review the report again before you continue.")
        assertEquals(1, forms.size)
        assertTrue(requests.none { it.method == "POST" })
    }

    @Test
    fun aDifferentReaderCannotReviewOrSend() {
        mount(reader = "other")
        compose.waitForIdle()
        compose.onAllNodesWithText("Review").assertCountEquals(0)
        assertTrue(requests.none { it.path == path || it.method == "POST" })
    }
}

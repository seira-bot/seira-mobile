package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotTask
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
import kotlin.test.assertEquals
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

/** The full-screen thread list against an offline loopback fixture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalTestApi::class)
class ThreadListScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val requests = java.util.concurrent.ConcurrentLinkedQueue<RecordedRequest>()

    private val fixture = bot().copy(
        threadId = "idle",
        messages = emptyList(),
        tasks = listOf(
            BotTask(threadId = "waiting", title = "Waiting thread", createdAt = 4.0, activity = "waiting-on-you"),
            BotTask(threadId = "working", title = "Working thread", createdAt = 3.0, activity = "working", busy = true),
            BotTask(threadId = "failed", title = "Failed thread", createdAt = 2.0, activity = "failed"),
            BotTask(threadId = "idle", title = "Idle thread", createdAt = 1.0),
            BotTask(threadId = "archived", title = "Archived thread", createdAt = 0.5, archivedAt = 1.0),
        ),
    )

    @Before
    fun startServer() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return when {
                    request.method == "POST" && request.path == "/api/bots/${fixture.id}/tasks" -> {
                        val created = fixture.copy(
                            threadId = "created",
                            tasks = fixture.tasks!! + BotTask(threadId = "created", title = "", createdAt = 9.0),
                        )
                        json("""{"bot":${CompanionJson.encodeToString(Bot.serializer(), created)}}""")
                    }
                    request.method != "GET" -> MockResponse().setResponseCode(503)
                    request.path == "/api/instances" -> json("""{"instances":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun stopServer() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    private fun mount(navigator: CompanionNavigator) {
        scene = WiringScene(
            connection = Connection(id = "list-fixture", name = "Offline fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(listOf(fixture), emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    val state by scene.session.state.collectAsState()
                    if (state.bot(fixture.id) != null) {
                        when (val destination = navigator.current) {
                            is Destination.Threads -> ThreadListScreen(
                                destination,
                                onBack = navigator::pop,
                                onOpenThread = navigator::openThreadFromList,
                            )
                            else -> androidx.compose.material3.Text("Fixture ${destination::class.simpleName}")
                        }
                    }
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.state.value.bot(fixture.id) != null }
        compose.waitForIdle()
    }

    private fun listNavigator() = CompanionNavigator(listOf(Destination.Roster, Destination.Threads(fixture.id)))

    private fun shown(title: String) = compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `rows carry their pill and the chips count the rows they open`() {
        mount(listNavigator())

        compose.onNodeWithTag("thread-filter.active").assertTextEquals("Active 4")
        compose.onNodeWithTag("thread-filter.waiting").assertTextEquals("Waiting on me 1")
        compose.onNodeWithTag("thread-filter.done").assertTextEquals("Done 1")

        // Active is the first view: four rows, with a pill on the three that have a state.
        for (title in listOf("Waiting thread", "Working thread", "Failed thread", "Idle thread")) {
            assertTrue(shown(title), title)
        }
        assertTrue(!shown("Archived thread"))
        compose.onNodeWithTag("thread-pill.waiting", useUnmergedTree = true).assertTextEquals("Waiting on you")
        compose.onNodeWithTag("thread-pill.working", useUnmergedTree = true).assertTextEquals("Working")
        compose.onNodeWithTag("thread-pill.failed", useUnmergedTree = true).assertTextEquals("Failed")
        compose.onNodeWithTag("thread-pill.idle", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a filter chip shows only its threads`() {
        mount(listNavigator())

        compose.onNodeWithTag("thread-filter.waiting").performClick()
        compose.waitFor { !shown("Working thread") }
        assertTrue(shown("Waiting thread"))
        assertTrue(!shown("Idle thread"))
        assertEquals(1, compose.onAllNodesWithText("Waiting on you").fetchSemanticsNodes().size)

        compose.onNodeWithTag("thread-filter.done").performClick()
        compose.waitFor { shown("Archived thread") }
        assertTrue(!shown("Waiting thread"))

        compose.onNodeWithTag("thread-filter.active").performClick()
        compose.waitFor { shown("Working thread") }
        assertTrue(!shown("Archived thread"))
    }

    @Test
    fun `a row opens its thread above the list and back returns to the list`() {
        val navigator = listNavigator()
        mount(navigator)

        compose.onNodeWithText("Failed thread").performClick()
        compose.waitFor { (navigator.current as? Destination.Chat)?.target?.threadId == "failed" }
        assertEquals(
            listOf(
                Destination.Roster,
                Destination.Threads(fixture.id),
                Destination.Chat(ChatTarget.Bot(fixture.id, "failed")),
            ),
            navigator.stack,
        )
        navigator.pop()
        assertEquals(Destination.Threads(fixture.id), navigator.current)
    }

    @Test
    fun `New thread opens an empty chat above the list`() {
        val navigator = listNavigator()
        mount(navigator)

        compose.onNodeWithContentDescription("New thread").performClick()
        compose.waitFor { (navigator.current as? Destination.Chat)?.target?.threadId == "created" }
        assertEquals(
            listOf(
                Destination.Roster,
                Destination.Threads(fixture.id),
                Destination.Chat(ChatTarget.Bot(fixture.id, "created")),
            ),
            navigator.stack,
        )
        assertEquals(1, requests.count { it.method == "POST" && it.path == "/api/bots/${fixture.id}/tasks" })
    }

    @Test
    fun `Back leaves the list for the screen below`() {
        val navigator = listNavigator()
        mount(navigator)
        compose.onNodeWithTag("thread-list").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(Destination.Roster, navigator.current)
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}

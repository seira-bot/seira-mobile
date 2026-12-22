package bot.seira.companion.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import bot.seira.companion.R
import bot.seira.companion.core.Bot
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.ui.profile.BotActionsGroup
import bot.seira.companion.waitFor
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DefaultBotSidebarActionTest {
    @get:Rule val compose = createComposeRule()

    private val roster = RosterFixture.fleet().bots
    private val builtIn = roster.first { it.id == RosterFixture.CHIEF }.copy(defaultBot = JsonObject(emptyMap()))
    private val other = roster.first { it.id == RosterFixture.PINNED }
    private val patches = ConcurrentLinkedQueue<String>()
    private val server = MockWebServer()
    private lateinit var scene: WiringScene

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "PATCH") {
                    val body = request.body.readUtf8()
                    patches.add("${request.path} $body")
                    val answer = CompanionJson.encodeToString(Bot.serializer(), builtIn.copy(sidebarHidden = "true" in body))
                    return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"bot":$answer}""")
                }
                return when (request.requestUrl?.encodedPath.orEmpty()) {
                    "/.well-known/seira/environment", "/.well-known/openmausbot/environment" -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"environmentId":"fixture","label":"Fixture"}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        scene = WiringScene(
            connection = Connection(
                id = "sidebar", name = "Fixture", host = "127.0.0.1", port = server.port,
                serverEnvironmentId = "fixture", serverScopes = listOf("client"),
            ),
            fleet = Fleet(listOf(builtIn, other), emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "sidebar:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
    }

    @After
    fun stop() {
        scene.environment.chatPreferences.setAdvancedMode(false)
        scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun theDefaultBotLeavesTheSidebarAndComesBack() {
        show(builtIn.id, advanced = true)
        val app = RuntimeEnvironment.getApplication()
        waitForRow(app.getString(R.string.bot_action_hide_from_sidebar))
        compose.onNodeWithTag(ROW).performClick()
        waitForRow(app.getString(R.string.bot_action_show_in_sidebar, builtIn.name))
        compose.onNodeWithTag(ROW).performClick()
        waitForRow(app.getString(R.string.bot_action_hide_from_sidebar))
        assertEquals(
            listOf(
                """/api/bots/${builtIn.id} {"sidebarHidden":true}""",
                """/api/bots/${builtIn.id} {"sidebarHidden":false}""",
            ),
            patches.toList(),
        )
    }

    @Test
    fun anotherBotDoesNotGetTheAction() {
        show(other.id, advanced = true)
        compose.onNodeWithTag("bot-action-PIN").assertExists()
        compose.onNodeWithTag(ROW).assertDoesNotExist()
    }

    @Test
    fun simpleModeShowsNoAction() {
        show(builtIn.id, advanced = false)
        compose.onNodeWithTag(ROW).assertDoesNotExist()
        assertTrue(patches.isEmpty())
    }

    private fun show(botId: String, advanced: Boolean) {
        scene.environment.chatPreferences.setAdvancedMode(advanced)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    scene.session.state.collectAsState().value.bot(botId)?.let { BotActionsGroup(it) }
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor {
            scene.session.status.value == Session.Status.Live && scene.session.state.value.bots.size == 2
        }
    }

    private fun waitForRow(text: String) = compose.waitFor {
        compose.onAllNodes(hasTestTag(ROW) and hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    }

    private companion object {
        const val ROW = "bot-action-SIDEBAR"
    }
}

package bot.seira.companion.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import bot.seira.companion.core.Bot
import bot.seira.companion.core.ChatTarget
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.encodeToString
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DuplicateBotTest {
    @get:Rule val compose = createComposeRule()

    private val target = RosterFixture.fleet().bots.first { it.id == RosterFixture.PINNED }
    private val copy = target.copy(id = "copy", threadId = "copy-thread", name = "Copy")
    private val answers = ConcurrentLinkedQueue<MockResponse>()
    private val bodies = ConcurrentLinkedQueue<String>()
    private val opened = ConcurrentLinkedQueue<ChatTarget>()
    private val server = MockWebServer()
    private lateinit var scene: WiringScene

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/api/bots/${target.id}/duplicate") {
                    bodies.add(request.body.readUtf8())
                    return answers.poll() ?: MockResponse().setResponseCode(500)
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
    }

    @After
    fun stop() {
        if (::scene.isInitialized) {
            scene.environment.chatPreferences.setAdvancedMode(false)
            scene.session.disconnect()
        }
        server.shutdown()
    }

    @Test
    fun hiddenWhenTheComputerDoesNotOfferIt() {
        show(botDuplicate = false)
        compose.onNodeWithTag("bot-action-PIN").assertExists()
        compose.onNodeWithTag("bot-action-DUPLICATE").assertDoesNotExist()
    }

    @Test
    fun aSecondTapAfterAFailureSendsTheSameKeyAndOpensTheCopy() {
        answers.add(MockResponse().setResponseCode(502))
        answers.add(
            MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json")
                .setBody("""{"bot":${CompanionJson.encodeToString<Bot>(copy)}}"""),
        )
        show(botDuplicate = true)
        compose.onNodeWithTag("bot-action-DUPLICATE").performClick()
        // The answer line is always there, so wait for the failure words, not for the node.
        compose.waitFor {
            compose.onAllNodes(hasTestTag("bot-action-answer") and hasText("Could not save. Try again."))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("bot-action-DUPLICATE").performClick()
        compose.waitFor { opened.isNotEmpty() }
        assertEquals(2, bodies.size)
        assertEquals(1, bodies.toSet().size)
        assertEquals(listOf<ChatTarget>(ChatTarget.Bot("copy", "copy-thread")), opened.toList())
    }

    @Test
    fun aRefusalShowsTheComputersWords() {
        val refusal = "This bot is paused. Resume it first."
        answers.add(
            MockResponse().setResponseCode(409).setHeader("Content-Type", "application/json")
                .setBody("""{"error":"$refusal"}"""),
        )
        show(botDuplicate = true)
        compose.onNodeWithTag("bot-action-DUPLICATE").performClick()
        compose.waitFor {
            compose.onAllNodes(hasTestTag("bot-action-answer") and hasText(refusal)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, opened.size)
    }

    private fun show(botDuplicate: Boolean) {
        scene = WiringScene(
            connection = Connection(
                id = "duplicate", name = "Fixture", host = "127.0.0.1", port = server.port,
                serverEnvironmentId = "fixture", serverScopes = listOf("client"),
            ),
            fleet = Fleet(listOf(target), emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "duplicate:1", resumed = false, botDuplicate = botDuplicate), seq = 1))
                    awaitCancellation()
                }
            },
        )
        scene.environment.chatPreferences.setAdvancedMode(true)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) { BotActionsGroup(target, onOpenChat = { opened.add(it) }) }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.status.value == Session.Status.Live && scene.session.state.value.bots.size == 1 }
    }
}

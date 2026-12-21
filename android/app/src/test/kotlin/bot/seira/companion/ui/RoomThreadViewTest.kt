package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Message
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.ui.chat.ROOM_THREAD_PILL_TAG
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.ThemeMode
import bot.seira.companion.waitFor
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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

/** A room thread: the reply pill under its first message, the thread view over the room, and a reply sent into it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomThreadViewTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val sends = LinkedBlockingQueue<String>()

    private val messages = listOf(
        Message("root", Message.Role.USER, Message.Kind.TEXT, 1.0, text = "Which date works for the launch?", replyCount = 2),
        Message("r1", Message.Role.USER, Message.Kind.TEXT, 2.0, parentId = "root", text = "The 5th works for me.", threadRootId = "root"),
        Message("r2", Message.Role.USER, Message.Kind.TEXT, 3.0, parentId = "r1", text = "The 6th is a holiday.", threadRootId = "root"),
        Message("plain", Message.Role.USER, Message.Kind.TEXT, 4.0, parentId = "r2", text = "Lunch at noon?"),
    )
    private val standup = room().copy(messages = messages)

    @Before
    fun start() {
        val page = buildJsonObject {
            put("messages", CompanionJson.encodeToJsonElement(ListSerializer(Message.serializer()), messages))
            put("hasMore", false)
        }.toString()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "POST" && request.path == "/api/groups/${standup.id}/messages" -> {
                    sends.add(request.body.readUtf8())
                    json("{}")
                }
                request.path == "/api/live/call" -> json("""{"call":null}""")
                request.path == "/api/instances" -> json("""{"instances":[]}""")
                request.path?.startsWith("/api/threads/${standup.threadId}/messages") == true -> json(page)
                request.path?.startsWith("/api/threads/") == true -> json("""{"messages":[],"hasMore":false}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun stop() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    private fun mount() {
        scene = WiringScene(
            connection = Connection(id = "room-thread", name = "Fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(emptyList(), listOf(standup)),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) {
                    Box(Modifier.fillMaxSize().background(Seira.colors.app)) {
                        val state by scene.session.state.collectAsState()
                        if (state.rooms.any { it.id == standup.id }) {
                            ChatScreen(
                                destination = Destination.Chat(ChatTarget.Room(standup.id, standup.threadId)),
                                onResolved = {},
                                onBack = {},
                                onOpenComputer = {},
                                onOpenOverview = {},
                            )
                        }
                    }
                }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_PILL_TAG) }
    }

    private fun ComposeTestRule.onAllNodesWithTagExists(tag: String): Boolean =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the room shows the pill and keeps thread replies out`() {
        mount()
        compose.onNodeWithText("2 replies").assertIsDisplayed()
        compose.onNodeWithText("Lunch at noon?").assertIsDisplayed()
        compose.onNodeWithText("The 5th works for me.").assertDoesNotExist()
    }

    @Test
    fun `the pill opens the thread and a reply goes to it`() {
        mount()
        compose.onNodeWithTag(ROOM_THREAD_PILL_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithText("Back to room").assertIsDisplayed()
        compose.onNodeWithText("The 5th works for me.").assertIsDisplayed()
        compose.onNodeWithText("The 6th is a holiday.").assertIsDisplayed()

        compose.onNodeWithTag(ROOM_THREAD_BOX_TAG).performTextInput("Let's take the 5th.")
        compose.onNodeWithTag(ROOM_THREAD_SEND_TAG).performClick()
        var body: String? = null
        compose.waitFor { body = sends.poll(); body != null }
        val sent = CompanionJson.parseToJsonElement(assertNotNull(body)).jsonObject
        assertEquals("Let's take the 5th.", sent["text"]?.jsonPrimitive?.content)
        assertEquals("root", sent["threadRootId"]?.jsonPrimitive?.content)
    }

    @Test
    fun `back and Back to room both return to the room`() {
        mount()
        compose.onNodeWithTag(ROOM_THREAD_PILL_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithTag(ROOM_THREAD_BACK_TAG).performClick()
        compose.waitFor { !compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }

        compose.onNodeWithTag(ROOM_THREAD_PILL_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitFor { !compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithText("Lunch at noon?").assertIsDisplayed()
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}

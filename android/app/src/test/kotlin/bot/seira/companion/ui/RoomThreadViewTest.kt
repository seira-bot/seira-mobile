package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Message
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.ui.chat.MESSAGE_ACTIONS_SHEET_TAG
import bot.seira.companion.ui.chat.MESSAGE_ACTION_REPLY_TAG
import bot.seira.companion.ui.chat.MESSAGE_ACTION_REPLY_THREAD_TAG
import bot.seira.companion.ui.chat.MESSAGE_QUOTE_TAG
import bot.seira.companion.ui.chat.MESSAGE_SHEET_REPLY_THREAD_TAG
import bot.seira.companion.ui.chat.ROOM_THREAD_COPY_TAG
import bot.seira.companion.ui.chat.ROOM_THREAD_PILL_TAG
import bot.seira.companion.ui.theme.Seira
import bot.seira.companion.ui.theme.ThemeMode
import bot.seira.companion.waitFor
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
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
import org.robolectric.annotation.GraphicsMode

/** A room thread: the reply pill under its first message, the thread view over the room, and a reply sent into it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class RoomThreadViewTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private val sends = LinkedBlockingQueue<String>()

    private var refuseSends = false
    private var messages = listOf(
        Message("root", Message.Role.USER, Message.Kind.TEXT, 1.0, text = "Which date works for the launch?", replyCount = 2),
        Message("r1", Message.Role.USER, Message.Kind.TEXT, 2.0, parentId = "root", text = "The 5th works for me.", threadRootId = "root"),
        Message("r2", Message.Role.USER, Message.Kind.TEXT, 3.0, parentId = "r1", text = "The 6th is a holiday.", threadRootId = "root"),
        Message("plain", Message.Role.USER, Message.Kind.TEXT, 4.0, parentId = "r2", text = "Lunch at noon?"),
    )
    private var standup = room().copy(messages = messages)

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "POST" && request.path == "/api/groups/${standup.id}/messages" -> {
                    sends.add(request.body.readUtf8())
                    if (refuseSends) json("""{"error":"Not now."}""").setResponseCode(500) else json("{}")
                }
                request.path == "/api/live/call" -> json("""{"call":null}""")
                request.path == "/api/instances" -> json("""{"instances":[]}""")
                request.path?.startsWith("/api/threads/${standup.threadId}/messages") == true -> json(page())
                request.path?.startsWith("/api/threads/") == true -> json("""{"messages":[],"hasMore":false}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    private fun page(): String = buildJsonObject {
        put("messages", CompanionJson.encodeToJsonElement(ListSerializer(Message.serializer()), messages))
        put("hasMore", false)
    }.toString()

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

    @Test
    fun `Reply in thread opens the thread of a message without replies and sends into it`() {
        mount()
        longPress("Lunch at noon?")
        compose.onNodeWithTag(MESSAGE_SHEET_REPLY_THREAD_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithText("0 replies").assertIsDisplayed()
        compose.waitFor {
            compose.onAllNodes(hasTestTag(ROOM_THREAD_BOX_TAG) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithTag(ROOM_THREAD_BOX_TAG).performTextInput("Noon is fine.")
        compose.onNodeWithTag(ROOM_THREAD_SEND_TAG).performClick()
        val sent = nextSend()
        assertEquals("Noon is fine.", sent.text("text"))
        assertEquals("plain", sent.text("threadRootId"))
        assertFalse("alsoInRoom" in sent)
    }

    @Test
    fun `Also send to room is off by default and turns off again after a send`() {
        mount()
        compose.onNodeWithTag(ROOM_THREAD_PILL_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithText("Also send to room").assertIsDisplayed()
        compose.onNodeWithTag(ROOM_THREAD_ALSO_ROOM_TAG).assertIsOff()
        compose.onNodeWithTag(ROOM_THREAD_BOX_TAG).performTextInput("Only here.")
        compose.onNodeWithTag(ROOM_THREAD_SEND_TAG).performClick()
        assertFalse("alsoInRoom" in nextSend())

        compose.onNodeWithTag(ROOM_THREAD_ALSO_ROOM_TAG).performClick()
        compose.onNodeWithTag(ROOM_THREAD_ALSO_ROOM_TAG).assertIsOn()
        compose.onNodeWithTag(ROOM_THREAD_BOX_TAG).performTextInput("The 5th it is.")
        assertTrue(compose.captureWindow("room-thread-also-room", ThemeMode.LIGHT).length() > 0)
        compose.onNodeWithTag(ROOM_THREAD_SEND_TAG).performClick()
        val sent = nextSend()
        assertEquals("root", sent.text("threadRootId"))
        assertEquals("true", sent.text("alsoInRoom"))
        compose.onNodeWithTag(ROOM_THREAD_ALSO_ROOM_TAG).assertIsOff()
    }

    @Test
    fun `a refused thread reply keeps its words and its choice`() {
        refuseSends = true
        mount()
        compose.onNodeWithTag(ROOM_THREAD_PILL_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithTag(ROOM_THREAD_ALSO_ROOM_TAG).performClick()
        compose.onNodeWithTag(ROOM_THREAD_BOX_TAG).performTextInput("The 5th it is.")
        compose.onNodeWithTag(ROOM_THREAD_SEND_TAG).performClick()
        nextSend()
        compose.waitFor { compose.onAllNodes(hasTestTag(ROOM_THREAD_BOX_TAG) and hasText("The 5th it is.")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(ROOM_THREAD_ALSO_ROOM_TAG).assertIsOn()
    }

    @Test
    fun `an unsent thread reply is still there after the thread closes`() {
        mount()
        openFromPill()
        compose.onNodeWithTag(ROOM_THREAD_BOX_TAG).performTextInput("Half a thought")
        compose.onNodeWithTag(ROOM_THREAD_BACK_TAG).performClick()
        compose.waitFor { !compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }

        openFromPill()
        compose.onNode(hasTestTag(ROOM_THREAD_BOX_TAG) and hasText("Half a thought")).assertExists()
    }

    @Test
    fun `a group chat message offers Reply in thread as its only reply`() {
        mount()
        longPress("Lunch at noon?")
        compose.onNodeWithTag(MESSAGE_SHEET_REPLY_THREAD_TAG).assertExists()
        compose.onNodeWithTag("message-sheet.reply").assertDoesNotExist()
    }

    @Test
    fun `the row under a bot message in a group chat replies in its thread`() {
        messages = listOf(messages.first(), Message("answer", Message.Role.BOT, Message.Kind.TEXT, 5.0, parentId = "root", text = "Noon it is."))
        standup = room().copy(messages = messages)
        mount()
        compose.onNodeWithTag(MESSAGE_ACTION_REPLY_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MESSAGE_ACTION_REPLY_THREAD_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithTag(ROOM_THREAD_BOX_TAG).performTextInput("Good.")
        compose.onNodeWithTag(ROOM_THREAD_SEND_TAG).performClick()
        assertEquals("answer", nextSend().text("threadRootId"))
    }

    @Test
    fun `an older reply keeps its quote and shows it once`() {
        messages = messages + Message(
            "quoting", Message.Role.USER, Message.Kind.TEXT, 5.0, parentId = "plain",
            text = "> Lunch at noon?\n\nYes, please.", replyToId = "plain",
        )
        standup = room().copy(messages = messages)
        mount()
        compose.onNodeWithTag(MESSAGE_QUOTE_TAG).assertExists()
        compose.onNodeWithText("Yes, please.").assertExists()
        compose.onNodeWithTag(MESSAGE_QUOTE_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ROOM_THREAD_VIEW_TAG).assertDoesNotExist()
    }

    @Test
    fun `the quote of a message that only its thread shows opens that thread`() {
        messages = messages + Message(
            "quoting", Message.Role.USER, Message.Kind.TEXT, 5.0, parentId = "plain", text = "Agreed.", replyToId = "r1",
        )
        standup = room().copy(messages = messages)
        mount()
        compose.onNodeWithTag(MESSAGE_QUOTE_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithText("The 6th is a holiday.").assertExists()
    }

    @Test
    fun `a reply that was also sent to the room links to its thread`() {
        messages = messages.map { if (it.id == "r2") it.copy(alsoInRoom = true) else it }
        standup = room().copy(messages = messages)
        mount()
        compose.onNodeWithText("The 6th is a holiday.").assertIsDisplayed()
        compose.onNodeWithText("Replied in a thread").assertIsDisplayed()
        compose.onNodeWithTag(ROOM_THREAD_COPY_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
        compose.onNodeWithText("The 5th works for me.").assertIsDisplayed()
    }

    @Test
    fun `a bot-to-bot room keeps the quoting Reply and offers no Reply in thread`() {
        standup = standup.copy(dm = true)
        mount()
        longPress("Lunch at noon?")
        compose.onNodeWithTag(MESSAGE_SHEET_REPLY_THREAD_TAG).assertDoesNotExist()
        compose.onNodeWithTag("message-sheet.reply").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Yes.")
        compose.onNodeWithTag("composer-round-send").performClick()
        val sent = nextSend()
        assertEquals("plain", sent.text("replyToId"))
        assertEquals("> Lunch at noon?\n\nYes.", sent.text("text"))
        assertFalse("threadRootId" in sent)
    }

    private fun longPress(text: String) {
        compose.onNodeWithText(text, useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitFor { compose.onAllNodesWithTagExists(MESSAGE_ACTIONS_SHEET_TAG) }
    }

    private fun openFromPill() {
        compose.onNodeWithTag(ROOM_THREAD_PILL_TAG).performClick()
        compose.waitFor { compose.onAllNodesWithTagExists(ROOM_THREAD_VIEW_TAG) }
    }

    private fun nextSend(): JsonObject {
        var body: String? = null
        compose.waitFor { body = sends.poll(); body != null }
        return CompanionJson.parseToJsonElement(assertNotNull(body)).jsonObject
    }

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}

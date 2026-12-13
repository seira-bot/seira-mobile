package bot.seira.companion.walkie

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Message
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.dictation.DictationAudioFocus
import bot.seira.companion.dictation.EngineOpener
import bot.seira.companion.dictation.RecognitionRequest
import bot.seira.companion.dictation.SpeechDictation
import bot.seira.companion.dictation.SpeechEngine
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.WiringScene
import bot.seira.companion.ui.bot
import bot.seira.companion.waitFor
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Walkie screen with the real session and a loopback server. The recognizer and the voice are fakes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class WalkieScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private val server = MockWebServer()
    private val sent = ConcurrentLinkedQueue<RecordedRequest>()
    private val stopped = ConcurrentLinkedQueue<String>()
    private val stopBodies = ConcurrentLinkedQueue<String>()
    private val frames = MutableSharedFlow<StreamFrame>(extraBufferCapacity = 16)
    private val engine = FakeEngine()
    private val voice = FakeVoice()
    private val opened = mutableListOf<Chat>()
    private lateinit var scene: WiringScene
    private var onDevice = true
    @Volatile private var sendCode = 200
    @Volatile private var sendBody = """{"ok":true,"message":{"id":"u1"}}"""

    private val scout = bot().copy(messages = listOf(Message("m1", Message.Role.BOT, Message.Kind.TEXT, 1.0, text = "Old")))
    private val nova = bot(id = "bot-2", name = "Nova", title = "", busy = true)

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/api/bots/bot-1/messages") {
                    sent += request
                    return MockResponse().setResponseCode(sendCode).setHeader("Content-Type", "application/json").setBody(sendBody)
                }
                if (request.method == "POST" && request.path.orEmpty().endsWith("/interrupt")) {
                    stopped += request.path.orEmpty()
                    stopBodies += request.body.readUtf8()
                    return MockResponse().setHeader("Content-Type", "application/json").setBody("{}")
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        scene = WiringScene(
            connection = Connection(id = "walkie", name = "Desk", host = "127.0.0.1", port = server.port),
            fleet = Fleet(listOf(scout, nova), emptyList()),
            dictation = SpeechDictation(
                engineFactory = { listOf(EngineOpener(isOnDevice = onDevice) { engine }) },
                hasRecordAudio = { true },
                requestRecordAudio = { it(true) },
                focus = object : DictationAudioFocus {
                    override fun request(onInterrupted: () -> Unit) = true
                    override fun abandon() = Unit
                },
                preferredLanguages = { listOf("en-US") },
                currentLocale = { Locale.US },
            ),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "walkie:1", resumed = false), seq = 1))
                    emitAll(frames)
                }
            },
        )
        scene.environment.chatPreferences.setWalkieVoice(true)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = true) { WalkieScreen(onBack = {}, onOpenChat = opened::add, speaker = voice) }
            }
        }
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.state.value.bot("bot-1") != null }
        compose.waitForIdle()
    }

    @After
    fun stop() {
        scene.session.disconnect()
        server.shutdown()
    }

    private fun say(words: String) {
        compose.onNodeWithTag("walkie-talk").performTouchInput { down(center) }
        compose.runOnIdle {
            engine.listener!!.onReady()
            engine.listener!!.onPartial(words)
        }
        compose.onNodeWithTag("walkie-text").assertTextEquals(words)
        compose.onNodeWithTag("walkie-talk").performTouchInput { up() }
        compose.runOnIdle { engine.listener!!.onFinal(words) }
        compose.waitForIdle()
    }

    private fun frame(frame: Frame) {
        assertTrue(frames.tryEmit(StreamFrame(frame, seq = null)))
        compose.waitForIdle()
    }

    /** The line of the person as the computer stored it, and the turn that it starts. */
    private fun accepted(id: String = "u1", queueId: String? = null) =
        frame(Frame.Message(scout.threadId, Message(id, Message.Role.USER, Message.Kind.TEXT, 2.0, text = "Mine", queueId = queueId)))

    private fun answer(id: String, text: String) =
        frame(Frame.Message(scout.threadId, Message(id, Message.Role.BOT, Message.Kind.TEXT, 3.0, text = text)))

    private fun waitForText(text: String) =
        compose.waitFor { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        val folder = System.getenv("WALKIE_SHOTS") ?: return
        compose.waitForIdle()
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    fun `hold, check, send and hear the answer`() {
        compose.onNodeWithTag("walkie-bot.bot-2").assertIsSelected()
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        shot("1-idle")

        say("check the log")
        shot("2-review")
        assertTrue(sent.isEmpty(), "nothing leaves the phone before Send")
        compose.onNodeWithTag("walkie-draft").performTextReplacement("check the logs")
        compose.onNodeWithTag("walkie-send").performClick()
        compose.waitFor { sent.isNotEmpty() }
        assertTrue("\"check the logs\"" in sent.first().body.readUtf8())
        compose.waitFor {
            compose.onAllNodes(hasText("Scout is working on it")).fetchSemanticsNodes().size == 1
        }

        frame(Frame.Bot(scout.copy(busy = true, messages = null)))
        accepted()
        answer("m2", "**Two** errors")
        assertTrue(voice.spoken.isEmpty(), "the turn still runs")
        frame(Frame.Bot(scout.copy(busy = false, messages = null)))
        compose.waitFor { compose.runOnIdle { voice.spoken.isNotEmpty() } }
        assertEquals(listOf("Two errors."), voice.spoken)
        shot("3-speaking")

        compose.runOnIdle { voice.end!!(true) }
        compose.onNodeWithTag("walkie-text").assertTextEquals("Two errors.")
        compose.onNodeWithText("Replay").performClick()
        assertEquals(2, voice.spoken.size)
        compose.onNodeWithText("Stop").performClick()
        compose.runOnIdle { assertEquals(1, voice.stops) }
        compose.onNodeWithText("Open chat").performClick()
        assertEquals("bot-1", opened.single().id)
    }

    @Test
    fun `a failed send keeps the words`() {
        sendCode = 500
        sendBody = """{"error":"The test computer could not send the message."}"""
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        say("hello")
        compose.onNodeWithTag("walkie-send").performClick()
        compose.waitFor { sent.isNotEmpty() }
        compose.waitFor { runCatching { compose.onNodeWithTag("walkie-send").assertIsEnabled() }.isSuccess }
        compose.onNodeWithTag("walkie-draft").assertIsEnabled().assertTextContains("hello")
        waitForText("The test computer could not send the message.")
        assertEquals(null, compose.runOnIdle { scene.session.actionError })
    }

    @Test
    fun `talkback starts and stops with a click, and silence sends nothing`() {
        val talk = compose.onNodeWithTag("walkie-talk")
        talk.performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { engine.listener!!.onReady() }
        compose.onNodeWithText("Go ahead…").assertExists()
        talk.performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { engine.listener!!.onFinal("") }
        compose.onNodeWithTag("walkie-text").assertTextEquals("The phone did not hear words. Hold the button while you talk.")
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `voice off shows the answer and stays quiet`() {
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        compose.onNodeWithText("Voice on").performClick()
        compose.onNodeWithText("Voice off").assertExists()
        say("hello")
        compose.onNodeWithTag("walkie-send").performClick()
        compose.waitFor { sent.isNotEmpty() }
        compose.waitFor {
            compose.onAllNodes(hasText("Scout is working on it")).fetchSemanticsNodes().size == 1
        }
        accepted()
        answer("m2", "Hi.")
        compose.waitFor { runCatching { compose.onNodeWithTag("walkie-text").assertTextEquals("Hi.") }.isSuccess }
        assertTrue(voice.spoken.isEmpty())
    }

    private fun send(words: String) {
        say(words)
        compose.onNodeWithTag("walkie-send").performClick()
        compose.waitFor { sent.isNotEmpty() }
    }

    @Test
    fun `a draft keeps its bot when that bot leaves the list`() {
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        say("hello")
        frame(Frame.BotDeleted("bot-1"))
        waitForText("Scout is not available now. Choose who gets these words.")
        compose.onNodeWithTag("walkie-send").assertIsNotEnabled()

        compose.onNodeWithTag("walkie-bot.bot-2").performClick()
        compose.onNodeWithText("Send to Nova").assertIsEnabled()
        compose.onNodeWithTag("walkie-draft").assertTextContains("hello")
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a draft keeps its conversation when the bot moves to another one`() {
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        say("hello")
        frame(Frame.Bot(scout.copy(threadId = "thread-new", messages = null)))
        waitForText("Scout is not available now. Choose who gets these words.")
        compose.onNodeWithTag("walkie-send").assertIsNotEnabled()
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        compose.onNodeWithTag("walkie-send").performClick()
        compose.waitFor { sent.isNotEmpty() }
        assertTrue("\"thread-new\"" in sent.first().body.readUtf8())
    }

    @Test
    fun `a transcript without the line of the person is not an answer`() {
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        send("hello")
        waitForText("Scout is working on it")
        answer("m2", "About something else.")
        compose.onNodeWithText("Scout is working on it").assertExists()
        assertTrue(voice.spoken.isEmpty())

        accepted()
        answer("m3", "About your message.")
        compose.waitFor { compose.runOnIdle { voice.spoken.isNotEmpty() } }
        assertEquals(listOf("About your message."), voice.spoken)
    }

    @Test
    fun `a queued message stays quiet while the turn before it ends`() {
        sendBody = """{"ok":true,"queued":true,"queueId":"q1","threadId":"${scout.threadId}"}"""
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        frame(Frame.Bot(scout.copy(busy = true, messages = null)))
        send("hello")
        waitForText("Scout is working on it")
        answer("m2", "The turn before.")
        frame(Frame.Bot(scout.copy(busy = false, messages = null)))
        assertTrue(voice.spoken.isEmpty())

        accepted(queueId = "q1")
        answer("m3", "Your turn.")
        compose.waitFor { compose.runOnIdle { voice.spoken.isNotEmpty() } }
        assertEquals(listOf("Your turn."), voice.spoken)
    }

    @Test
    fun `a computer that does not name the message gets no spoken answer`() {
        sendBody = """{"ok":true}"""
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        send("hello")
        waitForText("Scout still works on it. The answer will be in the chat.")
        accepted()
        answer("m2", "Hi.")
        assertTrue(voice.spoken.isEmpty())
    }

    @Test
    fun `a message that joins a running turn gets no spoken answer`() {
        sendBody = """{"ok":true,"steered":true,"message":{"id":"u1"}}"""
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        frame(Frame.Bot(scout.copy(busy = true, messages = null)))
        send("hello")
        waitForText("Scout still works on it. The answer will be in the chat.")
        accepted()
        answer("m2", "The end of the turn before.")
        frame(Frame.Bot(scout.copy(busy = false, messages = null)))
        assertTrue(voice.spoken.isEmpty())
        compose.onNodeWithText("The end of the turn before.").assertDoesNotExist()
    }

    @Test
    fun `a queued message that joins the running turn stops the wait`() {
        sendBody = """{"ok":true,"queued":true,"queueId":"q1","threadId":"${scout.threadId}"}"""
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        frame(Frame.Bot(scout.copy(busy = true, messages = null)))
        send("hello")
        waitForText("Scout is working on it")
        frame(
            Frame.Message(
                scout.threadId,
                Message("u1", Message.Role.USER, Message.Kind.TEXT, 2.0, text = "Mine", queueId = "q1", steered = true),
            ),
        )
        waitForText("Scout still works on it. The answer will be in the chat.")
        answer("m2", "The end of the turn before.")
        frame(Frame.Bot(scout.copy(busy = false, messages = null)))
        assertTrue(voice.spoken.isEmpty())
    }

    @Test
    fun `Stop stops the bot that has the message, not the selected one`() {
        compose.onNodeWithTag("walkie-bot.bot-1").performClick()
        send("hello")
        waitForText("Scout is working on it")
        frame(Frame.Bot(scout.copy(busy = true, messages = null)))
        compose.onNodeWithTag("walkie-bot.bot-2").performClick()
        compose.onNodeWithText("Scout is working on it").assertExists()
        compose.onNodeWithText("Stop").performClick()
        compose.waitFor { stopped.isNotEmpty() }
        assertEquals(listOf("/api/bots/bot-1/interrupt"), stopped.toList())
        assertEquals(scout.threadId, JSONObject(stopBodies.single()).getString("threadId"))
    }

    @Test
    fun `the network recognizer needs a yes`() {
        onDevice = false
        compose.onNodeWithTag("walkie-talk").performTouchInput { down(center) }
        compose.onNodeWithTag("walkie-talk").performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(null, engine.listener) }
        shot("8-network-question")
        compose.onNodeWithTag("walkie-allow-network").performClick()
        assertTrue(scene.environment.chatPreferences.networkSpeech.value)
        say("hello")
        compose.onNodeWithTag("walkie-draft").assertTextContains("hello")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w891dp-h411dp-land-xhdpi")
    fun `on its side the list and the talk button share the screen`() {
        compose.onNodeWithTag("walkie-bot.bot-1").assertIsDisplayed()
        compose.onNodeWithTag("walkie-talk").assertIsDisplayed()
        shot("4-landscape")
        say("hello")
        compose.onNodeWithTag("walkie-send").assertIsDisplayed()
    }

    @Test
    fun `an empty draft cannot be sent`() {
        say("hello")
        compose.onNodeWithTag("walkie-draft").performTextReplacement(" ")
        compose.onNodeWithText("Send to Nova").assertIsNotEnabled()
        compose.onNodeWithTag("walkie-discard").performClick()
        compose.onNodeWithTag("walkie-talk").assertExists()
    }

    private class FakeVoice : WalkieSpeaker {
        val spoken = mutableListOf<String>()
        var end: ((Boolean) -> Unit)? = null
        var stops = 0

        override fun speak(text: String, onEnd: (Boolean) -> Unit) {
            spoken += text
            end = onEnd
        }

        override fun stop() {
            if (end != null && spoken.size > 1) stops += 1
        }

        override fun release() = Unit
    }

    private class FakeEngine : SpeechEngine {
        override val isOnDevice = false
        var listener: SpeechEngine.Listener? = null

        override fun start(request: RecognitionRequest, listener: SpeechEngine.Listener) {
            this.listener = listener
        }

        override fun cancel() = Unit
        override fun destroy() = Unit
    }
}

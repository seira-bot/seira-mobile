package bot.seira.companion.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import bot.seira.companion.audio.LiveCallPhase
import bot.seira.companion.audio.LiveCallSnapshot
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
import bot.seira.companion.ui.WiringScene
import bot.seira.companion.ui.bot
import bot.seira.companion.waitFor
import bot.seira.companion.walkie.WalkieSpeaker
import bot.seira.companion.walkie.WalkieTarget
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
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
import org.robolectric.annotation.GraphicsMode

/** The assistant panel with the real session and a loopback server. The recognizer and the voice are fakes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class AssistPanelTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private val server = MockWebServer()
    private val sent = ConcurrentLinkedQueue<RecordedRequest>()
    private val frames = MutableSharedFlow<StreamFrame>(extraBufferCapacity = 16)
    private val engine = FakeEngine()
    private val voice = FakeVoice()
    private val opened = mutableListOf<Chat.BotChat>()
    private lateinit var scene: WiringScene
    private var onDevice = true
    @Volatile private var sendCode = 200
    @Volatile private var sendBody = """{"ok":true,"message":{"id":"u1"}}"""
    private val calls = MutableStateFlow(LiveCallSnapshot())
    private var shown by mutableStateOf(true)

    private val scout = bot().copy(chiefOfStaff = true, messages = listOf(Message("m1", Message.Role.BOT, Message.Kind.TEXT, 1.0, text = "Old")))
    private val nova = bot(id = "bot-2", name = "Nova", title = "", busy = true)

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/api/bots/bot-1/messages") {
                    sent += request
                    return MockResponse().setResponseCode(sendCode).setHeader("Content-Type", "application/json").setBody(sendBody)
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        scene = WiringScene(
            connection = Connection(id = "panel", name = "Desk", host = "127.0.0.1", port = server.port),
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
                    emit(StreamFrame(Frame.Hello(cursor = "panel:1", resumed = false), seq = 1))
                    emitAll(frames)
                }
            },
        )
        scene.environment.chatPreferences.setWalkieVoice(true)
        open()
    }

    private fun open() {
        compose.setContent {
            if (shown) {
                CompanionTheme(darkTheme = true) {
                    AssistPanel(
                        session = scene.session,
                        dictation = scene.environment.dictation,
                        calls = calls,
                        preferences = scene.environment.chatPreferences,
                        avatars = scene.environment.avatars,
                        saved = WalkieTarget("panel", "bot-1", scout.threadId, "Scout"),
                        onOpenChat = opened::add,
                        onClose = { shown = false },
                        speaker = voice,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun connect() {
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.state.value.bot("bot-1") != null }
        compose.waitForIdle()
    }

    @After
    fun stop() {
        scene.session.disconnect()
        server.shutdown()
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

    private fun talk() {
        compose.onNodeWithTag("assist-talk").performClick()
        compose.waitForIdle()
    }

    private fun hear(words: String) {
        compose.runOnIdle {
            engine.listener!!.onReady()
            engine.listener!!.onFinal(words)
        }
        compose.waitForIdle()
    }

    @Test
    fun `the microphone stays off until a tap on Talk`() {
        connect()
        assertNull(engine.listener)
        assertTrue(!scene.environment.dictation.locksComposer())
        compose.onNodeWithTag("walkie-text").assertTextEquals("Tap Talk. You see the words before the phone sends them.")
        shot("5-panel-open")

        talk()
        assertNotNull(engine.listener)
    }

    @Test
    fun `Talk listens, a pause shows the words, and Send brings the answer`() {
        talk()
        compose.runOnIdle {
            engine.listener!!.onReady()
            engine.listener!!.onPartial("check the")
        }
        compose.onNodeWithTag("walkie-text").assertTextEquals("check the")
        compose.onNodeWithText("Done").assertExists()
        shot("5-panel-listening")
        compose.runOnIdle { engine.listener!!.onFinal("check the logs") }
        compose.waitForIdle()

        compose.onNodeWithTag("walkie-send").assertIsNotEnabled()
        connect()
        shot("6-panel-review")
        assertTrue(sent.isEmpty(), "nothing leaves the phone before Send")
        compose.onNodeWithTag("walkie-send").performClick()
        compose.waitFor { sent.isNotEmpty() }
        assertTrue("\"check the logs\"" in sent.first().body.readUtf8())
        compose.waitFor {
            compose.onAllNodes(hasText("Scout is working on it")).fetchSemanticsNodes().size == 1
        }

        accepted()
        answer("m2", "**Two** errors")
        compose.waitFor { compose.runOnIdle { voice.spoken.isNotEmpty() } }
        assertEquals(listOf("Two errors."), voice.spoken)
        shot("7-panel-answer")
        compose.onNodeWithTag("assist-open").performClick()
        assertEquals("bot-1", opened.single().id)
    }

    @Test
    fun `a new chief of staff does not get the words without a choice`() {
        connect()
        talk()
        hear("hello")
        frame(Frame.Bot(nova.copy(chiefOfStaff = true, messages = null)))
        frame(Frame.BotDeleted("bot-1"))
        waitForText("Scout is not available now. Choose who gets these words.")
        compose.onNodeWithTag("walkie-send").assertDoesNotExist()
        shot("9-panel-new-chief")
        compose.onNodeWithText("Choose Nova").performClick()
        compose.onNodeWithText("Send to Nova").assertExists()
        compose.onNodeWithTag("walkie-draft").assertTextContains("hello")
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `the panel can be muted`() {
        connect()
        compose.onNodeWithTag("assist-voice").performClick()
        talk()
        hear("hello")
        compose.onNodeWithTag("walkie-send").performClick()
        waitForText("Scout is working on it")
        accepted()
        answer("m2", "Hi.")
        waitForText("Hi.")
        assertTrue(voice.spoken.isEmpty())
    }

    @Test
    fun `silence explains itself and Talk listens again`() {
        talk()
        compose.runOnIdle {
            engine.listener!!.onReady()
            engine.listener!!.onError(SpeechEngine.ErrorKind.SILENCE)
        }
        compose.onNodeWithTag("walkie-text").assertTextEquals("The phone did not hear words. Tap Talk to try again.")
        compose.onNodeWithTag("assist-talk").performClick()
        hear("hello")
        compose.onNodeWithTag("walkie-draft").assertTextContains("hello")
        compose.onNodeWithTag("walkie-discard").performClick()
        compose.onNodeWithText("Talk").assertExists()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a tap outside closes it and stops the microphone, a tap inside does not`() {
        talk()
        compose.runOnIdle { assertTrue(scene.environment.dictation.locksComposer()) }
        compose.onNodeWithTag("assist-panel").performTouchInput { click(topCenter) }
        compose.runOnIdle { assertTrue(shown) }
        compose.onNodeWithTag("assist-scrim").performTouchInput { click(topCenter) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(!shown)
            assertTrue(!scene.environment.dictation.locksComposer())
        }
    }

    @Test
    fun `a live call keeps the microphone`() {
        calls.value = LiveCallSnapshot(phase = LiveCallPhase.LIVE)
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(!scene.environment.dictation.locksComposer()) }
        compose.onNodeWithTag("assist-talk").assertIsNotEnabled()
        compose.onNodeWithTag("walkie-text").assertTextEquals("A Live call uses the microphone. End the call to talk here.")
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

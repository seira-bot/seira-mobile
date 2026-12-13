package bot.seira.companion.walkie

import bot.seira.companion.R
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Walkie
import bot.seira.companion.dictation.DictationAudioFocus
import bot.seira.companion.dictation.EngineOpener
import bot.seira.companion.dictation.RecognitionRequest
import bot.seira.companion.dictation.SpeechDictation
import bot.seira.companion.dictation.SpeechEngine
import bot.seira.companion.ui.WiringScene
import bot.seira.companion.ui.bot
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Two computers with the same bot and thread ids. The person confirms the first one. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WalkieDeliveryTest {
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val scout = bot()
    private var listener: SpeechEngine.Listener? = null

    @BeforeTest
    fun start() {
        listOf(first, second).forEach { server ->
            server.enqueue(MockResponse().setResponseCode(202).setBody("""{"ok":true,"message":{"id":"u1"}}"""))
            server.start()
        }
    }

    @AfterTest
    fun stop() {
        first.shutdown()
        second.shutdown()
    }

    private fun dictation() = SpeechDictation(
        engineFactory = {
            listOf(
                EngineOpener(isOnDevice = true) {
                    object : SpeechEngine {
                        override val isOnDevice = true
                        override fun start(request: RecognitionRequest, listener: SpeechEngine.Listener) {
                            this@WalkieDeliveryTest.listener = listener
                        }
                        override fun cancel() = Unit
                        override fun destroy() = Unit
                    }
                },
            )
        },
        hasRecordAudio = { true },
        requestRecordAudio = { it(true) },
        focus = object : DictationAudioFocus {
            override fun request(onInterrupted: () -> Unit) = true
            override fun abandon() = Unit
        },
        preferredLanguages = { listOf("en-US") },
        currentLocale = { Locale.US },
        postMain = { it() },
    )

    @Test
    fun `a computer switch between Send and delivery keeps the draft on the phone`() = runTest {
        val scene = WiringScene(
            connection = Connection(id = "first", name = "Desk", host = "127.0.0.1", port = first.port),
            otherComputers = listOf(Connection(id = "second", name = "Laptop", host = "127.0.0.1", port = second.port) to "other-token"),
        )
        val session = scene.session
        session.awaitRestored()
        val work = CoroutineScope(StandardTestDispatcher(testScheduler))
        val controller = WalkieController(
            scope = work,
            dictation = dictation(),
            speaker = object : WalkieSpeaker {
                override fun speak(text: String, onEnd: (Boolean) -> Unit) = Unit
                override fun stop() = Unit
                override fun release() = Unit
            },
            copy = { Walkie.Copy() },
            fleet = { CompanionState(bots = listOf(scout)) },
            runtime = session::runtimeBinding,
            deliver = session::deliver,
            interrupt = session::interrupt,
            speaks = { false },
            network = { false },
        )
        controller.listen(WalkieTarget.of(session.runtimeBinding(), scout))
        listener!!.onReady()
        listener!!.onFinal("hello")
        testScheduler.advanceUntilIdle()
        assertEquals(WalkiePhase.REVIEW, controller.state.value.phase)

        controller.send()
        assertEquals(WalkiePhase.SENDING, controller.state.value.phase)
        session.activateComputer("second")
        assertEquals("second", session.connection.value?.id)
        testScheduler.advanceUntilIdle()

        val state = controller.state.value
        assertEquals(WalkiePhase.REVIEW, state.phase)
        assertEquals("hello", state.draft)
        assertEquals(R.string.walkie_target_gone, state.note?.id)
        assertEquals(0, first.requestCount)
        assertEquals(0, second.requestCount)
        assertNull(session.actionError)

        controller.send()
        testScheduler.advanceUntilIdle()
        assertEquals(0, second.requestCount, "the same draft needs a new choice")
        work.cancel()
        session.disconnect()
    }
}

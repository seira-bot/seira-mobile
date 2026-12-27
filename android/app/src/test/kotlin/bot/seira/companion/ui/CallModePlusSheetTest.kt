package bot.seira.companion.ui

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import bot.seira.companion.core.CallModeBlock
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.LiveCallState
import bot.seira.companion.core.LiveCallStatus
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.ui.chat.composer.CallModeSheet
import bot.seira.companion.waitFor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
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
import org.robolectric.annotation.GraphicsMode

/** The Call mode row of the + sheet and the sheet behind it, in a chat against a local server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class CallModePlusSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var configured = true
    private val configReads = AtomicInteger()

    @Before
    fun start() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/.well-known/seira/environment" || request.path == "/.well-known/openmausbot/environment" ->
                    json("""{"environmentId":"environment-1","label":"Fixture"}""")
                request.path == "/api/config" -> {
                    configReads.incrementAndGet()
                    json("""{"live":{"configured":$configured,"voice":"marin"}}""")
                }
                request.path == "/api/instances" -> json("""{"instances":[]}""")
                request.path == "/api/live/call" -> json("""{"call":null}""")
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

    private fun openPlus(advanced: Boolean = true) {
        val scout = bot()
        scene = WiringScene(
            connection = Connection(
                id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port,
                serverEnvironmentId = "environment-1", serverScopes = listOf("admin", "client"),
            ),
            fleet = Fleet(listOf(scout), emptyList()),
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
                    Box(Modifier.fillMaxSize()) {
                        val state by scene.session.state.collectAsState()
                        if (state.bot(scout.id) != null) {
                            ChatScreen(
                                destination = Destination.Chat(ChatTarget.Bot(scout.id, scout.threadId)),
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
        compose.runOnIdle {
            scene.environment.chatPreferences.setAdvancedMode(advanced)
            scene.session.connect()
        }
        compose.waitFor { scene.session.state.value.bot(scout.id) != null }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("More").performClick()
        compose.waitFor { tagged("chat-sheet-tools") > 0 }
    }

    private fun openCallMode() {
        openPlus()
        compose.onNodeWithTag(ROW).assertTextContains("Call mode").assertTextContains("Live").performScrollTo().performClick()
        compose.waitFor { tagged("call-mode-live") > 0 }
    }

    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size
    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    @Test
    fun theSheetSaysThatTheComputerHasNoKeyAndOpensTheCallSettings() {
        configured = false
        openCallMode()
        compose.onNodeWithTag("call-mode-live").assertTextContains("Used on this phone.")
        compose.onNodeWithTag("call-mode-turns").assertTextContains("Take turns").assertTextContains("In Seira on the computer.")
        compose.waitFor { tagged("call-mode-reason") > 0 }
        compose.onNodeWithTag("call-mode-reason").assertTextEquals(
            "The computer has no key for Live calls.\nSet up Live calls on your computer first.",
        )
        compose.onNodeWithTag("call-mode-settings").performScrollTo().performClick()
        compose.waitFor { count(LiveCallRules.DISCLOSURE) > 0 }
        assertEquals(0, tagged("call-mode-live"))
    }

    @Test
    fun aComputerWithAKeyGivesNoReason() {
        openCallMode()
        compose.waitFor { configReads.get() > 0 }
        compose.waitForIdle()
        assertEquals(0, tagged("call-mode-reason"))
    }

    @Test
    fun aCallOnAnotherDeviceIsNamed() {
        val call = LiveCallState(
            callId = "c1", botId = "bot-2", threadId = "t2", client = "desktop", startedAt = 1.0, status = LiveCallStatus.LIVE,
        )
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                CallModeSheet(CallModeBlock.Busy(call), onSettings = {}, onDismiss = {})
            }
        }
        compose.waitFor { tagged("call-mode-reason") > 0 }
        compose.onNodeWithTag("call-mode-reason")
            .assertTextEquals("A Live call is already running from your computer. Hang up there first.")
    }

    @Test
    fun simpleModeHasNoRow() {
        openPlus(advanced = false)
        assertEquals(0, tagged(ROW))
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val ROW = "chat-action-call_mode"
    }
}

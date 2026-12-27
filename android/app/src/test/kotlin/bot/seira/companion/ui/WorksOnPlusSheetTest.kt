package bot.seira.companion.ui

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.core.WorksOnOffer
import bot.seira.companion.core.WorksOnPlace
import bot.seira.companion.core.WorksOnRefusal
import bot.seira.companion.core.WorksOnResult
import bot.seira.companion.core.WorksOnRow
import bot.seira.companion.ui.chat.composer.WorksOnSheet
import bot.seira.companion.waitFor
import java.util.concurrent.CopyOnWriteArrayList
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

/** The Works on row of the + sheet and the sheet behind it, in a chat against a local server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class WorksOnPlusSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var patchStatus = 200
    private var patchBody = BOT_OFF
    private val patches = CopyOnWriteArrayList<String>()

    @Before
    fun start() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "PATCH" && request.path == "/api/bots/bot-1" -> {
                    patches += request.body.readUtf8()
                    json(patchBody, patchStatus)
                }
                request.path == "/.well-known/seira/environment" || request.path == "/.well-known/openmausbot/environment" ->
                    json("""{"environmentId":"environment-1","label":"Fixture"}""")
                request.path == "/api/config" -> json("""{"phoneWorksOn":true,"vps":{"configured":true}}""")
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

    private fun openPlus(scopes: List<String> = listOf("admin", "client"), advanced: Boolean = true) {
        val scout = bot().copy(computer = "vm")
        scene = WiringScene(
            connection = Connection(
                id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port,
                serverEnvironmentId = "environment-1", serverScopes = scopes,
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

    /** The row turns into a button once the computer said that it takes the change. */
    private fun openWorksOn() {
        compose.waitFor { compose.onAllNodes(hasTestTag(ROW) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(ROW).assertTextContains("Private desktop").performScrollTo().performClick()
        compose.waitFor { tagged("works-on-now") > 0 }
    }

    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size
    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    @Test
    fun aChangeShowsTheNewPlaceWithoutAReload() {
        openPlus()
        openWorksOn()
        compose.onNodeWithTag("works-on-now").assertTextContains("Private desktop")
        compose.onNodeWithText("Other places are changed on the computer.").assertExists()
        compose.onNodeWithText("Work without a computer").performClick()
        compose.waitFor { compose.onAllNodes(hasTestTag("works-on-now") and hasText("Off")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("""{"computer":"off"}"""), patches.toList())
        assertEquals(0, count("Work without a computer"))
        assertEquals("off", scene.session.state.value.bot("bot-1")?.computer)
    }

    @Test
    fun aRefusalShowsTheServersSentence() {
        patchStatus = 409
        patchBody = """{"error":"Set up your own server for this bot on the computer first."}"""
        openPlus()
        openWorksOn()
        compose.onNodeWithText("Use your own server").performClick()
        compose.waitFor { count("Set up your own server for this bot on the computer first.") > 0 }
        compose.onNodeWithTag("works-on-now").assertTextContains("Private desktop")
    }

    @Test
    fun aForbiddenAnswerSaysToChangeItOnTheComputer() {
        patchStatus = 403
        patchBody = """{"error":"forbidden: a paired device may change how a bot looks"}"""
        openPlus()
        openWorksOn()
        compose.onNodeWithText("Work without a computer").performClick()
        compose.waitFor { count("Change this on the computer.") > 0 }
        assertEquals(0, count("forbidden: a paired device may change how a bot looks"))
    }

    @Test
    fun aWorkingBotTurnsTheChoicesOffAndSaysWhy() {
        val row = WorksOnRow(WorksOnPlace.AUTO, canChange = true, working = true, offer = WorksOnOffer(true, true))
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                WorksOnSheet("Scout", row, change = { WorksOnResult.Refused(WorksOnRefusal.Failed) }, onDismiss = {})
            }
        }
        compose.waitFor { tagged("works-on-now") > 0 }
        compose.onNodeWithText("Scout is working. You can change where it works when it is done.").assertExists()
        compose.onNodeWithText("Work without a computer").assertIsNotEnabled()
        compose.onNodeWithText("Use your own server").assertIsNotEnabled()
    }

    @Test
    fun aRefusalGoesAwayWhenTheBotChanges() {
        val offer = WorksOnOffer(withoutComputer = true, ownServer = true)
        var row by mutableStateOf(WorksOnRow(WorksOnPlace.AUTO, canChange = true, working = false, offer = offer))
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                WorksOnSheet("Scout", row, change = { WorksOnResult.Refused(WorksOnRefusal.Server("Not now.")) }, onDismiss = {})
            }
        }
        compose.waitFor { tagged("works-on-now") > 0 }
        compose.onNodeWithText("Work without a computer").performClick()
        compose.waitFor { count("Not now.") > 0 }
        compose.runOnIdle { row = row.copy(working = true) }
        compose.waitFor { count("Not now.") == 0 }
    }

    @Test
    fun aPhoneWithoutTheAdminScopeReadsTheValueOnly() {
        openPlus(scopes = listOf("client"))
        compose.onNodeWithTag(ROW).assertTextContains("Private desktop").assertHasNoClickAction()
        compose.onNodeWithTag("chat-action-approval").assertHasClickAction()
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
        const val ROW = "chat-action-works_on"
        const val BOT_OFF = """{"bot":{"id":"bot-1","threadId":"thread-bot-1","name":"Scout","title":"research","description":"",
            "notifications":true,"color":"green","unread":false,"createdAt":0.0,
            "modelSelection":{"instanceId":"instance-1","model":"model-1"},"computer":"off"}}"""
    }
}

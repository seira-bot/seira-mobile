package bot.seira.companion.ui

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import bot.seira.companion.R
import bot.seira.companion.core.Connection
import bot.seira.companion.core.FRAME_BATCH_WINDOW_MILLIS
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.ui.profile.BotActionsGroup
import bot.seira.companion.waitFor
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchivedBotsAccessTest {
    @get:Rule val compose = createComposeRule()

    private val bots = RosterFixture.fleet().bots.filter { it.id in setOf(RosterFixture.PINNED, RosterFixture.LONG_NAME) }
    private val target = bots.first { it.id == RosterFixture.PINNED }
    private val other = bots.first { it.id != target.id }
    private val patches = ConcurrentLinkedQueue<String>()
    private val updates = Channel<StreamFrame>(Channel.UNLIMITED)
    private val server = MockWebServer()
    private lateinit var scene: WiringScene

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "PATCH") {
                    patches.add(request.path.orEmpty())
                    return MockResponse().setResponseCode(403)
                }
                // The session checks the workspace before it opens the stream.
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
        updates.close()
        server.shutdown()
    }

    @Test
    fun restoredDestinationClosesForClientPairing() {
        pairing(admin = false, archived = true)
        val closed = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    if (!closed.value && scene.session.state.collectAsState().value.bots.isNotEmpty()) {
                        ArchivedBotsScreen(onBack = { closed.value = true })
                    }
                }
            }
        }
        connect()
        compose.waitFor { closed.value }
        compose.onNodeWithTag("archived-restore-${target.id}").assertDoesNotExist()
        assertTrue(patches.isEmpty())
    }

    @Test
    fun hostWithoutArchiveSupportHidesTheActionForAnAdmin() {
        pairing(admin = true, archived = false, botArchiveRestore = false)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) { BotActionsGroup(target) }
            }
        }
        connect()
        compose.onNodeWithTag("bot-action-ARCHIVE").assertDoesNotExist()
        assertTrue(patches.isEmpty())
    }

    @Test
    fun openDestinationClosesWhenAdvancedModeTurnsOff() {
        pairing(admin = true, archived = true)
        val closed = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    if (!closed.value && scene.session.state.collectAsState().value.bots.isNotEmpty()) {
                        ArchivedBotsScreen(onBack = { closed.value = true })
                    }
                }
            }
        }
        connect()
        compose.onNodeWithTag("archived-restore-${target.id}").assertExists()
        compose.onNodeWithTag("archived-restore-all").assertExists()
        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(false) }
        compose.waitFor { closed.value }
        compose.onNodeWithTag("archived-restore-all").assertDoesNotExist()
        assertTrue(patches.isEmpty())
    }

    @Test
    fun restoreAllStopsAtTheFirstRefusalAndShowsTheComputerFallback() {
        pairing(admin = true, archived = true)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    if (scene.session.state.collectAsState().value.bots.isNotEmpty()) {
                        ArchivedBotsScreen(onBack = {})
                    }
                }
            }
        }
        connect()
        compose.onNodeWithTag("archived-restore-all").performClick()
        val fallback = RuntimeEnvironment.getApplication().getString(R.string.chat_works_on_forbidden)
        compose.waitFor {
            compose.onAllNodes(hasTestTag("archived-failed") and hasText(fallback))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, patches.size)
        assertTrue(scene.session.state.value.bots.all { it.hidden == true })
    }

    @Test
    fun archiveConfirmationRefusesWhenTheOtherBotWasArchived() {
        pairing(admin = true, archived = false)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) { BotActionsGroup(target) }
            }
        }
        connect()
        compose.onNodeWithTag("bot-action-ARCHIVE").performClick()
        compose.onNodeWithTag("bot-action-archive-confirm").assertExists()
        assertTrue(updates.trySend(StreamFrame(Frame.Bot(other.copy(hidden = true)), seq = 2)).isSuccess)
        compose.waitFor {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FRAME_BATCH_WINDOW_MILLIS))
            scene.session.state.value.bot(other.id)?.hidden == true
        }
        compose.onNodeWithTag("bot-action-archive-confirm").performClick()
        val failed = RuntimeEnvironment.getApplication().getString(R.string.auto2_failed)
        compose.waitFor {
            compose.onAllNodes(hasTestTag("bot-action-answer") and hasText(failed))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(patches.isEmpty())
    }

    private fun pairing(admin: Boolean, archived: Boolean, botArchiveRestore: Boolean = true) {
        scene = WiringScene(
            connection = Connection(
                id = "archive", name = "Fixture", host = "127.0.0.1", port = server.port,
                serverEnvironmentId = "fixture", serverScopes = listOf(if (admin) "admin" else "client"),
            ),
            fleet = Fleet(bots.map { it.copy(hidden = archived) }, emptyList()),
            events = {
                flow {
                    emit(StreamFrame(
                        Frame.Hello(cursor = "archive:1", resumed = false, botArchiveRestore = botArchiveRestore),
                        seq = 1,
                    ))
                    emitAll(updates.receiveAsFlow())
                }
            },
        )
        scene.environment.chatPreferences.setAdvancedMode(true)
    }

    private fun connect() {
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor {
            scene.session.status.value == Session.Status.Live && scene.session.state.value.bots.size == 2
        }
    }
}

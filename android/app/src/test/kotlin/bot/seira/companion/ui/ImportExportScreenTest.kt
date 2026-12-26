package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportExportScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404)
        }
        server.start()
    }

    @After
    fun stop() {
        scene.session.disconnect()
        server.shutdown()
    }

    private fun mount(advanced: Boolean = true) {
        scene = WiringScene(
            connection = Connection(id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port),
            otherComputers = listOf(
                Connection(
                    id = "second",
                    name = "Second",
                    host = "127.0.0.1",
                    port = server.port,
                    serverEnvironmentId = "environment-2",
                    serverScopes = listOf("client"),
                ) to "second-token",
            ),
            fleet = Fleet(listOf(bot(id = "a", name = "Builder")), emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        scene.environment.chatPreferences.setAdvancedMode(advanced)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    if (showsPage) {
                        ImportExportScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenImportExport = { showsPage = true })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.status.value == Session.Status.Live }
    }

    private fun waitForText(text: String) =
        compose.waitFor { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun openPage() {
        compose.onNodeWithText("Import & export").performScrollTo().performClick()
        waitForText("Export full backup")
    }

    @Test
    fun `the page lists the imports and the export in order and none has an action`() {
        mount()
        openPage()
        val rows = listOf(
            "Move from another AI",
            "Move from Grok Bot",
            "Import backup",
            "Move in from another server",
            "Export full backup",
        )
        val inOrder = listOf(
            "To do one of these, open Settings → Import & export in Seira on the computer.",
            "Bring things in",
        ) + rows.dropLast(1) + "Take things out" + rows.last()
        val tops = inOrder.map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        for (row in rows) compose.onNodeWithText(row).assertHasNoClickAction()
    }

    @Test
    fun `simple mode has no row and closes the page`() {
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("Import & export").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("Import & export")
        openPage()
        scene.environment.chatPreferences.setAdvancedMode(false)
        waitForText("Questions and answers")
        compose.onAllNodesWithText("Import & export").assertCountEquals(0)
    }

    @Test
    fun `a switch to a pairing without the admin scope closes the page`() {
        mount()
        openPage()
        compose.runOnIdle { scene.session.switchComputer("second") }
        compose.waitFor {
            compose.onAllNodesWithText("Export full backup").fetchSemanticsNodes().isEmpty() && !showsPage
        }
    }
}

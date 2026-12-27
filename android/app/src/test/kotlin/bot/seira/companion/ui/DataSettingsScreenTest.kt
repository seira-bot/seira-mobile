package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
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
class DataSettingsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var config = MockResponse().setResponseCode(500)

    /** An older computer has no such route. */
    @Volatile
    private var storage = MockResponse().setResponseCode(404)

    /** An older computer has no such route. */
    @Volatile
    private var trash = MockResponse().setResponseCode(404)

    /** The answer of each restore. It can also change what the Trash holds, as on a real computer. */
    @Volatile
    private var restore: () -> MockResponse = { MockResponse().setResponseCode(404) }

    /** The connection of the first stream drops when this completes; the app then connects again. */
    private val firstStreamEnds = CompletableDeferred<Unit>()

    private val restored = CopyOnWriteArrayList<String>()

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/config" -> config
                "/api/storage" -> storage
                "/api/trash" -> trash
                else -> if (request.path.orEmpty().endsWith("/restore")) {
                    restored += "${request.method} ${request.path}"
                    restore()
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun stop() {
        scene.session.disconnect()
        server.shutdown()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun mount(advanced: Boolean = true, other: MockWebServer? = null, otherScopes: List<String>? = null) {
        scene = WiringScene(
            connection = Connection(id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port),
            otherComputers = listOfNotNull(other).map {
                Connection(
                    id = "second",
                    name = "Second",
                    host = "127.0.0.1",
                    port = it.port,
                    serverEnvironmentId = otherScopes?.let { "environment-2" },
                    serverScopes = otherScopes,
                ) to "second-token"
            },
            events = { stream ->
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    if (stream == 1) firstStreamEnds.await() else awaitCancellation()
                }
            },
        )
        scene.environment.chatPreferences.setAdvancedMode(advanced)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    if (showsPage) {
                        DataSettingsScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenDataSettings = { showsPage = true })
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

    /** One merged row holds both the name and the value of a setting. */
    private fun row(title: String, value: String) = compose.onNode(hasText(title) and hasText(value))

    private fun waitForRow(title: String, value: String) = compose.waitFor {
        compose.onAllNodes(hasText(title) and hasText(value)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openPage() {
        compose.onNodeWithText("Data").performScrollTo().performClick()
    }

    @Test
    fun `the page shows each value in the order of the desktop and no control`() {
        config = json(
            """{"profile":{"name":"Ada","email":"ada@example.com"},
                "threads":{"maxConcurrentPerBot":3,"cleanupDays":90,"eventLogRetentionDays":30,"eventLogMaxBytes":1572864},
                "decisions":{"retentionDays":180,"fixed":true}}""",
        )
        mount()
        openPage()
        waitForRow("Days to keep", "180")
        val inOrder = listOf(
            compose.onNodeWithText("These are changed on the computer."),
            row("Clear old conversations automatically", "After 90 days"),
            compose.onNodeWithText("Event log cleanup"),
            row("Delete old event logs", "After 30 days"),
            row("Limit each event log", "1.5 MiB"),
            compose.onNodeWithText("Approval history"),
            row("Days to keep", "180"),
            compose.onNodeWithText("This is set outside the app, so Seira can't change it."),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNode(hasClickAction()).assertContentDescriptionEquals("Back")
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test
    fun `limits that are off say so`() {
        config = json("""{"threads":{},"decisions":{"retentionDays":45,"fixed":false}}""")
        mount()
        openPage()
        waitForRow("Clear old conversations automatically", "Turned off")
        row("Delete old event logs", "Turned off").assertExists()
        row("Limit each event log", "Turned off").assertExists()
        row("Days to keep", "45").assertExists()
        compose.onAllNodesWithText("This is set outside", substring = true).assertCountEquals(0)
    }

    @Test
    fun `an older computer that sends no limits never reads as off`() {
        config = json("""{"profile":{"name":"Ada","email":""}}""")
        mount()
        openPage()
        waitForText("This computer does not send these settings. Update Seira on the computer to see them.")
        compose.onAllNodesWithText("Turned off").assertCountEquals(0)
    }

    @Test
    fun `a failed load says so and can be tried again`() {
        mount()
        openPage()
        waitForText("These settings could not be loaded.")
        config = json("""{"threads":{"cleanupDays":30}}""")
        compose.onNodeWithText("Try again").performClick()
        waitForRow("Clear old conversations automatically", "After 30 days")
        compose.onAllNodesWithText("These settings could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `the space of each bot comes last, biggest first, with no control`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        storage = json(
            """{"bots":[{"botId":"a","name":"Builder","totalBytes":3327341363},{"botId":"b","name":"Scout","totalBytes":0}],
                "updaterBytes":241172480,"tmpBytes":1536,"measuredAt":1}""",
        )
        mount()
        openPage()
        waitForRow("Builder", "3.1 GB")
        val inOrder = listOf(
            row("Clear old conversations automatically", "After 30 days"),
            compose.onNodeWithText("Space used by bots"),
            row("Builder", "3.1 GB"),
            row("Scout", "0 B"),
            row("Old update downloads", "230 MB"),
            row("Temporary files", "1.5 KB"),
            compose.onNodeWithText("Clear history and free up space on the computer."),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    @Test
    fun `the settings show while the computer still measures`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        storage = json("""{"bots":[],"updaterBytes":0,"tmpBytes":0}""").setHeadersDelay(2, TimeUnit.SECONDS)
        mount()
        openPage()
        waitForText("Measuring…")
        row("Clear old conversations automatically", "After 30 days").assertExists()
        waitForRow("Temporary files", "0 B")
        compose.onAllNodesWithText("Measuring…").assertCountEquals(0)
    }

    @Test
    fun `a failed measurement keeps the settings and can be tried again`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        storage = MockResponse().setResponseCode(504)
        mount()
        openPage()
        waitForText("The space could not be measured.")
        row("Clear old conversations automatically", "After 30 days").assertExists()
        storage = json("""{"bots":[],"updaterBytes":0,"tmpBytes":0}""")
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        waitForRow("Old update downloads", "0 B")
        compose.onAllNodesWithText("The space could not be measured.").assertCountEquals(0)
    }

    @Test
    fun `an older computer has no part for the space`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        mount()
        openPage()
        waitForRow("Clear old conversations automatically", "After 30 days")
        compose.waitFor { compose.onAllNodesWithText("Measuring…").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("Space used by bots").assertCountEquals(0)
        compose.onAllNodesWithText("The space could not be measured.").assertCountEquals(0)
    }

    @Test
    fun `a switch never shows the space of the old computer`() {
        storage = json("""{"bots":[{"name":"Builder","totalBytes":1024}],"updaterBytes":0,"tmpBytes":0}""")
        withSecondComputer(json("""{"decisions":{"retentionDays":45}}"""), before = { waitForRow("Builder", "1 KB") }) {
            waitForRow("Days to keep", "45")
            compose.onAllNodesWithText("Builder").assertCountEquals(0)
        }
    }

    private fun trashOf(vararg rows: String) = json("""{"threads":[${rows.joinToString(",")}]}""")

    private fun trashed(thread: String, title: String, kind: String = "bot", owner: String = "bot-1", name: String = "Scout"): String {
        val purgeAt = 12 * 86_400_000L - 60_000 + System.currentTimeMillis()
        return """{"kind":"$kind","ownerId":"$owner","ownerName":"$name","task":{"threadId":"$thread","title":"$title"},"purgeAt":$purgeAt}"""
    }

    private fun openTrash(vararg rows: String) {
        config = json("""{"threads":{"cleanupDays":30}}""")
        trash = trashOf(*rows)
        mount()
        openPage()
        waitForText("Trash")
    }

    private fun tapRestore(name: String) =
        compose.onNodeWithContentDescription("Restore, $name").performScrollTo().performClick()

    @Test
    fun `the trash shows each conversation above the space of the bots`() {
        storage = json("""{"bots":[],"updaterBytes":0,"tmpBytes":0}""")
        openTrash(trashed("t1", "Trip"), trashed("t2", "", kind = "room", owner = "group-1", name = "Launch"))
        waitForRow("Trip", "Scout · Deleted for good in 12 days")
        waitForRow("Temporary files", "0 B")
        val inOrder = listOf(
            row("Clear old conversations automatically", "After 30 days"),
            compose.onNodeWithText("Trash"),
            row("Trip", "Scout · Deleted for good in 12 days"),
            row("Untitled conversation", "Launch · Deleted for good in 12 days"),
            compose.onNodeWithText("Deleted conversations stay here for 30 days", substring = true),
            compose.onNodeWithText("Space used by bots"),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onAllNodes(hasClickAction()).assertCountEquals(3)
    }

    @Test
    fun `a restore takes the row away and brings the conversation back to its bot`() {
        openTrash(trashed("t1", "Trip"), trashed("t2", "Notes"))
        waitForText("Trip")
        restore = { json(BOT) }
        tapRestore("Trip")
        compose.waitFor { compose.onAllNodesWithText("Trip").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Notes").assertExists()
        assertEquals(listOf("POST /api/bots/bot-1/tasks/t1/restore"), restored.toList())
        assertEquals(listOf("t0", "t1"), scene.session.state.value.bots.single().tasks?.map { it.threadId })
        compose.onAllNodesWithText("That didn't work. Try again.").assertCountEquals(0)
    }

    @Test
    fun `the last restore leaves an empty trash`() {
        openTrash(trashed("t1", "Trip"))
        waitForText("Trip")
        restore = { json(BOT) }
        tapRestore("Trip")
        waitForText("Nothing in the Trash.")
    }

    @Test
    fun `a refused restore says so and shows the trash of now`() {
        openTrash(trashed("t1", "Trip"), trashed("t2", "Notes"))
        waitForText("Trip")
        restore = {
            trash = trashOf(trashed("t2", "Notes"))
            json("""{"error":"no such thread in the Trash"}""").setResponseCode(404)
        }
        tapRestore("Trip")
        waitForText("That didn't work. Try again.")
        compose.onAllNodesWithText("Trip").assertCountEquals(0)
        compose.onNodeWithText("Notes").assertExists()
    }

    @Test
    fun `a restore whose answer is lost counts when the conversation left the trash`() {
        openTrash(trashed("t1", "Trip"), trashed("t2", "Notes"))
        waitForText("Trip")
        restore = {
            trash = trashOf(trashed("t2", "Notes"))
            MockResponse().setResponseCode(502)
        }
        tapRestore("Trip")
        compose.waitFor { compose.onAllNodesWithText("Trip").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("That didn't work. Try again.").assertCountEquals(0)
    }

    @Test
    fun `a failed restore keeps the row when the trash can not be read again`() {
        openTrash(trashed("t1", "Trip"))
        waitForText("Trip")
        restore = {
            trash = MockResponse().setResponseCode(502)
            MockResponse().setResponseCode(502)
        }
        tapRestore("Trip")
        waitForText("That didn't work. Try again.")
        compose.onNodeWithText("Trip").assertExists()
    }

    /** The computer restores the conversation, but neither its answer nor the next Trash reaches the phone. */
    private fun loseTheRestoreOfTrip() {
        openTrash(trashed("t1", "Trip"), trashed("t2", "Notes"))
        waitForText("Trip")
        restore = {
            trash = MockResponse().setResponseCode(502)
            MockResponse().setResponseCode(502)
        }
        tapRestore("Trip")
        waitForText("That didn't work. Try again.")
        trash = trashOf(trashed("t2", "Notes"))
    }

    @Test
    fun `a restore that a lost connection hid shows after the next connection`() {
        loseTheRestoreOfTrip()
        firstStreamEnds.complete(Unit)
        compose.waitFor { compose.onAllNodesWithText("Trip").fetchSemanticsNodes().isEmpty() }
        waitForText("Notes")
        compose.onAllNodesWithText("That didn't work. Try again.").assertCountEquals(0)
    }

    @Test
    fun `a second tap on a restore that the computer already did counts as done`() {
        loseTheRestoreOfTrip()
        restore = { json("""{"error":"no such thread in the Trash"}""").setResponseCode(404) }
        tapRestore("Trip")
        compose.waitFor { compose.onAllNodesWithText("Trip").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("That didn't work. Try again.").assertCountEquals(0)
    }

    @Test
    fun `one restore at a time`() {
        openTrash(trashed("t1", "Trip"), trashed("t2", "Notes"))
        waitForText("Trip")
        restore = { json(BOT).setHeadersDelay(2, TimeUnit.SECONDS) }
        tapRestore("Trip")
        compose.waitFor { restored.isNotEmpty() }
        compose.onNodeWithContentDescription("Restore, Notes").assertIsNotEnabled()
        compose.waitFor { compose.onAllNodesWithText("Trip").fetchSemanticsNodes().isEmpty() }
        assertEquals(1, restored.size)
    }

    @Test
    fun `a trash that does not load can be tried again`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        trash = MockResponse().setResponseCode(502)
        mount()
        openPage()
        waitForText("Couldn't load the Trash.")
        row("Clear old conversations automatically", "After 30 days").assertExists()
        trash = trashOf()
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        waitForText("Nothing in the Trash.")
        compose.onAllNodesWithText("Couldn't load the Trash.").assertCountEquals(0)
    }

    @Test
    fun `an older computer has no trash`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        mount()
        openPage()
        waitForRow("Clear old conversations automatically", "After 30 days")
        compose.waitFor { compose.onAllNodesWithText("Trash").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("Couldn't load the Trash.").assertCountEquals(0)
    }

    @Test
    fun `a switch never shows the trash of the old computer`() {
        trash = trashOf(trashed("t1", "Trip"))
        withSecondComputer(json("""{"decisions":{"retentionDays":45}}"""), before = { waitForText("Trip") }) {
            waitForRow("Days to keep", "45")
            compose.onAllNodesWithText("Trip").assertCountEquals(0)
        }
    }

    @Test
    fun `simple mode has no row and closes the page`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("Data").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("Data")
        openPage()
        waitForRow("Clear old conversations automatically", "After 30 days")
        scene.environment.chatPreferences.setAdvancedMode(false)
        waitForText("Questions and answers")
        compose.onAllNodesWithText("Data").assertCountEquals(0)
    }

    @Test
    fun `a switch shows the values of the new computer`() {
        withSecondComputer(json("""{"decisions":{"retentionDays":45}}""")) {
            waitForRow("Days to keep", "45")
            compose.onAllNodesWithText("Clear old conversations automatically").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a computer that does not answer keeps no old value`() {
        withSecondComputer(MockResponse().setResponseCode(500)) {
            waitForText("These settings could not be loaded.")
            compose.onAllNodesWithText("Clear old conversations automatically").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a pairing without the admin scope closes the page`() {
        config = json("""{"threads":{"cleanupDays":30}}""")
        mount(other = server, otherScopes = listOf("client"))
        openPage()
        waitForRow("Clear old conversations automatically", "After 30 days")
        compose.runOnIdle { scene.session.switchComputer("second") }
        compose.waitFor { !showsPage }
        compose.onAllNodesWithText("Clear old conversations automatically").assertCountEquals(0)
    }

    /** Opens the page of the first computer, changes to a second one with its own answer, then runs [check]. */
    private fun withSecondComputer(secondConfig: MockResponse, before: () -> Unit = {}, check: () -> Unit) {
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/config") secondConfig else MockResponse().setResponseCode(404)
        }
        second.start()
        try {
            config = json("""{"threads":{"cleanupDays":30}}""")
            mount(other = second)
            openPage()
            waitForRow("Clear old conversations automatically", "After 30 days")
            before()
            compose.runOnIdle { scene.session.switchComputer("second") }
            compose.waitFor { scene.session.connection.value?.id == "second" }
            check()
        } finally {
            second.shutdown()
        }
    }

    private companion object {
        const val BOT = """{"bot":{"id":"bot-1","threadId":"t0","name":"Scout","title":"","description":"",
            "notifications":true,"color":"#3366ff","unread":false,"createdAt":1.0,
            "modelSelection":{"instanceId":"codex","model":"gpt-5"},
            "tasks":[{"threadId":"t0","title":"Now","createdAt":1},{"threadId":"t1","title":"Trip","createdAt":2}]}}"""
    }
}

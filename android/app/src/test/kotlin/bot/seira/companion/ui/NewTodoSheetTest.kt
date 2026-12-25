package bot.seira.companion.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import bot.seira.companion.TestWaits
import bot.seira.companion.core.Bot
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.core.TodoAdd
import bot.seira.companion.storage.ChatPreferences
import bot.seira.companion.ui.home.HomeShell
import bot.seira.companion.ui.home.inbox.NewTodoForm
import bot.seira.companion.ui.theme.ThemeMode
import bot.seira.companion.waitFor
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A new todo from the Board, against a loopback computer. Also writes the form to `build/design-screens`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class NewTodoSheetTest {
    @get:Rule val compose = createComposeRule(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    @Volatile private var board: MockResponse = fixture("board-empty")
    /** Answers the question whether the computer has the route. */
    @Volatile private var route: MockResponse = fixture("todo-empty-body", code = 400)
    @Volatile private var add: MockResponse = fixture("todo-added")
    /** Holds the answer to a new todo until it opens. */
    @Volatile private var gate = CountDownLatch(0)
    private val asked = AtomicInteger()
    private val sent = CopyOnWriteArrayList<String>()
    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private lateinit var navigator: CompanionNavigator

    @Before
    fun startServer() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/board?goals=1" -> board
                "/api/todos" -> {
                    val body = request.body.readUtf8()
                    if (body == "{}") {
                        asked.incrementAndGet()
                        route
                    } else {
                        sent += body
                        gate.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS)
                        add
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun stopServer() {
        gate.countDown()
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun aComputerWithoutTheRouteHasNoAddButton() {
        route = fixture("todo-no-route", code = 404)
        show(bots())
        compose.waitFor { asked.get() > 0 }
        compose.waitForIdle()
        compose.onNodeWithTag("board-empty").assertIsDisplayed()
        compose.onNodeWithTag("board-todo-add").assertDoesNotExist()
    }

    @Test
    fun theAddButtonIsOnlyOnTheBoard() {
        show(bots())
        waitForTag("board-todo-add")
        compose.onNodeWithContentDescription("Add a todo").assertExists()
        compose.onNodeWithTag("inbox-title").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("board-todo-add").assertDoesNotExist()
    }

    @Test
    fun aPersonWhoMayChatWithNoBotHasNoAddButton() {
        show(bots().map { it.copy(yourAccess = "view") })
        compose.waitFor { scene.session.todosOffered.value }
        compose.waitForIdle()
        compose.onNodeWithTag("board-todo-add").assertDoesNotExist()
    }

    @Test
    fun aTodoGoesToTheChiefOnceAndShowsOnTheBoard() {
        show(bots(chief = "bot-scout"))
        openSheet()
        chosenIs("Scout")
        compose.onNodeWithTag("new-todo-add").assertIsNotEnabled()

        type("new-todo-title", "Buy **stamps**")
        type("new-todo-note", "Ten of them")
        gate = CountDownLatch(1)
        compose.onNodeWithTag("new-todo-add").assertIsEnabled().performClick()
        compose.onNodeWithTag("new-todo-add").performClick()
        compose.waitFor { sent.isNotEmpty() }
        compose.onNodeWithTag("new-todo-title").assertIsNotEnabled()
        board = fixture("board-todo-added")
        gate.countDown()

        waitForTag("board-card-todo:td5")
        waitForNoTag("new-todo")
        assertEquals(
            listOf("""{"todos":[{"title":"Buy **stamps**","note":"Ten of them","botId":"bot-scout"}]}"""),
            sent.toList(),
        )
        assertEquals("bot-scout", scene.environment.chatPreferences.lastTodoBot(COMPUTER))

        openSheet()
        compose.onNodeWithTag("new-todo-problem").assertDoesNotExist()
        compose.onNodeWithTag("new-todo-add").assertIsNotEnabled()
    }

    @Test
    fun withoutAChiefTheBotUsedLastIsFirstAndAnotherCanBeChosen() {
        show(bots() + bot("bot-view", "Viewer").copy(yourAccess = "view"), lastUsed = "bot-scout")
        openSheet()
        chosenIs("Scout")
        type("new-todo-title", "Buy stamps")

        compose.onNodeWithTag("new-todo-bot").performClick()
        waitForTag("who-does-it")
        compose.onNodeWithContentDescription("Scout, selected").assertExists()
        compose.onNodeWithContentDescription("Viewer").assertDoesNotExist()
        compose.onNode(hasContentDescription("Atlas") and hasAnyAncestor(hasTestTag("who-does-it"))).performClick()
        waitForTag("new-todo")
        chosenIs("Atlas")
        compose.onNodeWithTag("new-todo-title").assertTextContains("Buy stamps")
    }

    @Test
    fun aRefusedTodoKeepsItsTextAndSaysWhy() {
        add = fixture("todo-refused", code = 403)
        show(bots())
        openSheet()
        chosenIs("Atlas")
        type("new-todo-title", "Buy stamps")
        type("new-todo-note", "Ten of them")
        compose.onNodeWithTag("new-todo-add").performClick()

        waitForTag("new-todo-problem")
        compose.onNodeWithTag("new-todo-problem")
            .assertTextContains("Couldn't add this todo: You cannot give work to this bot.")
        compose.onNodeWithTag("new-todo-title").assertTextContains("Buy stamps")
        compose.onNodeWithTag("new-todo-note").assertTextContains("Ten of them")

        add = fixture("todo-added")
        compose.onNodeWithTag("new-todo-add").assertIsEnabled().performClick()
        waitForNoTag("new-todo")
        assertEquals(2, sent.size)
    }

    @Test
    fun aLostAnswerAsksForTheBoardAndDoesNotSendTheTodoAgain() {
        add = MockResponse().setResponseCode(504)
        show(bots(chief = "bot-scout"))
        openSheet()
        type("new-todo-title", "Buy stamps")
        board = MockResponse().setResponseCode(504)
        compose.onNodeWithTag("new-todo-add").performClick()

        waitForTag("new-todo-check")
        compose.onNodeWithTag("new-todo-add").assertDoesNotExist()
        compose.onNodeWithTag("new-todo-title").assertIsNotEnabled().assertTextContains("Buy stamps")

        board = fixture("board-todo-added")
        compose.onNodeWithTag("new-todo-check").performClick()
        waitForNoTag("new-todo")
        waitForTag("board-card-todo:td5")
        assertEquals(1, sent.size)
    }

    @Test
    fun aTitleOverTheLimitOfTheComputerIsNotSent() {
        show(bots())
        openSheet()
        type("new-todo-title", "x".repeat(121))
        compose.onNodeWithTag("new-todo-add").assertIsNotEnabled()
        compose.onNodeWithText("121/120", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("new-todo-title").performTextReplacement("x".repeat(120))
        compose.onNodeWithTag("new-todo-add").assertIsEnabled()
    }

    @Test
    fun aScreenThatIsDrawnAgainKeepsTheTextAndSendsTheTodoOnce() {
        start(bots())
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) { Home() } }
        openSheet()
        type("new-todo-title", "Buy stamps")
        restoration.emulateSavedInstanceStateRestore()
        waitForTag("new-todo")
        compose.onNodeWithTag("new-todo-title").assertTextContains("Buy stamps")

        gate = CountDownLatch(1)
        compose.onNodeWithTag("new-todo-add").performClick()
        compose.waitFor { sent.isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        waitForTag("new-todo")
        compose.onNodeWithTag("new-todo-add").assertIsNotEnabled()
        gate.countDown()
        waitForNoTag("new-todo")
        assertEquals(1, sent.size)
    }

    @Test
    fun lightFormIsWritten() = captureForm(ThemeMode.LIGHT)

    @Test
    fun darkFormIsWritten() = captureForm(ThemeMode.DARK)

    private fun captureForm(mode: ThemeMode) {
        val bots = bots(chief = "bot-scout")
        start(bots)
        val written = compose.captureDesign("board-new-todo", mode) {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                NewTodoForm(
                    bot = bots.last(),
                    title = "Buy stamps",
                    note = "Ten of them",
                    add = TodoAdd.Refused("You cannot give work to this bot."),
                    onTitle = {},
                    onNote = {},
                    onPickBot = {},
                    onAdd = {},
                    onCheck = {},
                )
            }
        }
        assertTrue(written.length() > 0)
    }

    private fun openSheet() {
        waitForTag("board-todo-add")
        compose.onNodeWithTag("board-todo-add").performClick()
        waitForTag("new-todo")
        compose.waitForIdle()
    }

    private fun type(tag: String, text: String) = compose.onNodeWithTag(tag).performTextInput(text)

    private fun chosenIs(name: String) =
        compose.onNodeWithContentDescription("$name, who should do it? Tap to change.").assertIsDisplayed()

    private fun waitForTag(tag: String) = compose.waitFor {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForNoTag(tag: String) = compose.waitFor {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
    }

    private fun show(bots: List<Bot>, lastUsed: String? = null) {
        start(bots, lastUsed)
        compose.setContent { CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) { Home() } }
        waitForTag("board-empty")
    }

    private fun start(bots: List<Bot>, lastUsed: String? = null) {
        val context: Context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(ChatPreferences.NAME, Context.MODE_PRIVATE).edit().clear().commit()
        navigator = CompanionNavigator(homeTab = HomeTab.Inbox, boardOpen = true)
        scene = WiringScene(
            connection = Connection(id = COMPUTER, name = "Fixture", host = "127.0.0.1", port = server.port),
            fleet = Fleet(bots, emptyList()),
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        lastUsed?.let { scene.environment.chatPreferences.setLastTodoBot(COMPUTER, it) }
        scene.session.connect()
    }

    @Composable
    private fun Home() {
        val state by scene.session.state.collectAsState()
        CompositionLocalProvider(
            LocalCompanion provides scene.environment,
            LocalHomeHour provides { 9 },
        ) {
            if (state.bots.isNotEmpty()) HomeShell(navigator)
        }
    }

    private fun bots(chief: String? = null): List<Bot> =
        listOf(bot("bot-atlas", "Atlas"), bot("bot-scout", "Scout")).map { if (it.id == chief) it.copy(chiefOfStaff = true) else it }

    private fun bot(id: String, name: String): Bot = CompanionJson.decodeFromString(
        Bot.serializer(),
        """{"id":"$id","threadId":"thread-$id","name":"$name","title":"","description":"","notifications":true,
            "color":"teal","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"fixture","model":"fixture"}}""",
    )

    private fun fixture(name: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(File("../../ios/Tests/CompanionCoreTests/Fixtures/$name.json").readText())

    private companion object {
        const val COMPUTER = "board-shot"
    }
}

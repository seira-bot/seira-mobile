package bot.seira.companion.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import bot.seira.companion.TestWaits
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.storage.ChatPreferences
import bot.seira.companion.ui.home.HomeShell
import bot.seira.companion.ui.home.inbox.BoardGoalScreen
import bot.seira.companion.ui.theme.ThemeMode
import bot.seira.companion.waitFor
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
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

/** The Board in the Inbox tab, against a loopback computer. Also writes the full and the empty Board to `build/design-screens`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h2600dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class InboxBoardTest {
    @get:Rule val compose = createComposeRule(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    @Volatile private var board: MockResponse = MockResponse().setResponseCode(404)
    /** Answers a move of a card; the question whether the computer has the route is answered by [moveRoute]. */
    @Volatile private var move: MockResponse = MockResponse().setResponseCode(500)
    @Volatile private var moveRoute: MockResponse = MockResponse().setResponseCode(404)
    @Volatile private var todoRoute: MockResponse = MockResponse().setResponseCode(404)
    private val moved = CopyOnWriteArrayList<String>()
    private val asked = AtomicInteger()
    private val boardReads = AtomicInteger()
    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private lateinit var navigator: CompanionNavigator

    @Before
    fun startServer() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/board?goals=1") {
                    boardReads.incrementAndGet()
                    board
                } else if (request.path == "/api/board/move") {
                    val body = request.body.readUtf8()
                    if (body == "{}") {
                        asked.incrementAndGet()
                        moveRoute
                    } else {
                        moved += body
                        move
                    }
                } else if (request.path == "/api/todos") {
                    todoRoute
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
    }

    @After
    fun stopServer() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun aComputerWithoutTheBoardShowsNoSegment() {
        board = fixture("board-no-route", code = 404)
        show()
        compose.waitFor { boardReads.get() > 0 }
        compose.waitForIdle()

        compose.onNodeWithTag("inbox-title").assertIsDisplayed()
        compose.onNodeWithTag("inbox-segment-board").assertDoesNotExist()
        compose.onNodeWithText("Needs your decision").assertIsDisplayed()
    }

    @Test
    fun aCardOpensItsChatOnlyWhenThePhoneKnowsIt() {
        board = fixture("board")
        show()
        openBoard()
        waitForTag("board-card-handoff:h1")

        compose.onNodeWithTag("board-card-handoff:h6").assertHasClickAction()
        compose.onNodeWithTag("board-card-todo:td1").assertHasNoClickAction()
        compose.onNodeWithTag("board-card-thread:thread-t3").assertHasNoClickAction()
        compose.onNodeWithText("Morning or afternoon?").assertIsDisplayed()
        compose.onNodeWithText("Closed by Ada").assertIsDisplayed()

        compose.onNodeWithTag("board-card-handoff:h1").performClick()
        compose.waitForIdle()
        assertEquals<Destination>(Destination.Chat(ChatTarget.Bot("bot-scout", "thread-h1")), navigator.current)
        assertTrue(navigator.boardOpen)
    }

    @Test
    fun aGoalIsOneCardThatOpensItsParts() {
        showMovable("board-goals")
        waitForTag("board-card-goal:t1")
        compose.onNodeWithText("1 of 4 done · 2 need you").assertIsDisplayed()
        compose.onNodeWithText("1 of 1 done · 1 needs you").assertIsDisplayed()
        compose.onNodeWithTag("board-card-handoff:h2").assertDoesNotExist()
        compose.onNodeWithTag("board-move-goal:t1").assertDoesNotExist()

        compose.onNodeWithTag("board-card-goal:t1").performClick()
        waitForTag("board-goal-screen")
        assertEquals<Destination>(Destination.BoardGoal("goal:t1"), navigator.current)
        waitForTag("board-card-handoff:h4")
        compose.onNodeWithText("Plan the summer trip").assertIsDisplayed()
        compose.onNodeWithText("Which week?").assertIsDisplayed()
        waitForTag("board-move-handoff:h2")
        val rows = listOf("h4", "h2", "h3", "h1").map {
            compose.onNodeWithTag("board-card-handoff:$it").fetchSemanticsNode().positionInRoot.y
        }
        assertEquals(rows.sorted(), rows)

        compose.onNodeWithTag("board-card-handoff:h2").performClick()
        compose.waitForIdle()
        assertEquals<Destination>(Destination.Chat(ChatTarget.Bot("bot-scout", "thread-h2")), navigator.current)
        compose.runOnIdle { navigator.pop() }
        waitForTag("board-goal-screen")
        compose.onNodeWithTag("page-back").performClick()
        waitForTag("board-card-goal:t1")
        assertTrue(navigator.boardOpen)
    }

    @Test
    fun aPartMovesFromTheScreenOfItsGoal() {
        showMovable("board-goals")
        waitForTag("board-card-goal:t1")
        compose.onNodeWithTag("board-card-goal:t1").performClick()
        move = ok()
        choose("handoff:h2", "Move to Done")
        compose.waitFor { moved.isNotEmpty() }
        assertEquals(listOf("""{"cardId":"handoff:h2","column":"done"}"""), moved.toList())
    }

    @Test
    fun aStuckConversationSaysSo() {
        showMovable("board-goals")
        waitForTag("board-card-goal:t2")
        compose.onNodeWithTag("board-card-goal:t2").performClick()
        waitForTag("board-card-thread:thread-t2")
        compose.onNodeWithText("No progress for a while").assertIsDisplayed()
        compose.onNodeWithText("I will look at the albums next.").assertIsDisplayed()
    }

    @Test
    fun aGoalThatLeftTheBoardSaysSo() {
        board = fixture("board-empty")
        start(CompanionNavigator(listOf(Destination.Roster, Destination.BoardGoal("goal:t3")), homeTab = HomeTab.Inbox, boardOpen = true))
        compose.setContent { CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) { Home() } }
        waitForTag("board-goal-gone")
    }

    @Test
    fun whatNeedsYouHasOneNumberAndNoSecondRow() {
        board = fixture("board-needs-you")
        moveRoute = fixture("board-move-empty-body", code = 400)
        show(needsYouFleet(asking = true))
        waitForTag("board-card-routine:r1")

        compose.onNodeWithTag("board-card-handoff:h1").assertIsDisplayed()
        compose.onNodeWithTag("board-card-thread:thread-other").assertDoesNotExist()
        compose.onNodeWithTag("board-card-todo:t1").assertDoesNotExist()
        compose.onNodeWithTag("inbox-needs-you-count").assertTextEquals("3")
        compose.onNodeWithContentDescription("Inbox, 3 waiting for you").assertExists()

        compose.onNodeWithTag("inbox-segment-board").performClick()
        waitForTag("board-column-needs-you")
        compose.onNodeWithTag("board-column-needs-you").assertTextContains("3")
        compose.onNodeWithTag("inbox-title").performClick()

        compose.onNodeWithTag("board-card-handoff:h1").performClick()
        compose.waitForIdle()
        assertEquals<Destination>(Destination.Chat(ChatTarget.Bot("bot-scout", "thread-post")), navigator.current)
    }

    @Test
    fun anAnsweredQuestionLeavesTwo() {
        board = fixture("board-needs-you-answered")
        show(needsYouFleet(asking = false))
        waitForTag("board-card-routine:r1")
        compose.onNodeWithTag("inbox-needs-you-count").assertTextEquals("2")
        compose.onNodeWithText("The sheet was not found.").assertIsDisplayed()
        compose.onNodeWithTag("inbox-empty").assertDoesNotExist()
    }

    @Test
    fun anEmptyBoardStaysVisibleAndTheInboxIsOneTapAway() {
        board = fixture("board-empty")
        show()
        openBoard()
        waitForTag("board-empty")
        compose.onNodeWithTag("inbox-segment-board").assertIsSelected()

        compose.onNodeWithTag("inbox-title").performClick()
        waitForTag("inbox-empty")
        compose.onNodeWithTag("board-empty").assertDoesNotExist()
    }

    @Test
    fun openingTheBoardReadsWhatChangedWhileTheInboxWasOpen() {
        board = fixture("board-empty")
        show()
        waitForTag("inbox-segment-board")
        compose.waitFor { scene.session.status.value == Session.Status.Live }
        compose.waitForIdle()
        // Let the read that going live starts finish, so that only the tap can bring the new card.
        Thread.sleep(TestWaits.QUIET_MS)
        compose.waitFor { scene.session.board.value.isEmpty }

        val before = boardReads.get()
        board = fixture("board")
        openBoard()
        compose.waitFor { boardReads.get() > before }
        waitForTag("board-card-handoff:h1")
        compose.onNodeWithTag("board-empty").assertDoesNotExist()
    }

    @Test
    fun aRefusalShowsOnTheBoard() {
        board = fixture("board-no-permission", code = 403)
        show()
        openBoard()
        waitForTag("board-not-allowed")
        compose.onNodeWithTag("board-empty").assertDoesNotExist()
        assertNull(scene.session.board.value.cards)
    }

    @Test
    fun aFailedReadShowsOnTheBoardAndCanBeTriedAgain() {
        board = MockResponse().setResponseCode(500)
        show()
        openBoard()
        waitForTag("board-failed")

        board = fixture("board-empty")
        compose.onNodeWithText("Try again").performClick()
        waitForTag("board-empty")
        compose.onNodeWithTag("board-failed").assertDoesNotExist()
    }

    @Test
    fun aComputerWithoutTheMoveRouteShowsTheBoardWithoutMenus() {
        board = fixture("board")
        moveRoute = fixture("board-move-no-route", code = 404)
        show()
        openBoard()
        waitForTag("board-card-handoff:h1")
        compose.waitFor { asked.get() > 0 }
        compose.waitForIdle()
        compose.onNodeWithTag("board-move-todo:td3").assertDoesNotExist()
    }

    @Test
    fun aMenuShowsOnlyOnACardThatCanMoveAndStartsATodo() {
        showMovable("board")
        waitForTag("board-move-todo:td3")
        compose.onNodeWithContentDescription("Move Renew the domain").assertHasClickAction()
        for (id in listOf("handoff:h1", "todo:td1", "handoff:h2", "handoff:h6", "routine:r1")) {
            compose.onNodeWithTag("board-move-$id").assertDoesNotExist()
        }

        move = ok()
        val before = boardReads.get()
        choose("todo:td3", "Start now")
        compose.waitFor { moved.isNotEmpty() && boardReads.get() > before }
        assertEquals(listOf("""{"cardId":"todo:td3","column":"working"}"""), moved.toList())
        assertEquals<Destination>(Destination.Roster, navigator.current)
    }

    @Test
    fun aRefusedMoveShowsTheReasonOnTheCard() {
        showMovable("board")
        move = fixture("board-move-refused", code = 409)
        choose("handoff:h7", "Move to Done")
        val reason = "Couldn\'t move this card: only a todo in To do can start"
        compose.waitFor { compose.onAllNodesWithText(reason).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(reason).assertIsDisplayed()

        move = ok()
        choose("handoff:h7", "Move to Done")
        compose.waitFor { moved.size == 2 }
        compose.waitForIdle()
        compose.onNodeWithText(reason).assertDoesNotExist()
    }

    @Test
    fun onlyAPullThatWorksRemovesTheReasonOfARefusedMove() {
        todoRoute = fixture("todo-empty-body", code = 400)
        showMovable("board")
        move = fixture("board-move-refused", code = 409)
        choose("handoff:h7", "Move to Done")
        val reason = "Couldn\'t move this card: only a todo in To do can start"
        compose.waitFor { compose.onAllNodesWithText(reason).fetchSemanticsNodes().isNotEmpty() }

        // The app reads the Board on its own when it opens.
        compose.onNodeWithTag("inbox-title").performClick()
        val before = boardReads.get()
        openBoard()
        compose.waitFor { boardReads.get() > before }
        compose.waitForIdle()
        compose.onNodeWithText(reason).assertIsDisplayed()

        board = MockResponse().setResponseCode(500)
        pull()
        waitForTag("board-failed")
        compose.onNodeWithText(reason).assertIsDisplayed()

        board = fixture("board")
        pull()
        compose.waitFor { compose.onAllNodesWithText(reason).fetchSemanticsNodes().isEmpty() }
        waitForTag("board-card-handoff:h7")
    }

    @Test
    fun aFinishedTodoGoesBackOnlyAfterAYes() {
        showMovable("board-todos")
        move = ok()
        choose("todo:td4", "Move to To do")
        compose.onNodeWithText("Do this work again?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Do this work again?").assertDoesNotExist()
        assertTrue(moved.isEmpty())

        choose("todo:td4", "Move to To do")
        compose.onNodeWithTag("board-redo-confirm").performClick()
        compose.waitFor { moved.isNotEmpty() }
        assertEquals(listOf("""{"cardId":"todo:td4","column":"todo"}"""), moved.toList())
    }

    @Test
    @Config(sdk = [34], qualifiers = "w390dp-h1400dp-xxhdpi")
    fun lightBoardWithMovesIsWritten() = captureMoves(ThemeMode.LIGHT)

    @Test
    @Config(sdk = [34], qualifiers = "w390dp-h1400dp-xxhdpi")
    fun darkBoardWithMovesIsWritten() = captureMoves(ThemeMode.DARK)

    private fun captureMoves(mode: ThemeMode) {
        moveRoute = fixture("board-move-empty-body", code = 400)
        todoRoute = fixture("todo-empty-body", code = 400)
        capture("board", mode, "board-todo-add", file = "board-moves")
    }

    @Test
    fun lightFullBoardIsWritten() = capture("board", ThemeMode.LIGHT, "board-card-handoff:h1")

    @Test
    fun darkFullBoardIsWritten() = capture("board", ThemeMode.DARK, "board-card-handoff:h1")

    @Test
    @Config(sdk = [34], qualifiers = "w390dp-h1400dp-xxhdpi")
    fun lightGoalIsWritten() = captureGoal(ThemeMode.LIGHT)

    @Test
    @Config(sdk = [34], qualifiers = "w390dp-h1400dp-xxhdpi")
    fun darkGoalIsWritten() = captureGoal(ThemeMode.DARK)

    private fun captureGoal(mode: ThemeMode) {
        moveRoute = fixture("board-move-empty-body", code = 400)
        capture("board-goals", mode, "board-move-handoff:h4", file = "board-goal", above = listOf(Destination.BoardGoal("goal:t1")))
    }

    @Test
    @Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
    fun lightEmptyBoardIsWritten() = capture("board-empty", ThemeMode.LIGHT, "board-empty")

    @Test
    @Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
    fun darkEmptyBoardIsWritten() = capture("board-empty", ThemeMode.DARK, "board-empty")

    private fun showMovable(name: String) {
        board = fixture(name)
        moveRoute = fixture("board-move-empty-body", code = 400)
        show()
        openBoard()
    }

    private fun pull() {
        compose.waitForIdle()
        compose.onNodeWithTag("inbox-tab").performTouchInput { swipeDown() }
    }

    private fun choose(card: String, action: String) {
        waitForTag("board-move-$card")
        compose.waitForIdle()
        compose.onNodeWithTag("board-move-$card").performClick()
        compose.onNodeWithText(action).performClick()
    }

    private fun ok(): MockResponse = MockResponse().setHeader("Content-Type", "application/json").setBody("""{"ok":true}""")

    private fun capture(
        name: String,
        mode: ThemeMode,
        ready: String,
        file: String = name,
        above: List<Destination> = emptyList(),
    ) {
        board = fixture(name)
        start(CompanionNavigator(listOf(Destination.Roster) + above, homeTab = HomeTab.Inbox, boardOpen = true))
        val written = compose.captureDesign(file, mode, beforeCapture = { waitForTag(ready) }) { Home() }
        assertTrue(written.length() > 0)
    }

    private fun show(fleet: Fleet = fleet()) {
        start(CompanionNavigator(homeTab = HomeTab.Inbox), fleet)
        compose.setContent { CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) { Home() } }
        waitForTag("inbox-title")
    }

    private fun openBoard() {
        waitForTag("inbox-segment-board")
        compose.onNodeWithTag("inbox-segment-board").performClick()
    }

    private fun waitForTag(tag: String) = compose.waitFor {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun start(at: CompanionNavigator, fleet: Fleet = fleet()) {
        val context: Context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(ChatPreferences.NAME, Context.MODE_PRIVATE).edit().clear().commit()
        navigator = at
        scene = WiringScene(
            connection = Connection(id = "board-shot", name = "Fixture", host = "127.0.0.1", port = server.port),
            fleet = fleet,
            events = {
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
        )
        scene.session.connect()
    }

    @Composable
    private fun Home() {
        val state by scene.session.state.collectAsState()
        CompositionLocalProvider(
            LocalCompanion provides scene.environment,
            LocalHomeHour provides { 9 },
        ) {
            if (state.bots.isNotEmpty()) {
                when (val destination = navigator.current) {
                    is Destination.BoardGoal -> BoardGoalScreen(destination.cardId, navigator::pop, navigator::open)
                    else -> HomeShell(navigator)
                }
            }
        }
    }

    private fun fixture(name: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(File("../../ios/Tests/CompanionCoreTests/Fixtures/$name.json").readText())

    /** The bots that `board-needs-you.json` names. Atlas waits for the person in one thread while [asking]. */
    private fun needsYouFleet(asking: Boolean): Fleet {
        fun bot(id: String, name: String, vararg tasks: String) =
            """{"id":"$id","threadId":"${tasks.first()}","name":"$name","title":"","description":"","notifications":true,
                "color":"teal","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"fixture","model":"fixture"},
                "tasks":[${tasks.joinToString(",") {
                val activity = if (asking && it == "thread-other") ""","activity":"waiting-on-you"""" else ""
                """{"threadId":"$it","title":"Fixture","createdAt":1.0$activity}"""
            }}]}"""
        return CompanionJson.decodeFromString(
            Fleet.serializer(),
            """{"bots":[${bot("bot-atlas", "Atlas", "thread-atlas", "thread-other")},${bot("bot-scout", "Scout", "thread-post")}],"groups":[]}""",
        )
    }

    /** The bots and the room that `board.json` names, without the conversation `thread-t3`. */
    private fun fleet(): Fleet {
        fun bot(id: String, name: String, color: String, vararg threads: String) =
            """{"id":"$id","threadId":"${threads.first()}","name":"$name","title":"","description":"","notifications":true,
                "color":"$color","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"fixture","model":"fixture"},
                "tasks":[${threads.joinToString(",") { """{"threadId":"$it","title":"Fixture","createdAt":1.0}""" }}]}"""
        return CompanionJson.decodeFromString(
            Fleet.serializer(),
            """{"bots":[
                ${bot("bot-atlas", "Atlas", "teal", "thread-t1", "thread-t2")},
                ${bot("bot-scout", "Scout", "pink", "thread-h1", "thread-h2", "thread-h3", "thread-h4", "thread-h5", "thread-h7")}
            ],"groups":[{"id":"room-trip","threadId":"thread-trip","name":"Trip","memberIds":["bot-atlas","bot-scout"],
                "defaultResponder":{"kind":"auto"},"bulletin":"","unread":false,"createdAt":1.0}]}""",
        )
    }
}

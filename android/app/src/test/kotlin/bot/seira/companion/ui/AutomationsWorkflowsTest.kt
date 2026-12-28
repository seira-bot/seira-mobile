package bot.seira.companion.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.storage.ChatPreferences
import bot.seira.companion.ui.home.HomeShell
import bot.seira.companion.ui.theme.ThemeMode
import bot.seira.companion.ui.workflows.WorkflowRunScreen
import bot.seira.companion.ui.workflows.WorkflowScreen
import bot.seira.companion.waitFor
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

/** Workflows in the Automations tab and their two screens, against a loopback computer. Also writes them to `build/design-screens`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h2600dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class AutomationsWorkflowsTest {
    @get:Rule val compose = createComposeRule(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    /** Answers by method and path. Everything else is a route the computer does not have. */
    private val answers = ConcurrentHashMap<String, MockResponse>()
    private val asked = CopyOnWriteArrayList<String>()
    private val bodies = ConcurrentHashMap<String, String>()

    /** The next answer to such a call waits until a test lets it go. */
    private val held = ConcurrentHashMap<String, CountDownLatch>()
    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private lateinit var navigator: CompanionNavigator

    @Before
    fun startServer() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val call = "${request.method} ${request.path}"
                bodies[call] = request.body.readUtf8()
                asked += call
                // It waits with the answer that was right when the request came.
                val answer = answers[call.substringBefore('?')]
                held.remove(call)?.await()
                return answer ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        answers["GET /api/health"] = json("""{"version":"0.1.247"}""")
        answers["GET /api/routines"] = json(ROUTINES)
        answers["GET /api/workflows"] = fixture("workflows")
        answers["GET /api/workflows/fixture-workflow"] = fixture("workflow")
        answers["GET /api/workflows/fixture-workflow/runs"] = fixture("workflow-runs")
        answers["GET /api/workflow-runs/fixture-run-failed"] = fixture("workflow-run-failed")
        answers["GET /api/workflow-runs/fixture-run-again"] = fixture("workflow-run-completed")
    }

    @After
    fun stopServer() {
        if (::scene.isInitialized) scene.session.disconnect()
        server.shutdown()
    }

    @Test
    fun aComputerWithoutWorkflowsShowsNoGroup() {
        answers["GET /api/workflows"] = fixture("board-no-route", code = 404)
        show { Home() }
        compose.waitFor { "GET /api/workflows" in asked }
        waitForTag("routine-fixture-routine")
        compose.waitForIdle()
        compose.onNodeWithTag("workflows-header").assertDoesNotExist()
    }

    @Test
    fun aFailedRunPutsADotOnTheTabUntilTheTabMarksItSeen() {
        answers["GET /api/routines"] = json(FAILED_RUN)
        show { Home() }
        compose.waitFor { SEEN in asked && dots() == 1 }
        compose.onNodeWithTag("home-tab-automations")
            .assertContentDescriptionEquals("Automations, an automation needs attention")

        answers[SEEN] = json("{}")
        compose.runOnIdle { navigator.selectTab(HomeTab.Chats) }
        compose.waitForIdle()
        assertEquals(1, dots(), "a failed call keeps the dot")
        compose.runOnIdle { navigator.selectTab(HomeTab.Automations) }
        compose.waitFor { dots() == 0 }
        assertEquals(2, asked.count { it == SEEN })
    }

    @Test
    fun aWorkflowOpensFromTheList() {
        show { Home() }
        waitForTag("workflow-row-fixture-workflow")
        compose.onNodeWithTag("workflow-row-fixture-workflow").performClick()
        compose.waitForIdle()
        assertEquals<Destination>(Destination.Workflow("fixture-workflow"), navigator.current)
    }

    @Test
    fun anEmptyListAndARefusalSaySo() {
        answers["GET /api/workflows"] = fixture("workflows-empty")
        show { Home() }
        waitForTag("workflows-empty")

        answers["GET /api/workflows"] = fixture("board-no-permission", code = 403)
        compose.runOnIdle { reloadList() }
        waitForTag("workflows-not-allowed")
        compose.onNodeWithTag("workflows-empty").assertDoesNotExist()
    }

    @Test
    fun aWorkflowShowsItsStepsAndRuns() {
        val opened = mutableListOf<String>()
        show { WorkflowScreen("fixture-workflow", onBack = {}, onOpenRun = { opened += it }) }
        waitForTag("workflow-run-fixture-run-failed")
        compose.onNodeWithTag("workflow-step-collect").assertIsDisplayed()
        compose.onNodeWithTag("workflow-step-write").assertIsDisplayed()
        waitForTag("workflow-start-fixture-routine")

        compose.onNodeWithTag("workflow-run-fixture-run-failed").performClick()
        compose.waitForIdle()
        assertEquals(listOf("fixture-run-failed"), opened)
    }

    @Test
    fun aFailedReadOfTheRoutinesKeepsTheRunNowButton() {
        show { One() }
        waitForTag("workflow-start-fixture-routine")

        answers["GET /api/routines"] = json("{}", code = 500)
        pullToRefresh()

        compose.onNodeWithTag("workflow-start-fixture-routine").assertIsDisplayed()
        compose.onNodeWithTag("workflow-routines-failed").assertDoesNotExist()
        compose.onNodeWithTag("workflow-unused").assertDoesNotExist()
    }

    @Test
    fun aFirstReadOfTheRoutinesThatFailsSaysSoAndCanBeTriedAgain() {
        answers["GET /api/routines"] = json("{}", code = 500)
        show { One() }
        waitForTag("workflow-routines-failed")
        compose.onNodeWithTag("workflow-unused").assertDoesNotExist()
        assertNull(scene.session.actionError, "the page says it in place")

        answers["GET /api/routines"] = json(ROUTINES)
        compose.onNodeWithText("Try again").performClick()
        waitForTag("workflow-start-fixture-routine")
        compose.onNodeWithTag("workflow-routines-failed").assertDoesNotExist()
    }

    @Test
    fun anAnswerWithoutRoutinesStillSaysThatNoneRunsTheWorkflow() {
        show { One() }
        waitForTag("workflow-start-fixture-routine")

        answers["GET /api/routines"] = json("""{"routines":[],"runs":[]}""")
        pullToRefresh()

        waitForTag("workflow-unused")
        compose.onNodeWithText("No routine runs it").assertIsDisplayed()
        compose.onNodeWithTag("workflow-start-fixture-routine").assertDoesNotExist()
    }

    @Test
    fun onlyTheFailedStepOffersToRunAgain() {
        answers[AGAIN] = again("accepted", code = 201)
        show { Run("fixture-run-failed") }
        waitForTag("workflow-again-write")
        compose.onNodeWithTag("workflow-again-collect").assertDoesNotExist()
        compose.onNodeWithText("Three findings", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Quill couldn't finish this step. Open the chat to see why.").assertIsDisplayed()
        compose.onNodeWithText("The document service did not answer.", substring = true).assertDoesNotExist()

        compose.onNodeWithTag("workflow-again-write").performClick()
        waitForTag("workflow-again-result")
        assertEquals(1, asked.count { it == AGAIN })
    }

    @Test
    fun aRefusedRunAgainShowsTheReasonOfTheComputer() {
        answers[AGAIN] = again("refused", code = 409)
        show { Run("fixture-run-failed") }
        waitForTag("workflow-again-write")
        compose.onNodeWithTag("workflow-again-write").performClick()
        waitForTag("workflow-again-result")
        compose.onNodeWithText("Only a failed step can run again.", substring = true).assertIsDisplayed()
    }

    @Test
    fun aCompletedRunOffersNothingToRunAgain() {
        show { Run("fixture-run-again") }
        waitForTag("workflow-run-step-write")
        compose.onNodeWithText("The write-up is ready.").assertIsDisplayed()
        compose.onNodeWithTag("workflow-again-collect").assertDoesNotExist()
        compose.onNodeWithTag("workflow-again-write").assertDoesNotExist()
    }

    @Test
    fun aRunThatIsGoneSaysSo() {
        show { Run("fixture-run-gone") }
        waitForTag("workflow-gone")
    }

    @Test
    fun theWordsOfAStepAreSavedAndTheRowShowsThem() {
        answers[WORDS] = words("saved")
        show { One() }
        edit("write", "Write them up in five lines.")
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForNoTag("workflow-words-write")

        assertEquals(wordsFixture().getValue("request"), CompanionJson.parseToJsonElement(bodies.getValue(WORDS)))
        compose.onNodeWithText("Write them up in five lines.", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("workflow-words-edit-write").assertIsDisplayed()
    }

    @Test
    fun onlyBotCheckAndPostStepsCanBeEdited() {
        answers["GET /api/workflows/fixture-workflow"] = json(EVERY_KIND)
        show { One() }
        waitForTag("workflow-words-edit-bot")
        for (id in listOf("check", "post")) compose.onNodeWithTag("workflow-words-edit-$id").assertIsDisplayed()
        for (id in listOf("wait", "rule", "note")) {
            compose.onNodeWithTag("workflow-step-$id").assertIsDisplayed()
            compose.onNodeWithTag("workflow-words-edit-$id").assertDoesNotExist()
        }
        compose.onNodeWithText("Change the other parts of this workflow on your computer.").assertIsDisplayed()
    }

    @Test
    fun aRefusedTextStaysWithTheReason() {
        answers[WORDS] = words("refused")
        show { One() }
        edit("write", "Shorter.")
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForTag("workflow-words-notice-write")
        compose.onNodeWithText("tell the bot what to do in this step.", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("workflow-words-write").assertTextContains("Shorter.")
    }

    @Test
    fun aTextForAWorkflowThatChangedStaysNextToTheNewerWords() {
        answers[WORDS] = words("stale")
        show { One() }
        edit("write", "Shorter.")
        answers["GET /api/workflows/fixture-workflow"] = json(newer("Write them up for the board."))
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForTag("workflow-words-notice-write")
        compose.onNodeWithText("Write them up for the board.", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("workflow-words-write").assertTextContains("Shorter.")

        answers[WORDS] = words("saved")
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForNoTag("workflow-words-write")
        val sent = CompanionJson.parseToJsonElement(bodies.getValue(WORDS)).jsonObject.getValue("updatedAt")
        assertEquals("1700000005000", sent.jsonPrimitive.content, "the second save names the newer revision")
    }

    @Test
    fun wordsThatAReloadBroughtAreNotOverwrittenUnseen() {
        answers[WORDS] = words("saved")
        show { One() }
        edit("write", "Shorter.")
        answers["GET /api/workflows/fixture-workflow"] = json(newer("Write them up for the board."))
        pullToRefresh()
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForTag("workflow-words-notice-write")
        assertEquals(0, asked.count { it == WORDS })
        compose.onNodeWithTag("workflow-words-write").assertTextContains("Shorter.")
    }

    @Test
    fun aSaveWhoseAnswerGotLostCountsAsSaved() {
        answers[WORDS] = words("stale")
        show { One() }
        edit("write", "Shorter.")
        answers["GET /api/workflows/fixture-workflow"] = json(newer("Shorter."))
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForNoTag("workflow-words-write")
        compose.onNodeWithTag("workflow-words-notice-write").assertDoesNotExist()
    }

    @Test
    fun aTextForAStepThatIsGoneCanStillBeCopied() {
        answers[WORDS] = words("stale")
        show { One() }
        edit("write", "Shorter.")
        answers["GET /api/workflows/fixture-workflow"] = json(EVERY_KIND)
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForTag("workflow-step-check")
        compose.onNodeWithTag("workflow-words-write").assertTextContains("Shorter.")
        compose.onNodeWithTag("workflow-words-save-write").assertDoesNotExist()
        compose.onNodeWithTag("workflow-words-notice-write").assertIsDisplayed()
    }

    @Test
    fun anOlderComputerOffersNoEditing() {
        answers["GET /api/health"] = json("""{"version":"0.1.246"}""")
        show { One() }
        waitForTag("workflow-start-fixture-routine")
        compose.waitForIdle()
        compose.onNodeWithTag("workflow-step-write").assertIsDisplayed()
        compose.onNodeWithTag("workflow-words-edit-write").assertDoesNotExist()
        compose.onNodeWithText("Change the other parts of this workflow on your computer.").assertDoesNotExist()
    }

    @Test
    fun aComputerWithoutTheRouteKeepsTheTextAndHidesEditing() {
        answers.remove("GET /api/health")
        answers[WORDS] = json("""{"error":"no route: PATCH /api/workflows/fixture-workflow/words"}""", code = 404)
        show { One() }
        edit("write", "Shorter.")
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForTag("workflow-words-notice-write")
        compose.onNodeWithText("This needs a newer Seira on your computer.", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("workflow-words-write").assertTextContains("Shorter.")
        compose.onNodeWithTag("workflow-words-save-write").assertDoesNotExist()
        compose.onNodeWithTag("workflow-words-edit-collect").assertDoesNotExist()
    }

    @Test
    fun anEmptyOrTooLongInstructionCannotBeSaved() {
        show { One() }
        edit("write", " ")
        compose.onNodeWithTag("workflow-words-save-write").assertIsNotEnabled()
        compose.onNodeWithTag("workflow-words-write").performTextReplacement("a".repeat(20_001))
        waitForTag("workflow-words-notice-write")
        compose.onNodeWithTag("workflow-words-save-write").assertIsNotEnabled()
        compose.onNodeWithTag("workflow-words-write").performTextReplacement("Shorter.")
        compose.onNodeWithTag("workflow-words-save-write").assertIsEnabled()
    }

    @Test
    fun goingBackAsksBeforeATextIsLost() {
        var closed = 0
        show { WorkflowScreen("fixture-workflow", onBack = { closed++ }, onOpenRun = {}) }
        edit("write", "Shorter.")
        compose.onNodeWithContentDescription("Back").performClick()
        waitForTag("workflow-words-keep")
        compose.onNodeWithTag("workflow-words-keep").performClick()
        waitForNoTag("workflow-words-keep")
        assertEquals(0, closed)
        compose.onNodeWithTag("workflow-words-write").assertTextContains("Shorter.")

        compose.onNodeWithContentDescription("Back").performClick()
        waitForTag("workflow-words-discard")
        compose.onNodeWithTag("workflow-words-discard").performClick()
        compose.waitForIdle()
        assertEquals(1, closed)
        compose.onNodeWithTag("workflow-words-write").assertDoesNotExist()
    }

    @Test
    fun aTextAndTheNewerWordsNextToItSurviveARestart() {
        start()
        answers["GET /api/workflows/fixture-workflow"] = json(EVERY_KIND)
        answers[WORDS] = words("stale")
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) { Scene { One() } } }
        edit("check", "Is it urgent?")
        answers["GET /api/workflows/fixture-workflow"] = json(EVERY_KIND.replace("Is there anything new?", "Is there anything big?"))
        compose.onNodeWithTag("workflow-words-save-check").performClick()
        waitForTag("workflow-words-notice-check")

        restoration.emulateSavedInstanceStateRestore()
        waitForTag("workflow-words-notice-check")
        compose.onNodeWithText("The step now says: Is there anything big?", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("workflow-words-check").assertTextContains("Is it urgent?")
    }

    @Test
    fun aReadFromBeforeTheSaveDoesNotBringTheOldWordsBack() {
        answers[WORDS] = words("saved")
        show { One() }
        edit("write", "Write them up in five lines.")
        waitForTag("workflow-start-fixture-routine")
        val read = "GET /api/workflows/fixture-workflow"
        val release = CountDownLatch(1)
        held[read] = release
        val before = asked.count { it == read }
        val routinesBefore = routineReads()
        compose.onNodeWithTag("workflow-screen").performTouchInput { swipeDown(startY = centerY) }
        compose.waitFor { asked.count { it == read } > before }
        compose.onNodeWithTag("workflow-words-save-write").performClick()
        waitForNoTag("workflow-words-write")
        release.countDown()
        compose.waitFor { routineReads() > routinesBefore }
        compose.waitForIdle()
        compose.onNodeWithText("Write them up in five lines.", substring = true).assertIsDisplayed()
    }

    @Test
    fun captureChangedWordsLight() = captureChangedWords(ThemeMode.LIGHT)

    @Test
    fun captureChangedWordsDark() = captureChangedWords(ThemeMode.DARK)

    private fun captureChangedWords(mode: ThemeMode) {
        answers[WORDS] = words("stale")
        start()
        val written = compose.captureDesign(
            "workflow-words",
            mode,
            beforeCapture = {
                edit("write", "Write them up in five lines.")
                answers["GET /api/workflows/fixture-workflow"] = json(newer("Write them up for the board."))
                compose.onNodeWithTag("workflow-words-save-write").performClick()
                waitForTag("workflow-words-notice-write")
            },
        ) { Scene { One() } }
        assertTrue(written.length() > 0)
    }

    /** Opens the text of a step and types [text]. */
    private fun edit(stepId: String, text: String) {
        waitForTag("workflow-words-edit-$stepId")
        compose.onNodeWithTag("workflow-words-edit-$stepId").performClick()
        waitForTag("workflow-words-$stepId")
        compose.onNodeWithTag("workflow-words-$stepId").performTextReplacement(text)
        compose.waitForIdle()
    }

    private fun waitForNoTag(tag: String) = compose.waitFor {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
    }

    private fun wordsFixture() = CompanionJson.parseToJsonElement(fixtureText("workflow-words")).jsonObject

    private fun words(answer: String): MockResponse = wordsFixture().getValue(answer).jsonObject.let {
        json(it.getValue("body").toString(), it.getValue("status").jsonPrimitive.int)
    }

    /** The fixture workflow after another person changed the step `write`. */
    private fun newer(instruction: String): String = fixtureText("workflow")
        .replace("Write them up.", instruction)
        .replace("\"updatedAt\": 1700000000000", "\"updatedAt\": 1700000005000")

    @Test
    fun captureTheListLight() = capture("workflows-list", ThemeMode.LIGHT, "workflow-row-fixture-workflow") { Home() }

    @Test
    fun captureTheListDark() = capture("workflows-list", ThemeMode.DARK, "workflow-row-fixture-workflow") { Home() }

    @Test
    fun captureAWorkflowLight() = capture("workflow", ThemeMode.LIGHT, "workflow-run-fixture-run-failed") { One() }

    @Test
    fun captureAWorkflowDark() = capture("workflow", ThemeMode.DARK, "workflow-run-fixture-run-failed") { One() }

    @Test
    fun captureAFailedRunLight() = capture("workflow-run", ThemeMode.LIGHT, "workflow-again-write") { Run("fixture-run-failed") }

    @Test
    fun captureAFailedRunDark() = capture("workflow-run", ThemeMode.DARK, "workflow-again-write") { Run("fixture-run-failed") }

    private fun capture(file: String, mode: ThemeMode, ready: String, content: @Composable () -> Unit) {
        start()
        val written = compose.captureDesign(file, mode, beforeCapture = { waitForTag(ready) }) { Scene(content) }
        assertTrue(written.length() > 0)
    }

    private fun show(content: @Composable () -> Unit) {
        start()
        compose.setContent { CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) { Scene(content) } }
    }

    /** Pulls the page down from below its title bar and waits until the spinner goes: the page reads the routines last. */
    private fun pullToRefresh() {
        val before = routineReads()
        compose.waitForIdle()
        compose.onNodeWithTag("workflow-screen").performTouchInput { swipeDown(startY = centerY) }
        compose.waitFor { routineReads() > before }
        compose.waitFor {
            compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
    }

    private fun routineReads(): Int = asked.count { it.startsWith("GET /api/routines") }

    private fun reloadList() {
        CoroutineScope(Dispatchers.Main).launch { scene.session.loadWorkflows() }
    }

    private fun dots(): Int =
        compose.onAllNodesWithTag("home-tab-automations-dot", useUnmergedTree = true).fetchSemanticsNodes().size

    private fun waitForTag(tag: String) = compose.waitFor {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun start() {
        val context: Context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(ChatPreferences.NAME, Context.MODE_PRIVATE).edit().clear().commit()
        navigator = CompanionNavigator(homeTab = HomeTab.Automations)
        scene = WiringScene(
            connection = Connection(id = "workflow-shot", name = "Fixture", host = "127.0.0.1", port = server.port),
            fleet = fleet(),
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
    private fun Scene(content: @Composable () -> Unit) {
        val state by scene.session.state.collectAsState()
        CompositionLocalProvider(
            LocalCompanion provides scene.environment,
            LocalHomeHour provides { 9 },
        ) {
            if (state.bots.isNotEmpty()) content()
        }
    }

    @Composable
    private fun Home() = HomeShell(navigator)

    @Composable
    private fun One() = WorkflowScreen("fixture-workflow", onBack = {}, onOpenRun = {})

    @Composable
    private fun Run(runId: String) = WorkflowRunScreen(runId, onBack = {}, onOpenChat = {})

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun fixtureText(name: String): String = File("../../ios/Tests/CompanionCoreTests/Fixtures/$name.json").readText()

    private fun fixture(name: String, code: Int = 200): MockResponse = json(fixtureText(name), code)

    /** One of the two answers to "run again" in `workflow-run-again.json`. */
    private fun again(answer: String, code: Int): MockResponse = json(
        CompanionJson.parseToJsonElement(fixtureText("workflow-run-again")).jsonObject
            .getValue(answer).jsonObject.getValue("body").toString(),
        code,
    )

    /** The bots that the workflow fixtures name. */
    private fun fleet(): Fleet {
        fun bot(id: String, name: String, color: String, thread: String) =
            """{"id":"$id","threadId":"$thread","name":"$name","title":"","description":"","notifications":true,
                "color":"$color","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"fixture","model":"fixture"},
                "tasks":[{"threadId":"$thread","title":"Fixture","createdAt":1.0}]}"""
        return CompanionJson.decodeFromString(
            Fleet.serializer(),
            """{"bots":[
                ${bot("fixture-bot-scout", "Scout", "pink", "fixture-thread-failed-scout")},
                ${bot("fixture-bot-writer", "Quill", "teal", "fixture-thread-failed-writer")}
            ],"groups":[]}""",
        )
    }

    private companion object {
        const val SEEN = "POST /api/routine-runs/run-1/seen"
        const val WORDS = "PATCH /api/workflows/fixture-workflow/words"
        const val EVERY_KIND = """{"workflow":{"id":"fixture-workflow","name":"Findings","steps":[
            {"id":"bot","kind":"bot","botId":"fixture-bot-scout","instruction":"Collect the findings."},
            {"id":"check","kind":"check","question":"Is there anything new?"},
            {"id":"post","kind":"post","text":"Here is the news."},
            {"id":"wait","kind":"wait","minutes":60},
            {"id":"rule","kind":"rule","field":"count","operator":"gt","value":3},
            {"id":"note","kind":"note","text":"Ask Quill."}],"connections":[],"createdAt":1.0,"updatedAt":1700000005000}}"""
        const val AGAIN = "POST /api/workflow-runs/fixture-run-failed/steps/write/run-again"
        const val ROUTINES = """{"routines":[{"id":"fixture-routine","name":"Morning findings","prompt":"",
            "botId":"fixture-bot-scout","runOn":"maus","enabled":true,"schedule":{"type":"daily","time":"09:00"},
            "durationMinutes":30,"createdAt":1.0,"updatedAt":1.0,"workflowId":"fixture-workflow"}],"runs":[]}"""
        val FAILED_RUN = ROUTINES.replace(
            """"runs":[]""",
            """"runs":[{"id":"run-1","routineId":"fixture-routine","routineName":"Morning findings",
                "botId":"fixture-bot-scout","runOn":"maus","scheduledFor":1.0,"status":"failed","manual":false,"createdAt":1.0}]""",
        )
    }
}

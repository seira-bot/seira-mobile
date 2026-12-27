package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.TestWaits
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.SpendingPeriod
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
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
class SpendingScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    /** The answer for each `from` day, or for every period when it ignores the day. */
    @Volatile
    private var usage: (from: String) -> MockResponse = { MockResponse().setResponseCode(500) }

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/usage" -> usage(request.requestUrl?.queryParameter("from").orEmpty())
                "/api/instances" -> json(INSTANCES)
                else -> MockResponse().setResponseCode(404)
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
                        SpendingScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenSpending = { showsPage = true })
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
        compose.onNodeWithText("Spending").performScrollTo().performClick()
    }

    private fun report(cost: Double, tokens: Int = 1200, extra: String = "") = json(
        """{"total":{"turns":2,"input":$tokens,"output":0,"costUsd":$cost,"unpriced":0},
            "groups":[
              {"key":"bot:a","label":"Builder","turns":1,"input":$tokens,"output":0,"costUsd":$cost,"segments":[
                {"key":"model:claude/opus","label":"opus","turns":1,"input":$tokens,"output":0,"costUsd":$cost}]},
              {"key":"bot:b","label":"Scout","turns":1,"input":7,"output":0,"costUsd":null,"segments":[
                {"key":"model:ollama/local","label":"local","turns":1,"input":7,"output":0,"costUsd":null}]}]
            $extra}""",
    )

    private fun firstDay(period: SpendingPeriod) = period.days(LocalDate.now(ZoneOffset.UTC)).first.toString()

    private fun choose(period: String) {
        compose.onNodeWithText(period).performScrollTo().performClick()
    }

    @Test
    fun `the page shows this month in the order of the desktop`() {
        usage = {
            report(
                cost = 4.25,
                extra = ""","notBilled":{"usd":1.5,"turns":1},
                    "budget":{"spentUsd":4.25,"monthlyUsd":5,"percent":85,"warn":true,"exceeded":false}""",
            )
        }
        mount()
        openPage()
        waitForRow("Cost", "$4.25")
        compose.onNodeWithText("This month").assertIsSelected()
        val inOrder = listOf(
            compose.onNodeWithText("Budgets and limits are changed on the computer."),
            compose.onNodeWithText("Period"),
            compose.onNodeWithText("Summary"),
            row("Cost", "$4.25"),
            row("Tokens", "1.2k"),
            compose.onNodeWithText("$1.50 of this is estimated, not billed", substring = true),
            compose.onNodeWithText("Monthly spend limit"),
            row("Nearing the limit", "$4.25 of $5.00 (85%)"),
            compose.onNodeWithText("Bot"),
            row("Builder", "1.2k · $4.25"),
            row("Scout", "7"),
            compose.onNodeWithText("Model"),
            row("Opus 5.6", "1.2k · $4.25"),
            row("local", "7"),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val asked = generateSequence { server.takeRequest(TestWaits.QUIET_MS, TimeUnit.MILLISECONDS) }.filter { "/api/usage" in it.path.orEmpty() }
        assertEquals(setOf("GET"), asked.map { it.method }.toSet())
    }

    @Test
    fun `an empty period says so and has no limit without one`() {
        usage = { json("""{"total":{"turns":0,"input":0,"output":0,"costUsd":null},"groups":[],"budget":null}""") }
        mount()
        openPage()
        waitForText("Nothing spent in this period.")
        row("Cost", "—").assertExists()
        for (absent in listOf("Bot", "Model", "Monthly spend limit")) compose.onAllNodesWithText(absent).assertCountEquals(0)
    }

    @Test
    fun `turns without a price are named`() {
        usage = { json("""{"total":{"turns":3,"input":9,"output":0,"costUsd":null,"unpriced":3},"groups":[]}""") }
        mount()
        openPage()
        waitForText("Turns counted at $0 because their model has no price: 3. The total leaves them out.")
        compose.onAllNodesWithText("Nothing spent in this period.").assertCountEquals(0)
    }

    @Test
    fun `another period shows its own numbers and never the old ones`() {
        val lastMonth = firstDay(SpendingPeriod.LAST_MONTH)
        usage = { from -> if (from == lastMonth) report(9.0).setHeadersDelay(1, TimeUnit.SECONDS) else report(4.0) }
        mount()
        openPage()
        waitForRow("Cost", "$4.00")
        choose("Last month")
        compose.waitFor { compose.onAllNodes(hasText("Cost") and hasText("$4.00")).fetchSemanticsNodes().isEmpty() }
        waitForRow("Cost", "$9.00")
        compose.onNodeWithText("Last month").assertIsSelected()
    }

    @Test
    fun `a period that does not load keeps no numbers of the period before`() {
        val lastMonth = firstDay(SpendingPeriod.LAST_MONTH)
        usage = { from -> if (from == lastMonth) MockResponse().setResponseCode(500) else report(4.0) }
        mount()
        openPage()
        waitForRow("Cost", "$4.00")
        choose("Last month")
        waitForText("Spending could not be loaded.")
        compose.onAllNodesWithText("Cost").assertCountEquals(0)
        choose("This month")
        waitForRow("Cost", "$4.00")
        compose.onAllNodesWithText("Spending could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `a failed load says so and can be tried again`() {
        mount()
        openPage()
        waitForText("Spending could not be loaded.")
        usage = { report(4.0) }
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        waitForRow("Cost", "$4.00")
        compose.onAllNodesWithText("Spending could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `an older computer needs an update and offers no period`() {
        usage = { MockResponse().setResponseCode(404) }
        mount()
        openPage()
        waitForText("This computer does not send its spending. Update Seira on the computer to see it.")
        compose.onAllNodesWithText("Period").assertCountEquals(0)
        compose.onAllNodesWithText("Try again").assertCountEquals(0)
    }

    @Test
    fun `simple mode has no row and closes the page`() {
        usage = { report(4.0) }
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("Spending").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("Spending")
        openPage()
        waitForRow("Cost", "$4.00")
        scene.environment.chatPreferences.setAdvancedMode(false)
        waitForText("Questions and answers")
        compose.onAllNodesWithText("Spending").assertCountEquals(0)
    }

    @Test
    fun `a switch shows the spending of the new computer`() {
        withSecondComputer({ report(9.0) }) {
            waitForRow("Cost", "$9.00")
            compose.onAllNodes(hasText("Cost") and hasText("$4.00")).assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a computer that does not answer keeps no old number`() {
        withSecondComputer({ MockResponse().setResponseCode(500) }) {
            waitForText("Spending could not be loaded.")
            compose.onAllNodesWithText("Cost").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a pairing without the admin scope closes the page`() {
        usage = { report(4.0) }
        mount(other = server, otherScopes = listOf("client"))
        openPage()
        waitForRow("Cost", "$4.00")
        compose.runOnIdle { scene.session.switchComputer("second") }
        compose.waitFor { !showsPage }
        compose.onAllNodesWithText("Cost").assertCountEquals(0)
    }

    /** Opens the page of the first computer, changes to a second one with its own answer, then runs [check]. */
    private fun withSecondComputer(secondUsage: () -> MockResponse, check: () -> Unit) {
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/api/usage") secondUsage() else MockResponse().setResponseCode(404)
        }
        second.start()
        try {
            usage = { report(4.0) }
            mount(other = second)
            openPage()
            waitForRow("Cost", "$4.00")
            compose.runOnIdle { scene.session.switchComputer("second") }
            compose.waitFor { scene.session.connection.value?.id == "second" }
            check()
        } finally {
            second.shutdown()
        }
    }

    private companion object {
        const val INSTANCES = """{"instances":[{"instanceId":"claude","driverKind":"claude","snapshot":{"state":"available"},
            "models":{"default":"opus","options":[{"id":"opus","label":"Opus 5.6"}]}}]}"""
    }
}

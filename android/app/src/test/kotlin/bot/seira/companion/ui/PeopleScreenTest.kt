package bot.seira.companion.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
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
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.waitFor
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PeopleScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var people: () -> MockResponse = { MockResponse().setResponseCode(500) }

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/people/summary" -> people()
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

    /** Ends the first stream, as a lost connection does. */
    private val drop = CompletableDeferred<Unit>()

    /** False keeps the phone away from the computer after [drop]. */
    private var comesBack = true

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
            fleet = Fleet(listOf(bot(id = "a", name = "Builder")), emptyList()),
            events = { stream ->
                flow {
                    if (!comesBack && drop.isCompleted) awaitCancellation()
                    emit(StreamFrame(Frame.Hello(cursor = "fixture:1", resumed = false), seq = 1))
                    if (stream == 1) drop.await() else awaitCancellation()
                }
            },
        )
        scene.environment.chatPreferences.setAdvancedMode(advanced)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = false) {
                    if (showsPage) {
                        PeopleScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenPeople = { showsPage = true })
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
        waitForText("People")
        compose.onNodeWithText("People").performScrollTo().performClick()
    }

    private fun ago(minutes: Long) = System.currentTimeMillis() - Duration.ofMinutes(minutes).toMillis()

    /** [entry] was here two hours ago. The clock of the computer runs ahead for the last person. */
    private fun answer(entry: String = "ada@example.com", state: String = "listed", rest: String = "") = json(
        """{"state":"$state","people":[
              {"entry":"$entry","role":"admin","lastSeenAt":${ago(minutes = 121)},"devices":2},
              {"entry":"@example.org","role":"member","lastSeenAt":null,"devices":0},
              {"entry":"bo@example.com","role":"member","lastSeenAt":null,"devices":0},
              {"entry":"cy@example.org","role":"member","lastSeenAt":${ago(minutes = -121)},"devices":1,"via":"@example.org"}]$rest}""",
    )

    private fun noList(state: String) = json("""{"state":"$state","people":[]}""")

    /** The page draws what it knows until the time for a late answer is over. */
    private fun waitQuietly() {
        val quiet = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TestWaits.QUIET_MS)
        compose.waitFor {
            compose.onAllNodesWithText("People").fetchSemanticsNodes()
            System.nanoTime() > quiet
        }
    }

    @Test
    fun `the page shows who can sign in and how many the plan allows`() {
        people = { answer(rest = ""","places":{"used":3,"limit":5}""") }
        mount()
        openPage()
        waitForRow("ada@example.com", "Admin · Last seen 2 hours ago · Devices: 2")
        val inOrder = listOf(
            compose.onNodeWithText(
                "People are invited, changed and removed on the computer, in Settings → People. " +
                    "Which bots each person can use is set there too.",
            ),
            compose.onNodeWithText("Who can sign in"),
            row("ada@example.com", "Admin · Last seen 2 hours ago · Devices: 2"),
            row("Everyone at example.org", "User"),
            row("bo@example.com", "User · Not signed in now"),
            row("cy@example.org", "User · Joined through @example.org · Last seen now · Devices: 1"),
            compose.onNodeWithText("Plan"),
            row("Places used", "3 of 5"),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val asked = generateSequence { server.takeRequest(TestWaits.QUIET_MS, TimeUnit.MILLISECONDS) }
            .filter { "/api/people" in it.path.orEmpty() }
        assertEquals(setOf("GET /api/people/summary"), asked.map { "${it.method} ${it.path}" }.toSet())
    }

    @Test
    fun `a plan without a limit says so`() {
        people = { answer(rest = ""","places":{"used":3,"limit":null}""") }
        mount()
        openPage()
        waitForRow("Places used", "3, no limit")
    }

    @Test
    fun `where the organization decides the page shows who signed in`() {
        people = { answer(state = "managedElsewhere") }
        mount()
        openPage()
        waitForText("Your organization's Admin decides who can sign in. This list only shows who has signed in here.")
        compose.onNodeWithText("Signed in here").assertExists()
        row("ada@example.com", "Admin · Last seen 2 hours ago · Devices: 2").assertExists()
        compose.onAllNodesWithText("Who can sign in").assertCountEquals(0)
        compose.onAllNodesWithText("Places used").assertCountEquals(0)
    }

    @Test
    fun `an empty list says so`() {
        people = { noList("listed") }
        mount()
        openPage()
        waitForText("Nobody is on the list yet.")
        compose.onAllNodesWithText("Who can sign in").assertCountEquals(0)
    }

    @Test
    fun `a Team Cloud says that its list is not here`() {
        people = { noList("teamCloud") }
        mount()
        openPage()
        waitForText(
            "The list of people of a Team Cloud is not kept here. Which bots each person can use is set on the computer, " +
                "in Settings → People.",
        )
        compose.onAllNodesWithText("Nobody is on the list yet.").assertCountEquals(0)
    }

    @Test
    fun `a computer that is not shared has no row`() = hasNoRow("notShared")

    @Test
    fun `My Cloud has no row`() = hasNoRow("myCloud")

    private fun hasNoRow(state: String) {
        val asked = AtomicInteger(0)
        people = {
            asked.incrementAndGet()
            noList(state)
        }
        mount()
        compose.waitFor {
            compose.onAllNodesWithText("People").fetchSemanticsNodes()
            asked.get() > 0
        }
        waitQuietly()
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("People").assertCountEquals(0)
    }

    @Test
    fun `a page that is open when the sharing ends says so`() {
        people = { answer() }
        mount()
        waitForText("People")
        people = { noList("notShared") }
        openPage()
        waitForText("Only you can sign in here now, so there is no list of people.")
    }

    @Test
    fun `a failed load says so and can be tried again`() {
        mount()
        openPage()
        waitForText("The people could not be loaded.")
        compose.onAllNodesWithText("Nobody is on the list yet.").assertCountEquals(0)
        people = { answer() }
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        waitForRow("bo@example.com", "User · Not signed in now")
        compose.onAllNodesWithText("The people could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `an older computer needs an update`() {
        people = { MockResponse().setResponseCode(404) }
        mount()
        openPage()
        waitForText("This computer does not send its people. Update Seira on the computer and this app to see them.")
        compose.onAllNodesWithText("Try again").assertCountEquals(0)
    }

    @Test
    fun `simple mode asks nothing, has no row and closes the page`() {
        val asked = AtomicInteger(0)
        people = {
            asked.incrementAndGet()
            answer()
        }
        mount(advanced = false)
        waitQuietly()
        assertEquals(0, asked.get())
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("People").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        openPage()
        waitForRow("bo@example.com", "User · Not signed in now")
        scene.environment.chatPreferences.setAdvancedMode(false)
        waitForText("Questions and answers")
        compose.onAllNodesWithText("People").assertCountEquals(0)
    }

    @Test
    fun `a page that opens again asks again and shows nothing of the last time`() {
        people = { answer() }
        mount()
        openPage()
        waitForRow("bo@example.com", "User · Not signed in now")
        compose.runOnIdle { showsPage = false }
        waitForText("Questions and answers")
        people = { MockResponse().setResponseCode(500) }
        openPage()
        waitForText("The people could not be loaded.")
        compose.onAllNodesWithText("bo@example.com").assertCountEquals(0)
    }

    @Test
    fun `a computer that refuses after a reconnect takes the list away`() {
        people = { answer() }
        mount()
        openPage()
        waitForRow("bo@example.com", "User · Not signed in now")
        val asked = AtomicInteger(0)
        people = {
            asked.incrementAndGet()
            MockResponse().setResponseCode(403)
        }
        drop.complete(Unit)
        // The page asks once without a connection. Before that it has not seen the loss, and would miss the return.
        compose.waitFor {
            compose.onAllNodesWithText("bo@example.com").fetchSemanticsNodes()
            asked.get() > 0
        }
        // The app waits a second before it connects again, on the clock of the main looper.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        waitForText("The people could not be loaded.")
        compose.onAllNodesWithText("bo@example.com").assertCountEquals(0)
    }

    @Test
    fun `a phone that lost its connection keeps the list on the open page`() {
        val asked = AtomicInteger(0)
        people = { answer() }
        mount()
        openPage()
        waitForRow("bo@example.com", "User · Not signed in now")
        people = {
            asked.incrementAndGet()
            MockResponse().setResponseCode(500)
        }
        comesBack = false
        drop.complete(Unit)
        compose.waitFor {
            compose.onAllNodesWithText("bo@example.com").fetchSemanticsNodes()
            asked.get() > 0
        }
        // The answer needs time to reach the page.
        waitQuietly()
        row("bo@example.com", "User · Not signed in now").assertExists()
        compose.onAllNodesWithText("The people could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `a late answer of the old computer never shows under the new one`() {
        val asked = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/api/people/summary") answer(entry = "eve@second.example") else MockResponse().setResponseCode(404)
        }
        second.start()
        try {
            people = { answer() }
            mount(other = second)
            waitForText("People")
            people = {
                asked.countDown()
                gate.await()
                answer()
            }
            openPage()
            compose.waitFor {
                compose.onAllNodesWithText("People").fetchSemanticsNodes()
                asked.count == 0L
            }
            compose.runOnIdle { scene.session.switchComputer("second") }
            waitForRow("eve@second.example", "Admin · Last seen 2 hours ago · Devices: 2")
            gate.countDown()
            compose.waitForIdle()
            compose.onAllNodesWithText("ada@example.com").assertCountEquals(0)
            row("eve@second.example", "Admin · Last seen 2 hours ago · Devices: 2").assertExists()
        } finally {
            gate.countDown()
            second.shutdown()
        }
    }

    @Test
    fun `a switch shows the people of the new computer`() {
        withSecondComputer({ answer(entry = "eve@second.example") }) {
            waitForRow("eve@second.example", "Admin · Last seen 2 hours ago · Devices: 2")
            compose.onAllNodesWithText("ada@example.com").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a computer that does not answer keeps no old person`() {
        withSecondComputer({ MockResponse().setResponseCode(500) }) {
            waitForText("The people could not be loaded.")
            compose.onAllNodesWithText("bo@example.com").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a pairing without the admin scope closes the page`() {
        people = { answer() }
        mount(other = server, otherScopes = listOf("client"))
        openPage()
        waitForRow("bo@example.com", "User · Not signed in now")
        compose.runOnIdle { scene.session.switchComputer("second") }
        compose.waitFor { !showsPage }
        compose.onAllNodesWithText("bo@example.com").assertCountEquals(0)
    }

    /** Opens the page of the first computer, changes to a second one with its own answer, then runs [check]. */
    private fun withSecondComputer(secondPeople: () -> MockResponse, check: () -> Unit) {
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/api/people/summary") secondPeople() else MockResponse().setResponseCode(404)
        }
        second.start()
        try {
            people = { answer() }
            mount(other = second)
            openPage()
            waitForRow("ada@example.com", "Admin · Last seen 2 hours ago · Devices: 2")
            compose.runOnIdle { scene.session.switchComputer("second") }
            compose.waitFor { scene.session.connection.value?.id == "second" }
            check()
        } finally {
            second.shutdown()
        }
    }
}

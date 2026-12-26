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
import java.util.Locale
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
class PhoneDevicesScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var phones: () -> MockResponse = { MockResponse().setResponseCode(500) }

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                PATH -> phones()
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
                        PhoneDevicesScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenPhoneDevices = { showsPage = true })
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
        compose.onNodeWithText("Phone & devices").performScrollTo().performClick()
    }

    private fun ago(minutes: Long) = System.currentTimeMillis() - Duration.ofMinutes(minutes).toMillis()

    /** Half a unit more than the text says, so a slow test still reads the same words. */
    private fun list(other: String = "Tablet", ways: String = ""","ways":{"wifi":true,"anywhere":false}""") = json(
        """{"devices":[
              {"name":"$other","pairedAt":1,"lastSeenAt":${ago(150)},"you":false},
              {"name":"Old phone","pairedAt":1,"lastSeenAt":${ago(3 * 1440 + 720)},"you":false},
              {"name":"My phone","pairedAt":1,"lastSeenAt":${ago(0)},"you":true}]$ways}""",
    )

    @Test
    fun `the page shows the phones and the ways in`() {
        phones = { list() }
        mount()
        openPage()
        waitForRow("Tablet", "Last seen 2 hours ago")
        val inOrder = listOf(
            compose.onNodeWithText("Phones are paired and removed on the computer, in Settings → Phone & devices."),
            compose.onNodeWithText("Paired phones"),
            row("My phone", "This phone · Last seen now"),
            row("Tablet", "Last seen 2 hours ago"),
            row("Old phone", "Last seen 3 days ago"),
            compose.onNodeWithText("How your phone reaches this computer"),
            row("Same Wi-Fi", "Turned on"),
            row("Anywhere", "Turned off"),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onAllNodesWithText(ONLY_SELF).assertCountEquals(0)
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val asked = generateSequence { server.takeRequest(TestWaits.QUIET_MS, TimeUnit.MILLISECONDS) }
            .filter { PATH in it.path.orEmpty() }
        assertEquals(setOf("GET $PATH"), asked.map { "${it.method} ${it.path}" }.toSet())
    }

    @Test
    fun `a server without ways in shows no part for them`() {
        phones = { list(ways = "") }
        mount()
        openPage()
        waitForRow("Tablet", "Last seen 2 hours ago")
        for (absent in listOf("How your phone reaches this computer", "Same Wi-Fi", "Anywhere")) {
            compose.onAllNodesWithText(absent).assertCountEquals(0)
        }
    }

    @Test
    fun `a failed load says so and can be tried again`() {
        mount()
        openPage()
        waitForText(FAILED)
        phones = { list() }
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        waitForRow("Tablet", "Last seen 2 hours ago")
        compose.onAllNodesWithText(FAILED).assertCountEquals(0)
    }

    @Test
    fun `an older computer needs an update`() {
        phones = { MockResponse().setResponseCode(403) }
        mount()
        openPage()
        waitForText(NOT_SENT)
        compose.onAllNodesWithText("Try again").assertCountEquals(0)
    }

    @Test
    fun `simple mode has no row and closes the page`() {
        phones = { list() }
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("Phone & devices").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("Phone & devices")
        openPage()
        waitForRow("Tablet", "Last seen 2 hours ago")
        scene.environment.chatPreferences.setAdvancedMode(false)
        waitForText("Questions and answers")
        compose.onAllNodesWithText("Phone & devices").assertCountEquals(0)
    }

    @Test
    fun `a computer that refuses after a reconnect takes the list away`() {
        phones = { list() }
        mount()
        openPage()
        waitForRow("Tablet", "Last seen 2 hours ago")
        val asked = AtomicInteger(0)
        phones = {
            asked.incrementAndGet()
            MockResponse().setResponseCode(500)
        }
        drop.complete(Unit)
        // The page asks once without a connection. Before that it has not seen the loss, and would miss the return.
        compose.waitFor {
            compose.onAllNodesWithText("Tablet").fetchSemanticsNodes()
            asked.get() > 0
        }
        // The app waits a second before it connects again, on the clock of the main looper.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        waitForText(FAILED)
        compose.onAllNodesWithText("Tablet").assertCountEquals(0)
    }

    @Test
    fun `a phone that lost its connection keeps the list on the open page`() {
        val asked = AtomicInteger(0)
        phones = { list() }
        mount()
        openPage()
        waitForRow("Tablet", "Last seen 2 hours ago")
        phones = {
            asked.incrementAndGet()
            MockResponse().setResponseCode(500)
        }
        comesBack = false
        drop.complete(Unit)
        compose.waitFor {
            compose.onAllNodesWithText("Tablet").fetchSemanticsNodes()
            asked.get() > 0
        }
        // The answer needs time to reach the page.
        val quiet = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TestWaits.QUIET_MS)
        compose.waitFor {
            compose.onAllNodesWithText("Tablet").fetchSemanticsNodes()
            System.nanoTime() > quiet
        }
        row("Tablet", "Last seen 2 hours ago").assertExists()
        compose.onAllNodesWithText(FAILED).assertCountEquals(0)
    }

    @Test
    fun `a late answer of the old computer never shows under the new one`() {
        val asked = CountDownLatch(1)
        val gate = CountDownLatch(1)
        withSecondComputer({ list(other = "Second tablet") }) { second ->
            phones = {
                asked.countDown()
                gate.await()
                list()
            }
            try {
                mount(other = second)
                openPage()
                compose.waitFor {
                    compose.onAllNodesWithText("Phone & devices").fetchSemanticsNodes()
                    asked.count == 0L
                }
                compose.runOnIdle { scene.session.switchComputer("second") }
                waitForRow("Second tablet", "Last seen 2 hours ago")
                gate.countDown()
                compose.waitForIdle()
                compose.onAllNodesWithText("Tablet").assertCountEquals(0)
                row("Second tablet", "Last seen 2 hours ago").assertExists()
            } finally {
                gate.countDown()
            }
        }
    }

    @Test
    fun `a switch to a computer that does not answer keeps no old phone`() {
        withSecondComputer({ MockResponse().setResponseCode(500) }) { second ->
            phones = { list() }
            mount(other = second)
            openPage()
            waitForRow("Tablet", "Last seen 2 hours ago")
            compose.runOnIdle { scene.session.switchComputer("second") }
            waitForText(FAILED)
            compose.onAllNodesWithText("Tablet").assertCountEquals(0)
        }
    }

    @Test
    fun `a pairing without the admin scope says that it sees only itself`() {
        val self = """{"devices":[{"name":"My phone","pairedAt":1,"lastSeenAt":${ago(0)},"you":true}]}"""
        withSecondComputer({ json(self) }) { second ->
            phones = { list() }
            mount(other = second, otherScopes = listOf("client"))
            openPage()
            waitForRow("Tablet", "Last seen 2 hours ago")
            compose.runOnIdle { scene.session.switchComputer("second") }
            waitForText(ONLY_SELF)
            row("My phone", "This phone · Last seen now").assertExists()
            compose.onAllNodesWithText("Tablet").assertCountEquals(0)
        }
    }

    @Test
    fun `the time since a phone was seen is in the language of the app`() {
        val minute = 60_000L
        val now = 1_000_000 * minute
        fun ago(minutes: Long, locale: Locale = Locale.US) = timeAgo(now - minutes * minute, now, locale)
        assertEquals("now", ago(0))
        assertEquals("now", ago(-90))
        assertEquals("1 minute ago", ago(1))
        assertEquals("59 minutes ago", ago(59))
        assertEquals("1 hour ago", ago(60))
        assertEquals("23 hours ago", ago(1439))
        assertEquals("1 day ago", ago(1440))
        assertEquals("40 days ago", ago(40 * 1440))
        assertEquals("vor 2 Stunden", ago(120, Locale.GERMANY))
    }

    /** Runs [check] with a second computer that gives [answer] for its paired phones. */
    private fun withSecondComputer(answer: () -> MockResponse, check: (MockWebServer) -> Unit) {
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                PATH -> answer()
                // A pairing with a server first asks which server this is.
                "/.well-known/seira/environment", "/.well-known/openmausbot/environment" ->
                    json("""{"environmentId":"environment-2","label":"Second"}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        second.start()
        try {
            check(second)
        } finally {
            second.shutdown()
        }
    }

    private companion object {
        const val PATH = "/api/companion/devices"
        const val FAILED = "The paired phones could not be loaded."
        const val ONLY_SELF = "This phone has no permission to see the other paired phones."
        const val NOT_SENT = "This computer does not send its paired phones. Update Seira on the computer to see them. " +
            "If they still do not show, pair this phone again."
    }
}

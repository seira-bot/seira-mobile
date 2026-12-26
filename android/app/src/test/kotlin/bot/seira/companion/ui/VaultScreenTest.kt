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
class VaultScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var vault: () -> MockResponse = { MockResponse().setResponseCode(500) }

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/vault" -> vault()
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
            fleet = Fleet(listOf(bot(id = "a", name = "Builder"), bot(id = "b", name = "Scout")), emptyList()),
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
                        VaultScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenVault = { showsPage = true })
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
        compose.onNodeWithText("Vault").performScrollTo().performClick()
    }

    private fun names(site: String = "shop.example", extra: String = "") = json(
        """{"logins":[
              {"site":"$site","hasTotp":true,"source":"card","bots":"all"},
              {"site":"mail.example","hasTotp":false,"source":"settings","bots":["a","b","gone"]},
              {"site":"old.example","hasTotp":true,"source":"later","bots":[]},
              {"site":"lost.example","hasTotp":false,"source":"settings","bots":["gone"]}],
            "secrets":[{"name":"DEPLOY_TOKEN","bots":["b"]},{"name":"MAPS_KEY","bots":"all"}]$extra}""",
    )

    @Test
    fun `the page shows the names and who may use them`() {
        vault = { names(extra = ""","onePassword":{"connected":true},"bitwarden":{"connected":false}""") }
        mount()
        openPage()
        waitForRow("shop.example", "All bots · 2FA key")
        waitForRow("mail.example", "Builder, Scout")
        val inOrder = listOf(
            compose.onNodeWithText("The Vault is changed on the computer. Passwords and secrets are never sent to this phone."),
            compose.onNodeWithText("Logins"),
            row("lost.example", "No bot that this phone shows"),
            row("mail.example", "Builder, Scout"),
            row("old.example", "No bots · 2FA key"),
            row("shop.example", "All bots · 2FA key"),
            compose.onNodeWithText("Keys & secrets"),
            row("DEPLOY_TOKEN", "Scout"),
            row("MAPS_KEY", "All bots"),
            compose.onNodeWithText("Password manager"),
            row("1Password", "Connected"),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        compose.onAllNodesWithText("Bitwarden").assertCountEquals(0)
        compose.onAllNodesWithText("Nothing saved yet.").assertCountEquals(0)
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val asked = generateSequence { server.takeRequest(TestWaits.QUIET_MS, TimeUnit.MILLISECONDS) }
            .filter { "/api/vault" in it.path.orEmpty() }
        assertEquals(setOf("GET /api/vault"), asked.map { "${it.method} ${it.path}" }.toSet())
    }

    @Test
    fun `an empty vault says so`() {
        vault = { json("""{"logins":[],"secrets":[],"onePassword":{"connected":false}}""") }
        mount()
        openPage()
        waitForText("Nothing saved yet.")
        for (absent in listOf("Logins", "Keys & secrets", "Password manager")) {
            compose.onAllNodesWithText(absent).assertCountEquals(0)
        }
    }

    @Test
    fun `a failed load says so and can be tried again`() {
        mount()
        openPage()
        waitForText("The Vault could not be loaded.")
        compose.onAllNodesWithText("Nothing saved yet.").assertCountEquals(0)
        vault = { names() }
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        waitForRow("MAPS_KEY", "All bots")
        compose.onAllNodesWithText("The Vault could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `an older computer needs an update`() {
        vault = { MockResponse().setResponseCode(404) }
        mount()
        openPage()
        waitForText("This computer does not send the names in its Vault. Update Seira on the computer to see them.")
        compose.onAllNodesWithText("Try again").assertCountEquals(0)
    }

    @Test
    fun `simple mode has no row and closes the page`() {
        vault = { names() }
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("Vault").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("Vault")
        openPage()
        waitForRow("MAPS_KEY", "All bots")
        scene.environment.chatPreferences.setAdvancedMode(false)
        waitForText("Questions and answers")
        compose.onAllNodesWithText("Vault").assertCountEquals(0)
    }

    @Test
    fun `a page that opens again asks again and shows nothing of the last time`() {
        vault = { names() }
        mount()
        openPage()
        waitForRow("MAPS_KEY", "All bots")
        compose.runOnIdle { showsPage = false }
        waitForText("Questions and answers")
        vault = { MockResponse().setResponseCode(500) }
        openPage()
        waitForText("The Vault could not be loaded.")
        compose.onAllNodesWithText("MAPS_KEY").assertCountEquals(0)
    }

    @Test
    fun `a computer that refuses after a reconnect takes the names away`() {
        vault = { names() }
        mount()
        openPage()
        waitForRow("MAPS_KEY", "All bots")
        val asked = AtomicInteger(0)
        vault = {
            asked.incrementAndGet()
            MockResponse().setResponseCode(403)
        }
        drop.complete(Unit)
        // The page asks once without a connection. Before that it has not seen the loss, and would miss the return.
        compose.waitFor {
            compose.onAllNodesWithText("MAPS_KEY").fetchSemanticsNodes()
            asked.get() > 0
        }
        // The app waits a second before it connects again, on the clock of the main looper.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        waitForText("The Vault could not be loaded.")
        compose.onAllNodesWithText("MAPS_KEY").assertCountEquals(0)
    }

    @Test
    fun `a phone that lost its connection keeps the names on the open page`() {
        val asked = AtomicInteger(0)
        vault = { names() }
        mount()
        openPage()
        waitForRow("MAPS_KEY", "All bots")
        vault = {
            asked.incrementAndGet()
            MockResponse().setResponseCode(500)
        }
        comesBack = false
        drop.complete(Unit)
        compose.waitFor {
            compose.onAllNodesWithText("MAPS_KEY").fetchSemanticsNodes()
            asked.get() > 0
        }
        // The answer needs time to reach the page.
        val quiet = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TestWaits.QUIET_MS)
        compose.waitFor {
            compose.onAllNodesWithText("MAPS_KEY").fetchSemanticsNodes()
            System.nanoTime() > quiet
        }
        row("MAPS_KEY", "All bots").assertExists()
        compose.onAllNodesWithText("The Vault could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `a late answer of the old computer never shows under the new one`() {
        val asked = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/api/vault") names(site = "second.example") else MockResponse().setResponseCode(404)
        }
        second.start()
        try {
            vault = {
                asked.countDown()
                gate.await()
                names()
            }
            mount(other = second)
            openPage()
            compose.waitFor {
                compose.onAllNodesWithText("Vault").fetchSemanticsNodes()
                asked.count == 0L
            }
            compose.runOnIdle { scene.session.switchComputer("second") }
            waitForRow("second.example", "All bots · 2FA key")
            gate.countDown()
            compose.waitForIdle()
            compose.onAllNodesWithText("shop.example").assertCountEquals(0)
            row("second.example", "All bots · 2FA key").assertExists()
        } finally {
            gate.countDown()
            second.shutdown()
        }
    }

    @Test
    fun `a switch shows the vault of the new computer`() {
        withSecondComputer({ names(site = "second.example") }) {
            waitForRow("second.example", "All bots · 2FA key")
            compose.onAllNodesWithText("shop.example").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a computer that does not answer keeps no old name`() {
        withSecondComputer({ MockResponse().setResponseCode(500) }) {
            waitForText("The Vault could not be loaded.")
            compose.onAllNodesWithText("MAPS_KEY").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a pairing without the admin scope closes the page`() {
        vault = { names() }
        mount(other = server, otherScopes = listOf("client"))
        openPage()
        waitForRow("MAPS_KEY", "All bots")
        compose.runOnIdle { scene.session.switchComputer("second") }
        compose.waitFor { !showsPage }
        compose.onAllNodesWithText("MAPS_KEY").assertCountEquals(0)
    }

    /** Opens the page of the first computer, changes to a second one with its own answer, then runs [check]. */
    private fun withSecondComputer(secondVault: () -> MockResponse, check: () -> Unit) {
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/api/vault") secondVault() else MockResponse().setResponseCode(404)
        }
        second.start()
        try {
            vault = { names() }
            mount(other = second)
            openPage()
            waitForRow("shop.example", "All bots · 2FA key")
            compose.runOnIdle { scene.session.switchComputer("second") }
            compose.waitFor { scene.session.connection.value?.id == "second" }
            check()
        } finally {
            second.shutdown()
        }
    }
}

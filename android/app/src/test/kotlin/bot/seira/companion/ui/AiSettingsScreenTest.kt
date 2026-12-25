package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Connection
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
class AiSettingsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private var showsPage by mutableStateOf(false)

    @Volatile
    private var config = MockResponse().setResponseCode(500)

    @Volatile
    private var instances = MockResponse().setResponseCode(500)

    private val providers = """{"instances":[
        {"instanceId":"studio","driverKind":"openai-compat","displayName":"Studio server",
         "endpointUrl":"https://gateway.example.com/v1","apiKey":{"last4":"Zq9X"},
         "snapshot":{"state":"unavailable","reason":"No answer from https://gateway.example.com/v1"}},
        {"instanceId":"claude","driverKind":"claudeAgent","displayName":"ada@example.com","cli":"/opt/tools/bin/claude",
         "authentication":{"method":"paste-code","url":"https://signin.example.com/start"},
         "snapshot":{"state":"available","authenticated":false,"account":{"email":"ada@example.com"}},
         "models":{"default":"large","options":[{"id":"large","label":"Claude Large"}]}},
        {"instanceId":"codex","driverKind":"codex","displayName":"Codex","authentication":{"method":"device-code"},
         "snapshot":{"state":"available","authenticated":true},
         "models":{"default":"large","options":[{"id":"large","label":"Codex Large"}]}}],
        "hidden":[{"instanceId":"cursor","driverKind":"cursorAgent","displayName":"Cursor",
         "snapshot":{"state":"available"}}]}"""

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/config" -> config
                "/api/instances" -> instances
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

    private fun mount(advanced: Boolean = true, other: MockWebServer? = null) {
        scene = WiringScene(
            connection = Connection(id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port),
            otherComputers = listOfNotNull(other).map {
                Connection(id = "second", name = "Second", host = "127.0.0.1", port = it.port) to "second-token"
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
                        AiSettingsScreen(onBack = { showsPage = false })
                    } else {
                        SettingsScreen(onBack = {}, onOpenAiSettings = { showsPage = true })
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
        compose.onNodeWithText("AI").performScrollTo().performClick()
    }

    @Test
    fun `the page shows each value in the order of the desktop and no control`() {
        config = json(
            """{"openai":{"last4":"Zq9X"},"profile":{"name":"Ada","email":"ada@example.com"},
                "automaticRecovery":{"enabled":true,"backup":{"instanceId":"claude","model":"large"}},
                "automaticRecoveryLaterBackups":[{"instanceId":"gone","model":"older-model"}],
                "aiPool":{"enabled":true,"mode":"inOrder","members":[{"instanceId":"codex","model":"large"}]},
                "accountRotation":{"enabled":false},"continueAfterLimit":{"enabled":true},
                "savedCodexResets":{"enabled":true,"keep":2},
                "decider":{"provider":"custom","model":"studio-decider","baseUrl":"https://gateway.example.com/v1",
                 "configured":true,"enabled":true,"jobs":{"roomRouting":false}},
                "helpers":{"workersAiAccountId":"0123456789abcdef0123456789abcdef"},
                "imageGen":{"ready":true,"maxPerTurn":6,"codexPlan":"plus","customUrl":"https://gateway.example.com/v1",
                 "customModel":"studio-painter","primary":{"provider":"openai","model":"gpt-image-2"},
                 "fallback":{"provider":"custom","model":"studio-painter"}}}""",
        )
        instances = json(providers)
        mount()
        openPage()
        waitForText("Providers")
        val inOrder = listOf(
            compose.onNodeWithText("These are changed on the computer."),
            compose.onNodeWithText("Providers"),
            row("Claude", "Needs sign-in"),
            row("Codex", "Ready"),
            row("Studio server", "Not set up"),
            row("Cursor", "Turned off"),
            compose.onNodeWithText("AI pool"),
            row("Share usage across AIs", "Turned on"),
            row("How to share", "In order"),
            row("Codex", "Codex Large"),
            compose.onNodeWithText("When a limit is reached"),
            row("Continue work after the limit resets", "Turned on"),
            row("Bots may use a saved reset", "Turned on"),
            row("Always keep", "2"),
            compose.onNodeWithText("Backup model"),
            row("Automatic recovery", "Turned on"),
            row("1. Claude", "Claude Large"),
            row("2. Other AI", "older-model"),
            row("Rotate accounts at the usage limit", "Turned off"),
            compose.onNodeWithText("Routing and extraction"),
            row("Use fast decisions and extraction", "Turned on"),
            row("Provider", "Custom endpoint"),
            row("Who answers in rooms", "Turned off"),
            compose.onNodeWithText("Images"),
            row("Status", "Ready"),
            row("Base provider", "OpenAI"),
            row("Model", "gpt-image-2"),
            row("Backup provider", "Custom endpoint"),
            row("Images per reply", "6"),
        )
        val tops = inOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted().distinct(), tops)
        for (secret in listOf("Zq9X", "example.com", "/opt/tools", "http", "studio-", "0123456789", "plus")) {
            compose.onAllNodesWithText(secret, substring = true).assertCountEquals(0)
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNode(hasClickAction()).assertContentDescriptionEquals("Back")
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test
    fun `an older computer shows only the rows that it sends`() {
        config = json("""{"profile":{"name":"Ada","email":""}}""")
        instances = json(providers)
        mount()
        openPage()
        waitForRow("Codex", "Ready")
        val groups = listOf(
            "AI pool", "When a limit is reached", "Backup model", "Rotate accounts at the usage limit",
            "Routing and extraction", "Images",
        )
        for (text in groups) {
            compose.onAllNodesWithText(text).assertCountEquals(0)
        }
    }

    @Test
    fun `helpers and images that are not set up say so and name no default`() {
        config = json(
            """{"decider":{"provider":"jev","configured":false,"enabled":false,"jobs":{"roomRouting":true}},
                "imageGen":{"ready":false,"primary":{"provider":"new-service","model":"studio-painter"},"fallback":null}}""",
        )
        instances = json(providers)
        mount()
        openPage()
        waitForRow("Use fast decisions and extraction", "Not set up")
        row("Who answers in rooms", "Turned off").assertExists()
        compose.onAllNodesWithText("Provider").assertCountEquals(0)
        row("Status", "Not set up").assertExists()
        row("Base provider", "Other AI").assertExists()
        row("Backup provider", "None").assertExists()
        for (text in listOf("TypeSafe Jev", "new-service", "studio-painter", "Model", "Images per reply", "Detail level")) {
            compose.onAllNodesWithText(text).assertCountEquals(0)
        }
    }

    @Test
    fun `images say when only the backup is ready and show the detail level of their model`() {
        config = json(
            """{"imageGen":{"ready":true,"maxPerTurn":4,"complexity":"low",
                "primary":{"provider":"openai","model":"gpt-image-2.6-sunburst","configured":false},
                "fallback":{"provider":"gemini","model":"gemini-2.5-flash-image","configured":true}}}""",
        )
        instances = json(providers)
        mount()
        openPage()
        waitForRow("Status", "Ready with the backup only")
        row("Backup provider", "Gemini").assertExists()
        row("Detail level", "Low").assertExists()
        val tops = listOf("Images per reply", "Detail level").map {
            compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y
        }
        assertEquals(tops.sorted().distinct(), tops)
    }

    @Test
    fun `decisions of the Cloud plan name the plan and not the service behind it`() {
        config = json("""{"decider":{"provider":"jev","included":true,"configured":true,"enabled":true}}""")
        instances = json(providers)
        mount()
        openPage()
        waitForRow("Provider", "Included with your Cloud plan")
        compose.onAllNodesWithText("TypeSafe Jev").assertCountEquals(0)
        compose.onAllNodesWithText("Images").assertCountEquals(0)
    }

    @Test
    fun `a computer that sends none of the values says so`() {
        config = json("{}")
        instances = json("{}")
        mount()
        openPage()
        waitForText("This computer does not send these settings. Update Seira on the computer to see them.")
    }

    @Test
    fun `one failed request shows the failure and can be tried again`() {
        config = json("""{"continueAfterLimit":{"enabled":true}}""")
        mount()
        openPage()
        waitForText("These settings could not be loaded.")
        compose.onAllNodesWithText("Continue work after the limit resets").assertCountEquals(0)
        instances = json(providers)
        compose.onNodeWithText("Try again").performClick()
        waitForRow("Codex", "Ready")
        compose.onAllNodesWithText("These settings could not be loaded.").assertCountEquals(0)
    }

    @Test
    fun `simple mode has no row and closes the page`() {
        config = json("""{"continueAfterLimit":{"enabled":true}}""")
        instances = json(providers)
        mount(advanced = false)
        compose.onNodeWithText("Questions and answers").assertExists()
        compose.onAllNodesWithText("AI").assertCountEquals(0)
        scene.environment.chatPreferences.setAdvancedMode(true)
        waitForText("AI")
        openPage()
        waitForRow("Codex", "Ready")
        scene.environment.chatPreferences.setAdvancedMode(false)
        waitForText("Questions and answers")
        compose.onAllNodesWithText("AI").assertCountEquals(0)
    }

    @Test
    fun `a switch shows the values of the new computer`() {
        val grok = """{"instances":[{"instanceId":"grok","driverKind":"grokAgent","displayName":"Grok",
            "snapshot":{"state":"available"}}]}"""
        withSecondComputer(json("{}"), json(grok)) {
            waitForRow("Grok", "Ready")
            compose.onAllNodesWithText("Codex").assertCountEquals(0)
            compose.onAllNodesWithText("Continue work after the limit resets").assertCountEquals(0)
        }
    }

    @Test
    fun `a switch to a computer that does not answer keeps no old value`() {
        val failure = MockResponse().setResponseCode(500)
        withSecondComputer(failure, failure) {
            waitForText("These settings could not be loaded.")
            compose.onAllNodesWithText("Codex").assertCountEquals(0)
            compose.onAllNodesWithText("Continue work after the limit resets").assertCountEquals(0)
        }
    }

    /** Opens the page of the first computer, changes to a second one with its own answers, then runs [check]. */
    private fun withSecondComputer(secondConfig: MockResponse, secondInstances: MockResponse, check: () -> Unit) {
        val second = MockWebServer()
        second.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/config" -> secondConfig
                "/api/instances" -> secondInstances
                else -> MockResponse().setResponseCode(404)
            }
        }
        second.start()
        try {
            config = json("""{"continueAfterLimit":{"enabled":true}}""")
            instances = json(providers)
            mount(other = second)
            openPage()
            waitForRow("Codex", "Ready")
            compose.runOnIdle { scene.session.switchComputer("second") }
            compose.waitFor { scene.session.connection.value?.id == "second" }
            check()
        } finally {
            second.shutdown()
        }
    }
}

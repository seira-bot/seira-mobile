package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bot.seira.companion.core.Bot
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Connection
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.ModelSelection
import bot.seira.companion.core.Session
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.ui.profile.BotProfileScreen
import bot.seira.companion.waitFor
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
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
class BotModelEditorsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: MockWebServer
    private lateinit var scene: WiringScene
    private lateinit var scout: Bot
    private val ready = mutableStateOf(false)
    private val sent = CopyOnWriteArrayList<JsonObject>()

    /** Null saves the change, as a computer with these settings does. */
    @Volatile
    private var refusal: MockResponse? = null

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                // The phone asks who it talks to before it opens the stream.
                "/.well-known/seira/environment", "/.well-known/openmausbot/environment" ->
                    json("""{"environmentId":"fixture","label":"Fixture"}""")
                "/api/instances" -> json(INSTANCES)
                "/api/config" -> json("""{"cacheKeepWarm":{"enabled":true,"windowMinutes":120}}""")
                "/api/bots/a/model" -> save(CompanionJson.parseToJsonElement(request.body.readUtf8()).jsonObject)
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

    private fun save(body: JsonObject): MockResponse {
        sent += body
        refusal?.let { return it }
        scout = scout.copy(
            fallback = body["fallback"] ?: scout.fallback,
            cacheKeepWarm = if ("cacheKeepWarm" in body) body["cacheKeepWarm"] else scout.cacheKeepWarm,
        )
        return json("""{"bot":${CompanionJson.encodeToString(Bot.serializer(), scout)}}""")
    }

    private fun list(vararg backups: Pair<String, String>): JsonElement = JsonArray(
        backups.map { (instance, model) ->
            JsonObject(mapOf("instanceId" to JsonPrimitive(instance), "model" to JsonPrimitive(model)))
        },
    )

    private fun mount(backups: JsonElement, admin: Boolean = true, advanced: Boolean = true) {
        scout = Bot(
            id = "a", threadId = "t-a", name = "Scout", title = "", description = "",
            notifications = true, color = "teal", unread = false,
            modelSelection = ModelSelection("claude", "sonnet"), createdAt = 1.0, fallback = backups,
        )
        scene = WiringScene(
            connection = Connection(
                id = "fx", name = "Fixture", host = "127.0.0.1", port = server.port,
                serverEnvironmentId = "fixture", serverScopes = listOf(if (admin) "admin" else "client"),
            ),
            fleet = Fleet(listOf(scout), emptyList()),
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
                    // The page closes itself when its bot is unknown, so it waits for the fleet.
                    if (scene.session.state.value.bot("a") != null || ready.value) {
                        BotProfileScreen(botId = "a", tab = "settings", onBack = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { scene.session.connect() }
        compose.waitFor { scene.session.status.value == Session.Status.Live && scene.session.state.value.bot("a") != null }
        compose.runOnIdle { ready.value = true }
        if (advanced) compose.waitFor { compose.onAllNodesWithTag("profile-keep-warm").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun waitForText(text: String) =
        compose.waitFor { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** The field shows the value and works again, so its change is no longer on the way. */
    private fun waitForField(label: String, value: String) = compose.waitFor {
        compose.onAllNodes(hasText(label) and hasText(value) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    }

    private fun pick(field: String, choice: String) {
        // The fields wait for the list of AIs, which loads after the rest of the page.
        val picker = hasText(field) and isEnabled() and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        compose.waitFor { compose.onAllNodes(picker).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(picker).performScrollTo().performClick()
        val item = hasText(choice) and hasClickAction() and SemanticsMatcher.keyNotDefined(SemanticsProperties.EditableText)
        compose.waitFor { compose.onAllNodes(item).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(item).performClick()
        compose.waitForIdle()
    }

    private fun press(description: String) {
        compose.waitFor {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(description).performScrollTo().assertIsEnabled().performClick()
    }

    private fun changed(field: String): List<JsonElement?> = sent.map {
        assertEquals(setOf(field), it.keys)
        it[field]
    }

    @Test
    fun `an AI is added with a model that nothing else uses`() {
        mount(list())
        pick("Add a backup AI", "Claude")
        waitForField("1. Claude", "Opus")
        assertEquals(listOf<JsonElement?>(list("claude" to "opus")), changed("fallback"))
    }

    @Test
    fun `another model of a backup is saved`() {
        mount(list("codex" to "gpt"))
        waitForField("1. Codex", "GPT")
        pick("1. Codex", "GPT mini")
        waitForField("1. Codex", "GPT mini")
        assertEquals(listOf<JsonElement?>(list("codex" to "mini")), changed("fallback"))
    }

    @Test
    fun `backups change places and stop at the ends`() {
        mount(list("codex" to "gpt", "claude" to "opus"))
        waitForField("2. Claude", "Opus")
        compose.onNodeWithContentDescription("Move up, 1. Codex").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Move down, 2. Claude").assertIsNotEnabled()
        press("Move up, 2. Claude")
        waitForField("1. Claude", "Opus")
        assertEquals(listOf<JsonElement?>(list("claude" to "opus", "codex" to "gpt")), changed("fallback"))
    }

    @Test
    fun `a backup is removed`() {
        mount(list("codex" to "gpt", "claude" to "opus"))
        waitForField("1. Codex", "GPT")
        press("Remove 1. Codex from the fallback list")
        waitForField("1. Claude", "Opus")
        compose.waitFor { compose.onAllNodesWithText("2. Claude").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithContentDescription("Move up, 1. Claude").assertCountEquals(0)
        assertEquals(listOf<JsonElement?>(list("claude" to "opus")), changed("fallback"))
    }

    @Test
    fun `a list of five takes no more`() {
        mount(list("codex" to "gpt", "codex" to "mini", "claude" to "opus", "gone" to "x"))
        waitForText("4. gone")
        pick("Add a backup AI", "Grok")
        waitForField("5. Grok", "Grok 5")
        compose.waitFor { compose.onAllNodesWithText("Add a backup AI").fetchSemanticsNodes().isEmpty() }
        assertEquals(5, (changed("fallback").single() as JsonArray).size)
    }

    @Test
    fun `without the admin scope both settings only show their value`() {
        mount(list("codex" to "gpt"), admin = false)
        for (setting in listOf("profile-backup-models", "profile-keep-warm")) {
            compose.onNodeWithTag(setting).assert(hasText("Change this on the computer.", substring = true))
        }
        compose.onAllNodesWithText("Add a backup AI").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Remove 1.", substring = true).assertCountEquals(0)
        assertEquals(0, sent.size)
    }

    @Test
    fun `simple mode shows neither setting`() {
        mount(list("codex" to "gpt"), advanced = false)
        waitForText("Apply model")
        compose.onAllNodesWithTag("profile-backup-models").assertCountEquals(0)
        compose.onAllNodesWithTag("profile-keep-warm").assertCountEquals(0)
    }

    @Test
    fun `a refused change puts the old list back and says why`() {
        refusal = MockResponse().setResponseCode(400).setBody("""{"error":"fallback engine \"codex\" is not available"}""")
        mount(list("codex" to "gpt", "claude" to "opus"))
        waitForField("2. Claude", "Opus")
        press("Move up, 2. Claude")
        waitForText("fallback engine \"codex\" is not available")
        waitForField("1. Codex", "GPT")
        waitForField("2. Claude", "Opus")
    }

    @Test
    fun `an older computer needs an update`() {
        refusal = MockResponse().setResponseCode(400).setBody("""{"error":"unsupported model field: cacheKeepWarm"}""")
        mount(list())
        pick("Keep prompt cache warm", "Off")
        waitForText("This computer can't take this change from a phone yet. Update Seira on it.")
        waitForText("Same as Settings (On)")
    }

    @Test
    fun `the prompt cache takes each of its three values`() {
        mount(list())
        pick("Keep prompt cache warm", "Off")
        waitForField("Keep prompt cache warm", "Off")
        pick("Keep prompt cache warm", "On")
        waitForField("Keep prompt cache warm", "On")
        pick("Keep prompt cache warm", "Same as Settings (On)")
        waitForField("Keep prompt cache warm", "Same as Settings (On)")
        assertEquals(listOf<JsonElement?>(JsonPrimitive(false), JsonPrimitive(true), JsonNull), changed("cacheKeepWarm"))
    }

    private companion object {
        const val INSTANCES = """{"instances":[
            {"instanceId":"claude","driverKind":"claudeAgent","displayName":"Claude","snapshot":{"state":"available"},
             "models":{"default":"sonnet","options":[{"id":"sonnet","label":"Sonnet"},{"id":"opus","label":"Opus"}]}},
            {"instanceId":"codex","driverKind":"codex","displayName":"Codex","snapshot":{"state":"available"},
             "models":{"default":"gpt","options":[{"id":"gpt","label":"GPT"},{"id":"mini","label":"GPT mini"}]}},
            {"instanceId":"grok","driverKind":"grokAgent","displayName":"Grok","snapshot":{"state":"available"},
             "models":{"default":"g5","options":[{"id":"g5","label":"Grok 5"}]}}]}"""
    }
}

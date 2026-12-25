package bot.seira.companion.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

class AiSettingsTest {
    private lateinit var server: MockWebServer
    private val secrets = listOf(
        "Zq9X", "example.com", "/opt/tools", "http", "login",
        "studio-decider", "studio-painter", "0123456789abcdef", "plus",
    )

    @Volatile
    private var config = MockResponse().setResponseCode(500)

    @Volatile
    private var instances = MockResponse().setResponseCode(500)

    @Volatile
    private var beforeAnswer: () -> Unit = {}

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                beforeAnswer()
                return when (request.path) {
                    "/api/config" -> config
                    "/api/instances" -> instances
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun parsed(body: String): JsonObject = CompanionJson.decodeFromString(body)

    private fun settings(config: String = "{}", instances: String = "{}") = AiSettings.of(parsed(config), parsed(instances))

    private fun provider(fields: String): AiProvider? =
        settings(instances = """{"instances":[{$fields}]}""").providers.singleOrNull()

    private val full = AiSettings(
        providers = listOf(
            AiProvider("Claude", AiProviderState.READY),
            AiProvider("Claude", AiProviderState.NEEDS_SIGN_IN),
            AiProvider("Codex", AiProviderState.READY),
            AiProvider("Studio server", AiProviderState.NOT_SET_UP),
            AiProvider("Cursor", AiProviderState.OFF),
        ),
        pool = true,
        poolMode = AiPoolMode.EVEN,
        poolMembers = listOf(AiChoice("Claude", "Claude Large"), AiChoice("Codex", "Codex Large")),
        continueAfterLimit = true,
        savedResets = true,
        savedResetsKept = 1,
        recovery = true,
        backups = listOf(
            AiChoice("Codex", "Codex Large"),
            AiChoice("Claude", "Claude Small"),
            AiChoice(null, "older-model"),
        ),
        accountRotation = true,
        helpers = AiHelperState.ON,
        helperService = AiService.CUSTOM,
        roomRouting = true,
        images = AiImagesState.READY,
        imagePrimary = AiImageChoice(AiService.OPENAI, "gpt-image-2"),
        imageFallback = AiImageChoice(AiService.CUSTOM, null),
        imagesPerTurn = 6,
    )

    @Test
    fun aFullAnswerFillsEveryRowInTheOrderOfTheDesktop() {
        assertEquals(full, AiSettings.of(decodeFixture("ai-settings-config"), decodeFixture("ai-settings-instances")))
    }

    @Test
    fun noPrivateValueOfTheAnswersReachesThePage() {
        val sent = fixtureText("ai-settings-config") + fixtureText("ai-settings-instances")
        val shown = AiSettings.of(decodeFixture("ai-settings-config"), decodeFixture("ai-settings-instances")).toString()
        for (secret in secrets) {
            assertTrue(secret in sent, secret)
            assertFalse(secret in shown, secret)
        }
    }

    @Test
    fun anOlderAnswerHidesTheRowsThatItDoesNotSend() {
        val older = AiSettings.of(decodeFixture("config"), decodeFixture("instances"))
        assertEquals(AiSettings(providers = listOf(AiProvider("Ghost", AiProviderState.NOT_SET_UP))), older)
        assertTrue(settings().isEmpty)
    }

    @Test
    fun anUnknownShapeHidesOnlyItsOwnRow() {
        val good = mapOf(
            "aiPool" to """{"enabled":false,"mode":"even","members":[]}""",
            "continueAfterLimit" to """{"enabled":false}""",
            "savedCodexResets" to """{"enabled":false}""",
            "automaticRecovery" to """{"enabled":false}""",
            "accountRotation" to """{"enabled":false}""",
            "decider" to """{"configured":false}""",
            "imageGen" to """{"ready":false}""",
        )
        for (broken in good.keys) {
            val expected = AiSettings(
                pool = false.takeUnless { broken == "aiPool" },
                continueAfterLimit = false.takeUnless { broken == "continueAfterLimit" },
                savedResets = false.takeUnless { broken == "savedCodexResets" },
                recovery = false.takeUnless { broken == "automaticRecovery" },
                accountRotation = false.takeUnless { broken == "accountRotation" },
                helpers = AiHelperState.NOT_SET_UP.takeUnless { broken == "decider" },
                images = AiImagesState.NOT_SET_UP.takeUnless { broken == "imageGen" },
            )
            val shapes = listOf(
                "null", "true", "7", "\"on\"", "[1]", "{}", """{"enabled":"true"}""", """{"enabled":1}""",
                """{"configured":"true"}""", """{"ready":1}""",
            )
            for (shape in shapes) {
                val body = good.entries.joinToString(",", "{", "}") { (field, value) ->
                    "\"$field\":${if (field == broken) shape else value}"
                }
                assertEquals(expected, settings(body), "$broken: $shape")
            }
        }
        for (shape in listOf("null", "true", "7", "\"none\"", "{}", "[7,null,[]]")) {
            val answer = settings("""{"accountRotation":{"enabled":false}}""", """{"instances":$shape,"hidden":$shape}""")
            assertEquals(AiSettings(accountRotation = false), answer, shape)
        }
    }

    @Test
    fun aProviderHasTheStateThatTheDesktopGivesIt() {
        fun state(fields: String) = provider(""""instanceId":"a","displayName":"A",$fields""")?.state
        assertEquals(AiProviderState.READY, state(""""snapshot":{"state":"available"}"""))
        assertEquals(AiProviderState.READY, state(""""snapshot":{"state":"available","authenticated":true}"""))
        assertEquals(AiProviderState.NEEDS_SIGN_IN, state(""""snapshot":{"state":"available","authenticated":false}"""))
        assertEquals(
            AiProviderState.READY,
            state(""""access":"custom","snapshot":{"state":"available","authenticated":false}"""),
        )
        assertEquals(AiProviderState.NOT_SET_UP, state(""""snapshot":{"state":"unavailable"}"""))
        assertEquals(AiProviderState.NOT_SET_UP, state(""""driverKind":"clineAgent","snapshot":{"state":"available"}"""))
        for (snapshot in listOf("null", "{}", "7", """{"state":"later"}""", """{"state":"available","authenticated":"yes"}""")) {
            assertNull(state(""""snapshot":$snapshot"""), snapshot)
        }
        assertNull(provider(""""displayName":"A","snapshot":{"state":"available"}"""))
    }

    @Test
    fun aNameThatCanHoldAPrivateValueGivesWayToTheNameOfTheProduct() {
        val unsafe = listOf(
            "ada@example.com", "Work (ada@example.com)", "https://gateway.example.com/v1", "gateway.example.com",
            "example.com", "localhost:8080", "192.168.1.20", "/opt/tools/bin/claude", "Claude ~/work", "C:\\tools\\claude",
            "sk-ant-abcdefgh12345678", "Key …Zq9X", "Key ••••Zq9X", "Key ...Zq9X", "a".repeat(121), "two\nlines", "  ",
            "acme.dev", "example.ai", "Localhost", "ollama.home", "[fe80::1]", "::1", "xn--e1a.xn--p1ai",
        )
        for (name in unsafe) {
            val quoted = CompanionJson.encodeToString(name)
            val entry = """"instanceId":"a","displayName":$quoted,"snapshot":{"state":"available"}"""
            assertEquals("Claude", provider("""$entry,"driverKind":"claudeAgent"""")?.name, name)
            assertEquals(AiProvider(null, AiProviderState.READY), provider("""$entry,"driverKind":"new-engine""""), name)
        }
        val safe = listOf(
            "Claude (API key)", "Z.ai GLM Coding Plan", "Company · Claude", "pi", "GLM 4.5 / coding", "Claude Opus 4.6",
            "anthropic/claude-sonnet-4.5", "qwen3:14b", "claude-sonnet-4-5@20250929", "@cf/meta/llama-3.1-8b",
            "us.anthropic.claude-sonnet-4-5",
        )
        for (text in safe) assertEquals(text, AiSettingsText.safe(" $text "))
        for (name in safe.take(6) + "Local: fast" + "GLM 4.5") assertEquals(name, AiSettingsText.safeName(name))
    }

    @Test
    fun aModelThatCanHoldAPathShowsOnlyItsAi() {
        val pool = """{"aiPool":{"enabled":true,"mode":"turns","members":[{"instanceId":"a","model":"/opt/models/a.gguf"}]}}"""
        val list = """{"instances":[{"instanceId":"a","displayName":"Local","snapshot":{"state":"available"}}]}"""
        assertEquals(listOf(AiChoice("Local", null)), settings(pool, list).poolMembers)
    }

    @Test
    fun theBackupsShowOnlyWhenTheirWholeOrderIsKnown() {
        val first = """{"instanceId":"a","model":"one"}"""
        fun backups(recovery: String, later: String = "") =
            settings("""{"automaticRecovery":{$recovery}$later}""").backups?.map { it.model }
        assertEquals(listOf<String?>("one"), backups(""""enabled":true,"backup":$first"""))
        assertEquals(
            listOf<String?>("one", "two"),
            backups(
                """"enabled":true,"backup":$first""",
                ""","automaticRecoveryLaterBackups":[{"instanceId":"b","model":"two"}]""",
            ),
        )
        assertEquals(emptyList(), backups(""""enabled":true"""))
        assertNull(backups(""""enabled":false,"backup":$first"""))
        assertNull(backups(""""enabled":true,"backup":7"""))
        for (later in listOf("7", "{}", "[7]", """[{"instanceId":"b"}]""", """[{"instanceId":"b","model":2}]""")) {
            assertNull(backups(""""enabled":true,"backup":$first""", ""","automaticRecoveryLaterBackups":$later"""), later)
        }
    }

    @Test
    fun aPoolShowsItsModeAndMembersOnlyWhileItIsOn() {
        val members = """"members":[{"instanceId":"a","model":"one"}]"""
        val off = settings("""{"aiPool":{"enabled":false,"mode":"even",$members}}""")
        assertEquals(AiSettings(pool = false), off)
        for ((wire, mode) in listOf("even" to AiPoolMode.EVEN, "turns" to AiPoolMode.TURNS, "inOrder" to AiPoolMode.IN_ORDER)) {
            assertEquals(mode, settings("""{"aiPool":{"enabled":true,"mode":"$wire",$members}}""").poolMode)
        }
        val unknown = settings("""{"aiPool":{"enabled":true,"mode":"later","members":[{"instanceId":7}]}}""")
        assertEquals(AiSettings(pool = true), unknown)
    }

    @Test
    fun accountRotationIsOnOnlyAfterTheWarningThatThisAppKnows() {
        fun rotation(fields: String) = settings("""{"accountRotation":{$fields}}""").accountRotation
        assertEquals(true, rotation(""""enabled":true,"accepted":1"""))
        assertEquals(false, rotation(""""enabled":true"""))
        assertEquals(false, rotation(""""enabled":false,"accepted":1"""))
        assertNull(rotation(""""enabled":true,"accepted":2"""))
        assertNull(rotation(""""enabled":true,"accepted":"1""""))
    }

    @Test
    fun savedResetsShowOnlyWithCodexAndTheNumberOnlyWhileTheyAreOn() {
        fun saved(fields: String, driver: String = "codex") = settings(
            """{"savedCodexResets":{$fields}}""",
            """{"instances":[{"instanceId":"a","driverKind":"$driver"}]}""",
        ).let { it.savedResets to it.savedResetsKept }
        assertEquals(true to 2, saved(""""enabled":true,"keep":2"""))
        assertEquals(true to 0, saved(""""enabled":true"""))
        assertEquals(false to null, saved(""""enabled":false,"keep":2"""))
        for (keep in listOf("-1", "1.5", "\"1\"", "true", "1e300", "[]")) {
            assertEquals(true to null, saved(""""enabled":true,"keep":$keep"""), keep)
        }
        assertEquals(null to null, saved(""""enabled":true,"keep":2""", driver = "claudeAgent"))
    }

    @Test
    fun theMacAppStoreDesktopHasNoSettingFromTheBackupModelOn() {
        val body = """"automaticRecovery":{"enabled":false},"accountRotation":{"enabled":false},"continueAfterLimit":{"enabled":true},
            "decider":{"provider":"jev","configured":true,"enabled":true,"jobs":{"roomRouting":true}},
            "imageGen":{"ready":true,"primary":{"provider":"openai","model":"one"},"fallback":null,"maxPerTurn":4}"""
        assertEquals(AiSettings(continueAfterLimit = true), settings("""{"macAppStore":true,$body}"""))
    }

    @Test
    fun theHelpersAreOnOnlyWithAServiceThatDecides() {
        fun decider(fields: String) = settings("""{"decider":{$fields}}""")
        val rest = """"provider":"openrouter","jobs":{"roomRouting":true}"""
        assertEquals(
            AiSettings(helpers = AiHelperState.ON, helperService = AiService.OPENROUTER, roomRouting = true),
            decider(""""configured":true,"enabled":true,$rest"""),
        )
        assertEquals(
            AiSettings(helpers = AiHelperState.OFF, helperService = AiService.OPENROUTER, roomRouting = false),
            decider(""""configured":true,"enabled":false,$rest"""),
        )
        assertEquals(
            AiSettings(helpers = AiHelperState.NOT_SET_UP, roomRouting = false),
            decider(""""configured":false,"enabled":true,$rest"""),
        )
        assertEquals(AiSettings(helperService = AiService.OPENROUTER), decider(""""configured":true,"enabled":"yes",$rest"""))
        assertEquals(AiSettings(), decider(""""enabled":true,$rest"""))
        val on = """"configured":true,"enabled":true"""
        assertEquals(false, decider("""$on,"jobs":{"roomRouting":false}""").roomRouting)
        for (jobs in listOf("null", "7", "[]", "{}", """{"roomRouting":"true"}""", """{"roomRouting":1}""")) {
            assertEquals(AiSettings(helpers = AiHelperState.ON), decider("""$on,"jobs":$jobs"""), jobs)
        }
    }

    @Test
    fun aServiceHasTheNameOfItsProductAndNeverAGuessedOne() {
        fun service(fields: String) = settings("""{"decider":{"configured":true,$fields}}""").helperService
        val known = mapOf(
            "jev" to "TypeSafe Jev", "workersai" to "Cloudflare Workers AI", "openrouter" to "OpenRouter", "gemini" to "Gemini",
            "openai" to "OpenAI", "codex" to "Codex", "xai" to "Grok (xAI)", "elevenlabs" to "ElevenLabs",
        )
        for ((id, name) in known) {
            assertEquals(name, service(""""provider":"$id"""")?.product, id)
            val images = settings("""{"imageGen":{"primary":{"provider":"$id","model":"one"}}}""")
            assertEquals(name, images.imagePrimary?.service?.product, id)
            assertEquals("one", images.imagePrimary?.model, id)
        }
        assertEquals(AiService.CUSTOM, service(""""provider":"custom""""))
        for (id in listOf("new-service", "cloudPlan", "CLOUD_PLAN", "other", "OpenAI")) {
            assertEquals(AiService.OTHER, service(""""provider":"$id""""), id)
        }
        assertNull(AiService.CUSTOM.product)
        assertNull(AiService.OTHER.product)
        assertNull(AiService.CLOUD_PLAN.product)
        for (id in listOf("null", "7", "true", "\" \"", "{}")) assertNull(service(""""provider":$id"""), id)
        assertEquals(AiService.CLOUD_PLAN, service(""""provider":"jev","included":true"""))
        assertEquals(AiService.JEV, service(""""provider":"jev","included":false"""))
        assertEquals(AiService.JEV, service(""""provider":"jev","included":null"""))
        assertNull(service(""""provider":"jev","included":"yes""""))
    }

    @Test
    fun anImageProviderShowsItsModelOnlyWhenTheModelCanNameNothingPrivate() {
        fun images(fields: String) = settings("""{"imageGen":{$fields}}""")
        val slot = """{"provider":"gemini","model":"gemini-2.5-flash-image"}"""
        val gemini = AiImageChoice(AiService.GEMINI, "gemini-2.5-flash-image")
        assertEquals(AiSettings(imagePrimary = gemini, imageFallback = gemini), images(""""primary":$slot,"fallback":$slot"""))
        assertEquals(AiSettings(imageFallback = AiImageChoice(null, null)), images(""""primary":null,"fallback":null"""))
        for (shape in listOf("7", "true", "\"openai\"", "[]", "{}", """{"model":"one"}""", """{"provider":7,"model":"one"}""")) {
            assertEquals(AiSettings(imagePrimary = gemini), images(""""primary":$slot,"fallback":$shape"""), shape)
            assertEquals(AiSettings(imageFallback = gemini), images(""""primary":$shape,"fallback":$slot"""), shape)
        }
        fun primary(provider: String, model: String) = images(""""primary":{"provider":"$provider","model":$model}""").imagePrimary
        assertEquals(AiImageChoice(AiService.CUSTOM, null), primary("custom", "\"studio-painter\""))
        assertEquals(AiImageChoice(AiService.OTHER, null), primary("new-service", "\"studio-painter\""))
        for (model in listOf("null", "7", "\"\"", "\"sk-ant-abcdefgh12345678\"", "\"https://gateway.example.com/v1\"")) {
            assertEquals(AiImageChoice(AiService.OPENAI, null), primary("openai", model), model)
        }
        for (model in listOf("google/gemini-2.5-flash-image", "grok-imagine-image-2.0", "black-forest-labs/flux-3-image")) {
            assertEquals(model, primary("openrouter", "\"$model\"")?.model)
        }
    }

    @Test
    fun theNumberOfImagesIsAWholeNumberAboveZero() {
        fun count(value: String) = settings("""{"imageGen":{"maxPerTurn":$value}}""").imagesPerTurn
        assertEquals(1, count("1"))
        assertEquals(10, count("10"))
        assertEquals(100, count("100"))
        for (value in listOf("0", "101", "-1", "1.5", "\"4\"", "true", "null", "1e300", "[]")) assertNull(count(value), value)
    }

    @Test
    fun imagesAreReadyWithTheBackupOnlyWhileTheBaseProviderHasNoKey() {
        fun state(fields: String) = settings("""{"imageGen":{$fields}}""").images
        fun ready(primary: String) = state(""""ready":true,"primary":$primary""")
        assertEquals(AiImagesState.READY, ready("""{"provider":"openai","configured":true}"""))
        assertEquals(AiImagesState.BACKUP_ONLY, ready("""{"provider":"openai","configured":false}"""))
        assertEquals(AiImagesState.BACKUP_ONLY, ready("""{"provider":"custom","model":"","configured":false}"""))
        assertEquals(AiImagesState.NOT_SET_UP, state(""""ready":false,"primary":{"provider":"openai","configured":false}"""))
        for (primary in listOf("null", "7", "[]", "{}", """{"configured":null}""", """{"configured":"false"}""", """{"configured":0}""")) {
            assertEquals(AiImagesState.READY, ready(primary), primary)
        }
        assertEquals(AiImagesState.READY, state(""""ready":true"""))
        assertNull(state(""""primary":{"provider":"openai","configured":false}"""))
    }

    @Test
    fun theDetailLevelShowsOnlyForAModelThatTakesOne() {
        fun detail(fields: String) = settings("""{"imageGen":{$fields}}""").imageDetail
        val detailed = """{"provider":"openai","model":"gpt-image-2.6-sunburst"}"""
        val plain = """{"provider":"openai","model":"gpt-image-2"}"""
        for ((wire, level) in listOf("low" to AiImageDetail.LOW, "medium" to AiImageDetail.MEDIUM, "high" to AiImageDetail.HIGH)) {
            assertEquals(level, detail(""""primary":$detailed,"fallback":null,"complexity":"$wire""""))
        }
        assertEquals(AiImageDetail.LOW, detail(""""primary":$plain,"fallback":$detailed,"complexity":"low""""))
        assertEquals(AiImageDetail.HIGH, detail(""""primary":$detailed"""))
        assertEquals(AiImageDetail.HIGH, detail(""""primary":$detailed,"complexity":null"""))
        for (level in listOf("7", "true", "\"\"", "\"extreme\"", "\"LOW\"", "{}", "[]")) {
            assertNull(detail(""""primary":$detailed,"complexity":$level"""), level)
        }
        assertNull(detail(""""primary":$plain,"fallback":null,"complexity":"low""""))
        assertNull(detail(""""complexity":"low""""))
        for (provider in listOf("codex", "openrouter", "custom", "new-service")) {
            assertNull(detail(""""primary":{"provider":"$provider","model":"gpt-image-2.6-sunburst"},"complexity":"low""""), provider)
        }
    }

    @Test
    fun theClientAsksForBothAnswers() = runTest {
        val client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "token")
        config = json(fixtureText("ai-settings-config"))
        instances = json(fixtureText("ai-settings-instances"))
        assertEquals(full, client.aiSettings())
        val asked = List(2) { server.takeRequest() }.map { "${it.method} ${it.path}" }
        assertEquals(setOf("GET /api/config", "GET /api/instances"), asked.toSet())
    }

    @Test
    fun oneFailedAnswerFailsTheLoadWithNoActionError() = runTest {
        val session = session()
        val good = json("""{"continueAfterLimit":{"enabled":true}}""")
        val bad = listOf(MockResponse().setResponseCode(500), MockResponse().setResponseCode(403), json("[]"), json("no"))
        for (answer in bad) {
            config = answer
            instances = good
            assertNull(session.loadAiSettings())
            config = good
            instances = answer
            assertNull(session.loadAiSettings())
        }
        instances = json("{}")
        assertEquals(AiSettings(continueAfterLimit = true), session.loadAiSettings())
        assertNull(session.actionError)
    }

    @Test
    fun aLateAnswerOfThePreviousComputerIsDropped() = runTest {
        val session = session()
        config = json(fixtureText("ai-settings-config"))
        instances = json(fixtureText("ai-settings-instances"))
        val asked = CountDownLatch(2)
        val release = CountDownLatch(1)
        beforeAnswer = {
            asked.countDown()
            release.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS)
        }
        val load = async(Dispatchers.IO) { session.loadAiSettings() }
        try {
            assertTrue(withContext(Dispatchers.IO) { asked.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS) })
            session.switchComputer("other")
            runCurrent()
            assertEquals("other", session.connection.value?.id)
        } finally {
            release.countDown()
        }
        assertNull(load.await())
    }

    @Test
    fun aRefusedTokenEndsTheSession() = runTest {
        val session = session()
        config = MockResponse().setResponseCode(401)
        instances = MockResponse().setResponseCode(401)
        assertNull(session.loadAiSettings())
        assertEquals(Session.Status.Unauthorized, session.status.value)
        assertFailsWith<APIError> {
            CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "token").aiSettings()
        }
    }

    private suspend fun TestScope.session(): Session {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        val other = connection.copy(id = "other", name = "Other")
        return Session(
            scope = backgroundScope,
            connectionStore = object : ConnectionStore {
                override suspend fun load(): Connection = connection
                override suspend fun save(connection: Connection) = Unit
                override suspend fun clear() = Unit
                override suspend fun loadRegistry() = ConnectionRegistryRestore(
                    ConnectionRegistry(listOf(connection, other), connection.id),
                    migratedLegacyConnection = false,
                )
            },
            tokenStore = object : TokenStore {
                override suspend fun save(connectionId: String, token: String) = Unit
                override suspend fun read(connectionId: String): TokenStore.ReadResult =
                    TokenStore.ReadResult.Found("device-token")
                override suspend fun remove(connectionId: String) = Unit
            },
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            eventsFn = { _, _, _ -> emptyFlow() },
            hydrateFn = { _, _ -> Fleet(emptyList(), emptyList()) },
        ).also { it.awaitRestored() }
    }
}

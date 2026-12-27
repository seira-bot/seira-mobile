package bot.seira.companion.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The port of `ios/Tests/CompanionCoreTests/BotModelChangeTests.swift`; both read `bot-model-changes.json`. */
class BotModelChangeTest {
    private val cases = CompanionJson.parseToJsonElement(fixtureText("bot-model-changes")).jsonObject
    private val instances: List<Instance> = CompanionJson.decodeFromJsonElement(cases.getValue("instances"))
    private lateinit var server: MockWebServer
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun rows(name: String): List<JsonObject> = cases.getValue(name).jsonArray.map { it.jsonObject }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.contentOrNull

    private fun chain(element: JsonElement): List<ModelSelection> = CompanionJson.decodeFromJsonElement(element)

    @Test
    fun aChangeSendsOnlyItsOwnField() = runBlocking {
        for (row in rows("requests")) {
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """{"bot":{"id":"bot-1","threadId":"t1","name":"Scout","title":"","description":"",
                        "notifications":true,"color":"green","unread":false,"createdAt":1.0,
                        "modelSelection":{"instanceId":"claude","model":"sonnet"},
                        "fallback":[{"instanceId":"codex","model":"gpt"}]}}""",
                ),
            )
            val change = row["backups"]?.let { BotModelChange.Backups(chain(it)) }
                ?: BotModelChange.KeepWarm(row.getValue("keepWarm").jsonPrimitive.booleanOrNull)
            val bot = client.changeBotModelSettings("bot-1", change)
            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            assertEquals("/api/bots/bot-1/model", request.path)
            assertEquals("Bearer paired-token", request.getHeader("Authorization"))
            assertEquals(row.getValue("body"), CompanionJson.parseToJsonElement(request.body.readUtf8()))
            assertEquals(listOf(ModelSelection("codex", "gpt")), BotModelSettings.backups(bot, canAdminister = true))
        }
    }

    @Test
    fun aBackupNeverCarriesAReasoningLevel() {
        val body = BotModelChange.Backups(listOf(ModelSelection("codex", "gpt", "high"))).body
        assertEquals(setOf("instanceId", "model"), (body.getValue("fallback") as JsonArray).single().jsonObject.keys)
    }

    @Test
    fun aRefusalSaysWhy() = runBlocking {
        for (row in rows("refusals")) {
            val body = row.getValue("body").jsonObject
            server.enqueue(MockResponse().setResponseCode(row.getValue("status").jsonPrimitive.int).setBody(body.toString()))
            val error = runCatching { client.changeBotModelSettings("bot-1", BotModelChange.KeepWarm(true)) }.exceptionOrNull()
            val expected = when (row.text("reason")) {
                "needsUpdate" -> BotModelRefusal.NeedsUpdate
                "forbidden" -> BotModelRefusal.Forbidden
                "server" -> BotModelRefusal.Server(body.text("error")!!)
                else -> BotModelRefusal.Failed
            }
            assertEquals(expected, BotModelSettings.refusal(error!!), row.toString())
        }
        assertEquals(BotModelRefusal.Failed, BotModelSettings.refusal(APIError.Transport("offline")))
    }

    @Test
    fun theOffersMatchTheDesktop() {
        for (row in rows("offers")) {
            val offers = BotModelSettings.offers(
                CompanionJson.decodeFromJsonElement(row.getValue("main")), chain(row.getValue("chain")), instances,
                CompanionJson.decodeFromJsonElement(row.getValue("config")),
            )
            val expected = row.getValue("offers").jsonArray.map { it.jsonObject }.map {
                Triple(
                    it.text("instanceId"), it.text("model"),
                    when (it.text("note")) {
                        "sameAccount" -> BackupNote.SAME_ACCOUNT
                        "otherSignIn" -> BackupNote.OTHER_SIGN_IN
                        else -> null
                    },
                )
            }
            assertEquals(expected, offers.map { Triple(it.instance.instanceId, it.model, it.note) }, row.text("name"))
        }
    }

    @Test
    fun aBackupOffersTheModelsThatNothingElseUses() {
        for (row in rows("models")) {
            val models = BotModelSettings.models(
                row.getValue("index").jsonPrimitive.int, CompanionJson.decodeFromJsonElement(row.getValue("main")),
                chain(row.getValue("chain")), instances,
            )
            assertEquals(row.getValue("models").jsonArray.map { it.jsonPrimitive.content }, models.map { it.id }, row.text("name"))
        }
        assertEquals(emptyList(), BotModelSettings.models(1, ModelSelection("claude", "sonnet"), emptyList(), instances))
    }

    @Test
    fun aBackupMovesOnePlaceAndStopsAtTheEnds() {
        val chain = listOf(ModelSelection("a", "1"), ModelSelection("b", "2"), ModelSelection("c", "3"))
        assertEquals(listOf("b", "a", "c"), BotModelSettings.moved(chain, 1, -1).map { it.instanceId })
        assertEquals(listOf("a", "c", "b"), BotModelSettings.moved(chain, 1, 1).map { it.instanceId })
        assertEquals(chain, BotModelSettings.moved(chain, 0, -1))
        assertEquals(chain, BotModelSettings.moved(chain, 2, 1))
        assertEquals(chain, BotModelSettings.moved(chain, 3, -1))
    }

    @Test
    fun anUnknownRotationShapeKeepsTheConfig() {
        for (shape in listOf(JsonNull.toString(), "true", "[]", """{"enabled":"true","accepted":"1"}""")) {
            val config: ConfigStatus = CompanionJson.decodeFromString("""{"phoneWorksOn":true,"accountRotation":$shape}""")
            assertEquals(true, config.phoneWorksOn)
            val offers = BotModelSettings.offers(ModelSelection("claude", "sonnet"), emptyList(), instances, config)
            assertEquals(BackupNote.OTHER_SIGN_IN, offers.first { it.instance.instanceId == "claude-2" }.note, shape)
        }
    }
}

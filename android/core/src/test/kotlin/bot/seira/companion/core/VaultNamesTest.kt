package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class VaultNamesTest {
    private val server = MockWebServer()
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private fun names(body: String) = VaultNames.of(CompanionJson.parseToJsonElement(body).jsonObject)

    private fun login(bots: VaultBots) = VaultNames(listOf(VaultLogin("a.example", false, bots)), emptyList(), false, false)

    @Test
    fun aFullAnswerKeepsTheOrderOfTheComputer() {
        val expected = VaultNames(
            logins = listOf(
                VaultLogin("github.com", true, VaultBots.All),
                VaultLogin("shop.example", false, VaultBots.Only(listOf("bot_builder", "bot_scout"))),
                VaultLogin("mail.example", false, VaultBots.Only(emptyList())),
            ),
            secrets = listOf(
                VaultSecret("DEPLOY_TOKEN", VaultBots.Only(listOf("bot_builder"))),
                VaultSecret("MAPS_KEY", VaultBots.All),
            ),
            onePassword = true,
            bitwarden = false,
        )
        assertEquals(expected, VaultNames.of(decodeFixture<JsonObject>("vault")))
    }

    @Test
    fun anEmptyVaultIsAnAnswer() {
        val empty = VaultNames(emptyList(), emptyList(), onePassword = false, bitwarden = false)
        assertEquals(empty, names("""{"logins":[],"secrets":[],"onePassword":{"connected":false}}"""))
        assertEquals(empty, names("""{"logins":[],"secrets":[]}"""))
    }

    @Test
    fun fieldsThatThisAppDoesNotKnowAreIgnored() {
        val answer = names(
            """{"logins":[{"id":"l1","site":"a.example","username":"ada@a.example","hasTotp":false,"source":"new","bots":"all"}],
                "secrets":[],"onePassword":{"connected":true,"account":"ada@a.example","error":"no"},
                "bitwarden":{"connected":true,"server":"https://b.example"},"later":7}""",
        )
        assertEquals(login(VaultBots.All).copy(onePassword = true, bitwarden = true), answer)
        assertEquals(false, "ada" in answer.toString())
    }

    @Test
    fun aShapeOfBotsThatThisAppDoesNotKnowIsNoClaim() {
        for (bots in listOf("null", "true", "7", "{}", "\"some\"", "[7]", "[\"b\",null]", "[\"\"]")) {
            assertEquals(login(VaultBots.Unknown), names("""{"logins":[{"site":"a.example","bots":$bots}],"secrets":[]}"""), bots)
        }
        assertEquals(login(VaultBots.Unknown), names("""{"logins":[{"site":"a.example"}],"secrets":[]}"""))
    }

    @Test
    fun onlyTrueIsATwoFactorKeyOrAConnection() {
        for (value in listOf("null", "\"true\"", "1", "{}", "false")) {
            val body = """{"logins":[{"site":"a.example","hasTotp":$value,"bots":"all"}],"secrets":[],
                "onePassword":{"connected":$value},"bitwarden":$value}"""
            assertEquals(login(VaultBots.All), names(body), value)
        }
    }

    @Test
    fun anEntryWithoutANameIsLeftOutAndIsNoEmptyVault() {
        for (name in listOf("null", "7", "\"\"", "\" \"", "{}")) {
            val unread = """{"site":$name,"bots":"all"},4"""
            assertEquals(
                login(VaultBots.All),
                names("""{"logins":[$unread,{"site":"a.example","bots":"all"}],"secrets":[{"name":$name,"bots":"all"}]}"""),
                name,
            )
            assertNull(names("""{"logins":[$unread],"secrets":[]}"""), name)
            assertNull(names("""{"logins":[],"secrets":[{"name":$name,"bots":"all"}]}"""), name)
        }
    }

    @Test
    fun anAnswerWithoutBothListsIsNotRead() {
        for (body in listOf("{}", """{"logins":[]}""", """{"secrets":[]}""", """{"logins":{},"secrets":[]}""", """{"logins":[],"secrets":null}""")) {
            assertNull(names(body), body)
        }
    }

    @Test
    fun readsTheComputersAnswer() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"logins":[{"site":"a.example","bots":"all"}],"secrets":[]}"""))
        assertEquals(login(VaultBots.All), client.vaultNames())
        val request = server.takeRequest()
        assertEquals("GET /api/vault", "${request.method} ${request.path}")
    }

    @Test
    fun tellsAnOlderComputerFromAFailure() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        assertNull(client.vaultNames())
        for (code in listOf(403, 500)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"no"}"""))
            assertFailsWith<APIError.Status>("$code") { client.vaultNames() }
        }
    }
}

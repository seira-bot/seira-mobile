package bot.seira.companion.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class OverviewClientTest {
    private lateinit var server: MockWebServer
    private lateinit var connection: Connection
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        connection = requireNotNull(Connection.parse(server.url("/").toString()))
        client = CompanionClient(connection, "paired-token")
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun fetchesABotOverview() = runBlocking {
        server.enqueue(json(fixtureText("bot-overview")))

        val overview = client.overview("bot-1")

        assertEquals("Kiwi", overview.who.name)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/bots/bot-1/overview", request.path)
        assertEquals("Bearer paired-token", request.getHeader("Authorization"))
    }

    @Test
    fun readsSetupStepsAndDropsAMalformedOne() = runBlocking {
        server.enqueue(json("""{"who":{"name":"Kiwi","title":"Tracker","blurb":"Files bugs.","soulLead":"File bugs."},"does":[],"reaches":[],"wont":[],"recent":[],"setup":[{"id":"identity","label":"Give it a name and a role","done":true,"section":"identity"},{"id":"folder","label":"Choose a working folder","done":false},{"id":"schedule","label":"Add a schedule","done":false,"section":"routines"},{"label":"no id"}]}"""))

        val overview = client.overview("bot-1")

        assertEquals(listOf("identity", "folder", "schedule"), overview.setup.map { it.id })
        assertEquals(listOf(true, false, false), overview.setup.map { it.done })
        assertEquals(listOf("identity", null, "routines"), overview.setup.map { it.section })
    }

    @Test
    fun anOverviewWithoutSetupHasNoSteps() = runBlocking {
        server.enqueue(json(fixtureText("bot-overview")))

        assertEquals(emptyList(), client.overview("bot-1").setup)
    }

    @Test
    fun fetchesTheSystemPromptPreview() = runBlocking {
        server.enqueue(json("""{"sections":[{"id":"soul","label":"Standing instructions","text":"File bugs.","bytes":10},{"id":"skills","label":"Skills","text":"None."},{"label":"no id"}],"totalBytes":1234,"approxTokens":309,"note":"Tools are not shown."}"""))

        val preview = client.systemPrompt("bot-1")

        assertEquals(listOf("soul", "skills"), preview.sections.map { it.id })
        assertEquals(listOf(10L, 0L), preview.sections.map { it.bytes })
        assertEquals(1234L, preview.totalBytes)
        assertEquals(309L, preview.approxTokens)
        assertEquals("Tools are not shown.", preview.note)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/bots/bot-1/system-prompt", request.path)
    }

    @Test
    fun fetchesTheHistoryAndDropsAMalformedRow() = runBlocking {
        server.enqueue(json("""{"rows":[{"id":"h1","at":1788600000000,"actor":"you","via":"desktop","field":"soul","summary":"soul: 0 → 29 bytes","canRestore":true},{"id":"h2","at":1788600100000,"actor":"Kiwi","via":"tool","field":"title","summary":"title changed"},{"summary":"no id"}],"revision":"rev-7"}"""))

        val history = client.history("bot-1")

        assertEquals(listOf("h1", "h2"), history.rows.map { it.id })
        assertEquals(true, history.rows.first().canRestore)
        assertEquals(null, history.rows.last().canRestore)
        assertEquals("rev-7", history.revision)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/bots/bot-1/history?limit=100", request.path)
    }

    @Test
    fun rollsBackOneInstructionsChange() = runBlocking {
        val bot = CompanionJson.parseToJsonElement(fixtureText("bot-avatar-profile"))
            .jsonObject.getValue("bots").jsonArray.first()
        server.enqueue(json("""{"bot":$bot}"""))

        val restored = client.rollbackHistory("bot-1", "h1", "rev-7")

        assertEquals("avatar-bot", restored.id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/bots/bot-1/history/rollback", request.path)
        assertEquals("""{"id":"h1","expectedRevision":"rev-7"}""", request.body.readUtf8())
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}

package bot.seira.companion.core

import kotlinx.coroutines.runBlocking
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
        server.enqueue(json("""{"sections":[{"id":"soul","label":"Standing instructions","text":"File bugs.","bytes":10},{"label":"no id"}],"totalBytes":1234,"approxTokens":309,"note":"Tools are not shown."}"""))

        val preview = client.systemPrompt("bot-1")

        assertEquals(listOf("soul"), preview.sections.map { it.id })
        assertEquals(10L, preview.sections.single().bytes)
        assertEquals(1234L, preview.totalBytes)
        assertEquals(309L, preview.approxTokens)
        assertEquals("Tools are not shown.", preview.note)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/bots/bot-1/system-prompt", request.path)
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}

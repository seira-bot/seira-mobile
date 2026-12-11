package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class PauseClientTest {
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

    private fun json(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun readsWhoIsPaused() = runBlocking {
        server.enqueue(json("""{"bots":["b1"],"departments":["Sales"],"heldBots":["b1","b2"]}"""))

        val state = client.pauseState()

        assertTrue(state.pausedHere("b1"))
        assertFalse(state.pausedHere("b2"))
        assertTrue(state.held("b2"))
        assertFalse(state.everyBotPaused)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/paused", request.path)
    }

    @Test
    fun pausesOneBot() = runBlocking {
        server.enqueue(json("""{"bots":["b1"],"departments":[],"heldBots":["b1"],"stopped":1}"""))

        val state = client.setPaused("b1", paused = true)

        assertTrue(state.pausedHere("b1"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/paused", request.path)
        assertEquals("""{"kind":"bot","id":"b1","paused":true}""", request.body.readUtf8())
    }

    @Test
    fun resumesEveryBot() = runBlocking {
        server.enqueue(json("""{"bots":[],"departments":[],"heldBots":[],"stopped":0}"""))

        val state = client.setPaused(null, paused = false)

        assertFalse(state.everyBotPaused)
        assertEquals("""{"kind":"all","paused":false}""", server.takeRequest().body.readUtf8())
    }

    @Test
    fun deletesThreadsInOneRequestAndReadsWhatWasKept() = runBlocking {
        server.enqueue(
            json(
                """{"deleted":["t1","t2"],"refused":[{"threadId":"t3","reason":"busy"},{"threadId":"t4","reason":"not-found"}],
                "bot":{"id":"b1","threadId":"t9","name":"Scout","title":"","description":"","notifications":true,
                "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}}}""",
            ),
        )

        val answer = client.deleteTasks("b1", listOf("t1", "t2", "t3", "t4"))

        assertEquals(listOf("t1", "t2"), answer.deleted)
        assertEquals(listOf("busy", "not-found"), answer.refused.map { it.reason })
        assertEquals("t9", answer.bot?.threadId)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/bots/b1/tasks/delete", request.path)
        assertEquals("""{"threadIds":["t1","t2","t3","t4"]}""", request.body.readUtf8())
    }

    @Test
    fun duplicateKeepsRestrictionsInTheCreateRequestAndPatchesTheProfile() = runBlocking {
        val copy = """{"bot":{"id":"b2","threadId":"t2","name":"Scout copy","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}}}"""
        server.enqueue(json(copy))
        server.enqueue(json(copy))
        val source = CompanionJson.decodeFromString<Bot>(
            """{"id":"b1","threadId":"t1","name":"Scout","title":"Lead","description":"d","notifications":false,
            "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"},
            "visibility":{"people":["a"]},"toolScope":["read"],"helperModel":false,"soul":"Be brief.","avatarCrop":"circle"}""",
        )

        val made = client.duplicateBot(source)

        assertEquals("b2", made.id)
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("/api/bots", create.path)
        assertEquals(
            """{"visibility":{"people":["a"]},"settings":{"toolScope":["read"],"helperModel":false}}""",
            create.body.readUtf8(),
        )
        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("/api/bots/b2", patch.path)
        val profile = CompanionJson.parseToJsonElement(patch.body.readUtf8()).toString()
        assertTrue(profile.contains(""""name":"Scout copy""""))
        assertTrue(profile.contains(""""soul":"Be brief.""""))
        assertTrue(profile.contains(""""avatarCrop":"circle""""))
        assertTrue(profile.contains(""""modelSelection":{"instanceId":"codex","model":"m"}"""))
    }

    @Test
    fun anOpenBotMakesAPlainCopy() {
        val open = CompanionJson.decodeFromString<Bot>(
            """{"id":"b1","threadId":"t1","name":"Scout","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"},
            "visibility":"everyone","helperModel":true}""",
        )
        assertEquals("{}", BotCopy.createRequest(open).toString())
    }
}

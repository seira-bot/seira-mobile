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
    fun readsThePauseStateOfDepartmentsOnThePhoneRoute() = runBlocking {
        server.enqueue(json("""{"departments":["Sales"],"bots":[],"heldBots":["b1"],"all":false}"""))

        val state = client.departmentPauseState()

        assertEquals(listOf("Sales"), state.departments)
        assertFalse(state.everyBotPaused)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/sidebar-sections/paused", request.path)
        assertEquals("1", request.getHeader("x-seira-companion"))
    }

    @Test
    fun pausesOneDepartmentInOneRequest() = runBlocking {
        server.enqueue(json("""{"departments":["R+D & Ops"],"bots":[],"heldBots":["b1"],"all":false,"stopped":2,"mayStillRun":1}"""))

        val state = client.setDepartmentPaused("R+D & Ops", paused = true)

        assertEquals(1, state.mayStillRun)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/sidebar-sections/paused", request.path)
        assertEquals("1", request.getHeader("x-seira-companion"))
        assertEquals("""{"name":"R+D & Ops","paused":true}""", request.body.readUtf8())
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
}

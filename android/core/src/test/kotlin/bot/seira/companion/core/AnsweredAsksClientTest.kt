package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

/** Shapes follow the server's answered asks contract; they are written by hand, not captured. */
class AnsweredAsksClientTest {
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

    private fun fixture(name: String, code: Int = 200) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(requireNotNull(javaClass.getResource("/$name.json")).readText())

    @Test
    fun readsAnswersInTheServersOrder() = runBlocking {
        server.enqueue(fixture("needs-you-answered"))

        val items = client.answeredAsks()

        assertEquals(listOf("m_3", "m_2", "m_1"), items.map { it.id })
        assertEquals("Bash", items[0].tool)
        assertEquals("deny", items[0].answer)
        assertNull(items[0].answeredBy?.name)
        assertEquals("CSV", items[1].text)
        assertEquals("Atlas", items[1].answeredBy?.name)
        assertEquals("/api/needs-you/answered", server.takeRequest().path)
    }

    @Test
    fun readsAnEmptyList() = runBlocking {
        server.enqueue(fixture("needs-you-answered-empty"))

        assertEquals(emptyList(), client.answeredAsks())
    }

    @Test
    fun aComputerWithoutTheRouteKeepsItsStatus(): Unit = runBlocking {
        server.enqueue(fixture("needs-you-answered-no-route", 404))

        val error = assertFailsWith<APIError.Status> { client.answeredAsks() }

        assertEquals(404, error.code)
    }
}

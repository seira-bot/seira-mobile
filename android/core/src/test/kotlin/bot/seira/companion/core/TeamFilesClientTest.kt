package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

/** Shapes follow the server's team files contract; they are written by hand, not captured. */
class TeamFilesClientTest {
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

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun readsAFolderAndPutsFoldersFirst() = runBlocking {
        server.enqueue(
            json(
                """{"path":"reports","used":10,"cap":100,"uploadMax":50,"admin":false,"entries":[
                {"name":"b.txt","path":"reports/b.txt","kind":"file","size":10,"modifiedAt":5,"canDelete":false,"mine":false,
                 "last":{"at":5,"action":"added","person":"Ada"}},
                {"name":"old","path":"reports/old","kind":"folder","size":0,"modifiedAt":1,"canDelete":false,"mine":false}]}""",
            ),
        )

        val listing = client.teamFiles("reports")

        assertEquals(listOf("old", "b.txt"), TeamFilesRules.sorted(listing.entries).map { it.name })
        assertEquals("/api/team-files?path=reports", server.takeRequest().path)
        assertEquals("", TeamFilesRules.parent("reports"))
        assertEquals("a/b", TeamFilesRules.parent("a/b/c"))
    }

    @Test
    fun aRefusalKeepsItsStatus(): Unit = runBlocking {
        server.enqueue(json("""{"error":"no","code":"forbidden"}""", 403))

        val error = assertFailsWith<APIError.Status> { client.teamFiles("") }

        assertEquals(403, error.code)
    }

    @Test
    fun onlyATeamCloudNamesATeam() = runBlocking {
        server.enqueue(json("""{"team":{"id":"t1","name":"Studio"}}"""))
        server.enqueue(json("{}"))

        assertNotNull(client.config().team)
        assertNull(client.config().team)
    }
}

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

class PublishedAppsClientTest {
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
    fun readsTheAppsAndDropsAMalformedOne() = runBlocking {
        server.enqueue(
            json(
                """{"apps":[
                {"id":"page-1","source":"page","title":"Menu","url":"https://abc.seira.page/","bot":{"id":"b1","name":"Mira"},
                 "threadId":"t1","publishedAt":1700000000000,"access":"link","canDelete":true},
                {"source":"netlify","title":"No id"},
                {"id":"inc-1","source":"included","title":"Shop","url":"","bot":{"id":"","name":""},"publishedAt":5,
                 "access":"unknown","status":"not_live","canDelete":false}
                ],"included":{"used":1,"max":3}}""",
            ),
        )

        val list = client.publishedApps()

        assertEquals(listOf("page-1", "inc-1"), list.apps.map { it.id })
        assertEquals("Mira", list.apps[0].bot.name)
        assertEquals("not_live", list.apps[1].status)
        assertEquals(PublishedAppsIncluded(1, 3), list.included)
        assertEquals("/api/published-apps", server.takeRequest().path)
    }

    @Test
    fun aListWithoutIncludedHostingHasNoCount() = runBlocking {
        server.enqueue(json("""{"apps":[]}"""))
        assertNull(client.publishedApps().included)
    }

    @Test
    fun deletesOneApp() = runBlocking {
        server.enqueue(json("""{"ok":true}"""))

        assertEquals(PublishedAppDeleteResult.Deleted, client.deletePublishedApp("page-1"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/published-apps/delete", request.path)
        assertEquals("""{"id":"page-1"}""", request.body.readUtf8())
    }

    @Test
    fun anAppAlreadyGoneCountsAsDeleted() = runBlocking {
        server.enqueue(json("""{"error":"No such published app.","code":"gone"}""", code = 404))
        assertEquals(PublishedAppDeleteResult.Deleted, client.deletePublishedApp("page-1"))
    }

    @Test
    fun aRefusalKeepsItsReasonAndWhereToManageIt() = runBlocking {
        server.enqueue(json("""{"error":"No token.","code":"no_token","manageUrl":"https://app.netlify.com/projects/x"}""", code = 409))
        assertEquals(
            PublishedAppDeleteResult.Refused(PublishedAppDeleteRefusal.NO_TOKEN, "https://app.netlify.com/projects/x"),
            client.deletePublishedApp("netlify-1"),
        )
        server.enqueue(json("""{"error":"boom"}""", code = 500))
        assertEquals(PublishedAppDeleteResult.Refused(PublishedAppDeleteRefusal.FAILED), client.deletePublishedApp("netlify-1"))
    }

    @Test
    fun anUnpairedPhoneStillGetsTheUsualError() {
        server.enqueue(json("""{"error":"Not paired."}""", code = 401))
        val error = assertFailsWith<APIError.Status> { runBlocking { client.deletePublishedApp("page-1") } }
        assertEquals(401, error.code)
    }
}

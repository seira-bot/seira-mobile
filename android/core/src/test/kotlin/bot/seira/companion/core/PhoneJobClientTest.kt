package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

/** The phone protocol on the wire, as `packages/phone-protocol` of the server reads it. */
class PhoneJobClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private fun answer(body: String) =
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body))

    private fun assertSent(method: String, path: String, body: String) {
        val request = server.takeRequest()
        assertEquals("$method $path", "${request.method} ${request.path}")
        assertEquals(body, request.body.readUtf8())
    }

    @Test
    fun registersOnlyTheAllowedApps() = runBlocking {
        answer("{}")

        client.registerPhone(
            PhoneRegistration("install-1", "Pixel", "android", "1.2.3", "Asia/Jakarta", mapOf("calendar" to "full")),
        )

        assertSent(
            "PUT",
            "/api/phones/self",
            """{"installId":"install-1","name":"Pixel","platform":"android","appVersion":"1.2.3",""" +
                """"timeZone":"Asia/Jakarta","capabilities":{"calendar":"full"}}""",
        )
    }

    @Test
    fun takesAJobAndAnswersIt() = runBlocking {
        answer("""{"job":{"id":"job/1","tool":"PHONE_GET_EVENT","arguments":{"id":"42"},"later":1}}""")
        answer("""{"active":true}""")
        answer("{}")
        answer("{}")

        val job = requireNotNull(client.nextPhoneJob())
        assertEquals("PHONE_GET_EVENT", job.tool)
        assertEquals(JsonPrimitive("42"), job.arguments["id"])
        assertTrue(client.leasePhoneJob(job.id))
        client.completePhoneJob(job.id, PhoneJobOutcome.Ok(buildJsonObject { put("deleted", "42") }))
        client.completePhoneJob(job.id, PhoneJobOutcome.Failed("No.", PhoneJobCode.NOT_FOUND))

        assertSent("GET", "/api/phones/self/jobs", "")
        assertEquals("/api/phones/self/jobs/job%2F1/lease", server.takeRequest().path)
        assertSent("POST", "/api/phones/self/jobs/job%2F1/result", """{"ok":true,"result":{"deleted":"42"}}""")
        assertSent("POST", "/api/phones/self/jobs/job%2F1/result", """{"ok":false,"error":"No.","code":"not_found"}""")
    }

    @Test
    fun anEmptyPollHasNoJob() = runBlocking {
        answer("""{"job":null}""")
        assertNull(client.nextPhoneJob())
    }
}

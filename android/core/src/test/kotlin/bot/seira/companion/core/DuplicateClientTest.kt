package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class DuplicateClientTest {
    @Test
    fun sendsOnlyTheRetryKeyAndReadsTheCopy() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json").setBody(
                    """{"bot":{"id":"copy","threadId":"t2","name":"Scout 2","title":"","description":"","notifications":true,
                        "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}}}""",
                ),
            )
            val client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")

            val copy = client.duplicateBot("b1", "0123456789abcdef")

            assertEquals("copy", copy.id)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/bots/b1/duplicate", request.path)
            assertEquals("""{"retryKey":"0123456789abcdef"}""", request.body.readUtf8())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun readsTheOfferFromTheFirstFrame() {
        val hello = CompanionJson.decodeFromString<StreamFrame>("""{"kind":"hello","cursor":"a:0","resumed":false,"botDuplicate":true}""")
        assertTrue((hello.frame as Frame.Hello).botDuplicate)
    }
}

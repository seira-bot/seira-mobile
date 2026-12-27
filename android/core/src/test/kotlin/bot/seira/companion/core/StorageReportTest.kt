package bot.seira.companion.core

import java.util.Locale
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

class StorageReportTest {
    private val server = MockWebServer()
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private fun report(body: String) = StorageReport.of(CompanionJson.parseToJsonElement(body).jsonObject)

    private fun size(bytes: Long, locale: Locale = Locale.ENGLISH) = StorageReport.size(bytes, locale)

    @Test
    fun aFullAnswerKeepsTheOrderOfTheComputer() {
        val expected = StorageReport(
            bots = listOf(BotSpace("Builder", 3_327_341_363), BotSpace("Seira", 1_069_056), BotSpace("Scout", 0)),
            updates = 241_172_480,
            temporary = 0,
        )
        assertEquals(expected, StorageReport.of(decodeFixture<JsonObject>("storage")))
    }

    @Test
    fun aComputerWithNoBotsStillHasTheOtherSizes() {
        assertEquals(StorageReport(emptyList(), 0, 5), report("""{"bots":[],"updaterBytes":0,"tmpBytes":5}"""))
    }

    @Test
    fun anUnknownShapeHidesOnlyItsOwnRow() {
        for (shape in listOf("null", "true", "\"7\"", "[7]", "{}", "-1", "1.5", "1e300")) {
            val bots = """[{"name":"Ada","totalBytes":$shape},{"name":"Bob","totalBytes":7}]"""
            val answer = report("""{"bots":$bots,"updaterBytes":$shape,"tmpBytes":9}""")
            assertEquals(StorageReport(listOf(BotSpace("Bob", 7)), null, 9), answer, shape)
        }
        for (name in listOf("null", "7", "\"\"", "\" \"", "{}")) {
            assertEquals(StorageReport(emptyList(), null, 9), report("""{"bots":[{"name":$name,"totalBytes":7},4],"tmpBytes":9}"""), name)
        }
    }

    @Test
    fun anAnswerWithNothingToShowIsNoReport() {
        for (body in listOf("{}", """{"bots":[]}""", """{"bots":{},"tmpBytes":9}""", """{"bots":null,"tmpBytes":9}""", """{"bots":["x"]}""")) {
            assertNull(report(body), body)
        }
    }

    @Test
    fun theSizeHasTheTextOfTheDesktop() {
        val sizes = mapOf(
            0L to "0 B", 1L to "1 B", 1023L to "1,023 B", 1024L to "1 KB", 1536L to "1.5 KB", 10_188L to "9.9 KB",
            10_240L to "10 KB", 10_752L to "11 KB", 1_069_056L to "1 MB", 241_172_480L to "230 MB", 3_327_341_363L to "3.1 GB",
            1_099_511_627_776L to "1 TB", 1_125_899_906_842_624L to "1,024 TB",
        )
        for ((bytes, text) in sizes) assertEquals(text, size(bytes))
        assertEquals("1,5 KB", size(1536, Locale.GERMANY))
    }

    @Test
    fun readsTheComputersAnswer() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"bots":[],"updaterBytes":1,"tmpBytes":2}"""))
        assertEquals(StorageReport(emptyList(), 1, 2), client.storageReport())
        val request = server.takeRequest()
        assertEquals("GET /api/storage", "${request.method} ${request.path}")
    }

    @Test
    fun tellsAnOlderComputerFromAFailure() = runBlocking<Unit> {
        for (code in listOf(403, 404)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("{}"))
            assertNull(client.storageReport(), "$code")
        }
        server.enqueue(MockResponse().setResponseCode(504).setBody("""{"error":"Seira did not respond"}"""))
        assertFailsWith<APIError.Status> { client.storageReport() }
    }
}

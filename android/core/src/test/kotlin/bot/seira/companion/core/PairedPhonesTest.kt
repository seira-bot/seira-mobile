package bot.seira.companion.core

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

class PairedPhonesTest {
    private val server = MockWebServer()
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private fun phones(body: String) = PairedPhones.of(CompanionJson.parseToJsonElement(body).jsonObject)

    private val one = PairedPhones(listOf(PairedPhone("A", 5, isThisPhone = true)), ways = null)

    @Test
    fun thisPhoneComesFirstAndTheWaysInAreRead() {
        val expected = PairedPhones(
            phones = listOf(
                PairedPhone("iPhone 17", 1_798_250_400_000, isThisPhone = true),
                PairedPhone("Pixel 10", 1_798_264_800_000, isThisPhone = false),
            ),
            ways = PhoneWaysIn(sameWifi = true, anywhere = false),
        )
        assertEquals(expected, PairedPhones.of(decodeFixture<JsonObject>("paired-phones")))
    }

    @Test
    fun aServerSendsNoWaysIn() {
        val expected = PairedPhones(listOf(PairedPhone("Pixel 10", 1_798_264_800_000, isThisPhone = true)), ways = null)
        assertEquals(expected, PairedPhones.of(decodeFixture<JsonObject>("paired-phones-self")))
    }

    @Test
    fun theOtherPhonesAreInTheOrderThatTheyWereSeen() {
        val body = """{"devices":[{"name":"old","lastSeenAt":1},{"name":"never"},{"name":"new","lastSeenAt":3},
            {"name":"also new","lastSeenAt":3},{"name":"me","lastSeenAt":2,"you":true}]}"""
        assertEquals(listOf("me", "new", "also new", "old", "never"), phones(body)?.phones?.map { it.name })
    }

    @Test
    fun fieldsThatThisAppDoesNotKnowAreIgnored() {
        val answer = phones(
            """{"devices":[{"id":"d1","name":"A","pairedAt":1,"lastSeenAt":5,"you":true,"address":"192.0.2.7"}],
                "ways":{"wifi":true,"anywhere":true,"cable":true},"later":7}""",
        )
        assertEquals(one.copy(ways = PhoneWaysIn(sameWifi = true, anywhere = true)), answer)
        assertEquals(false, "192.0.2.7" in answer.toString())
    }

    @Test
    fun aValueThatThisAppCannotReadIsNoClaim() {
        for (value in listOf("null", "\"5\"", "{}", "0", "-1", "1e300")) {
            assertEquals(
                PairedPhones(listOf(PairedPhone("A", null, isThisPhone = false)), PhoneWaysIn(null, anywhere = true)),
                phones("""{"devices":[{"name":"A","lastSeenAt":$value,"you":$value}],"ways":{"wifi":$value,"anywhere":true}}"""),
                value,
            )
        }
        for (ways in listOf("null", "[]", "{}", "true", """{"wifi":"on"}""")) {
            assertEquals(one, phones("""{"devices":[{"name":"A","lastSeenAt":5,"you":true}],"ways":$ways}"""), ways)
        }
    }

    @Test
    fun anEntryWithoutANameIsLeftOutAndNoPhoneIsNoAnswer() {
        for (name in listOf("null", "7", "\"\"", "\" \"", "{}")) {
            val unread = """{"name":$name,"lastSeenAt":9,"you":false},4"""
            assertEquals(one, phones("""{"devices":[$unread,{"name":"A","lastSeenAt":5,"you":true}]}"""), name)
            assertNull(phones("""{"devices":[$unread]}"""), name)
        }
        for (body in listOf("{}", """{"devices":[]}""", """{"devices":{}}""", """{"devices":null}""")) {
            assertNull(phones(body), body)
        }
    }

    @Test
    fun readsTheComputersAnswer() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"devices":[{"name":"A","lastSeenAt":5,"you":true}]}"""))
        assertEquals(one, client.pairedPhones())
        val request = server.takeRequest()
        assertEquals("GET /api/companion/devices", "${request.method} ${request.path}")
    }

    @Test
    fun tellsAnOlderComputerFromAFailure() = runBlocking<Unit> {
        for (code in listOf(403, 404)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"no"}"""))
            assertNull(client.pairedPhones(), "$code")
        }
        for (code in listOf(401, 500)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"no"}"""))
            assertFailsWith<APIError.Status>("$code") { client.pairedPhones() }
        }
    }
}

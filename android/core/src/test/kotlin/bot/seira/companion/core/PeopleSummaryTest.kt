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

class PeopleSummaryTest {
    private val server = MockWebServer()
    private lateinit var client: CompanionClient
    private val ada = PersonEntry("ada@example.com", PersonRole.Admin, 5, 1)
    private val one = PeopleSummary(PeopleState.Listed, listOf(ada), null)

    @BeforeTest
    fun setUp() {
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private fun people(body: String) = PeopleSummary.of(CompanionJson.parseToJsonElement(body).jsonObject)

    private fun body(entry: String = ADA, rest: String = "") = """{"state":"listed","people":[$entry]$rest}"""

    @Test
    fun aFullAnswerKeepsTheOrderOfTheComputer() {
        val expected = PeopleSummary(
            state = PeopleState.Listed,
            people = listOf(
                PersonEntry("ada@example.com", PersonRole.Admin, 1_798_264_800_000, 2),
                PersonEntry("@example.org", PersonRole.Member, null, 0),
                PersonEntry("bo@example.com", PersonRole.Member, null, 0),
                PersonEntry("cy@example.org", PersonRole.Member, 1_798_250_400_000, 1, via = "@example.org"),
            ),
            places = PeoplePlaces(used = 3, limit = 5),
        )
        val answer = PeopleSummary.of(decodeFixture<JsonObject>("people"))
        assertEquals(expected, answer)
        assertEquals(listOf(null, "example.org", null, null), answer?.people?.map { it.domain })
    }

    @Test
    fun everyStateIsReadAndAnotherIsNoAnswer() {
        val states = PeopleState.entries.associate { it.sent to it.isForOnePerson }
        val expected = mapOf(
            "listed" to false, "managedElsewhere" to false, "notShared" to true, "myCloud" to true, "teamCloud" to false,
        )
        assertEquals(expected, states)
        for (state in PeopleState.entries) {
            assertEquals(PeopleSummary(state, emptyList(), null), people("""{"state":"${state.sent}","people":[]}"""))
        }
        for (state in listOf("\"later\"", "\"Listed\"", "null", "7", "{}")) {
            assertNull(people("""{"state":$state,"people":[$ADA]}"""), state)
        }
        assertNull(people("""{"people":[$ADA]}"""))
    }

    @Test
    fun fieldsThatThisAppDoesNotKnowAreIgnored() {
        val entry = """{"entry":"ada@example.com","role":"admin","lastSeenAt":5,"devices":1,"sessionId":"s-secret","costUsd":7}"""
        val answer = people(body(entry, ""","places":{"used":1,"limit":2,"key":"s-secret"},"later":7"""))
        assertEquals(one.copy(places = PeoplePlaces(1, 2)), answer)
        assertEquals(false, "s-secret" in answer.toString())
    }

    @Test
    fun aValueThatThisAppCannotReadIsNoClaim() {
        val unread = one.copy(people = listOf(PersonEntry("ada@example.com", null, null, null)))
        for (value in listOf("null", "\"5\"", "{}", "-1", "1e300", "true")) {
            val entry = """{"entry":"ada@example.com","role":$value,"lastSeenAt":$value,"devices":$value}"""
            assertEquals(unread, people(body(entry)), value)
        }
        assertEquals(unread, people(body("""{"entry":"ada@example.com","role":"owner","devices":1.5}""")))
    }

    @Test
    fun onlyNullIsNoLimit() {
        assertEquals(PeoplePlaces(1, null), people(body(rest = ""","places":{"used":1,"limit":null}"""))?.places)
        assertEquals(PeoplePlaces(0, 0), people(body(rest = ""","places":{"used":0,"limit":0}"""))?.places)
        val unread = listOf(
            "null", "[]", "{}", """{"used":1}""", """{"limit":5}""", """{"used":null,"limit":5}""",
            """{"used":1,"limit":"5"}""", """{"used":1,"limit":-1}""", """{"used":1.5,"limit":5}""",
        )
        for (places in unread) assertEquals(one, people(body(rest = ""","places":$places""")), places)
    }

    @Test
    fun anEntryWithoutAnAddressIsLeftOutAndIsNoEmptyList() {
        for (entry in listOf("null", "7", "\"\"", "\" \"", "{}")) {
            val unread = """{"entry":$entry,"role":"admin"},4"""
            assertEquals(one, people(body("$unread,$ADA")), entry)
            assertNull(people(body(unread)), entry)
        }
        for (sent in listOf("null", "{}", "\"all\"")) assertNull(people("""{"state":"listed","people":$sent}"""), sent)
        assertNull(people("""{"state":"listed"}"""))
    }

    @Test
    fun readsTheComputersAnswer() = runBlocking {
        server.enqueue(MockResponse().setBody(body()))
        assertEquals(one, client.peopleSummary())
        val request = server.takeRequest()
        assertEquals("GET /api/people/summary", "${request.method} ${request.path}")
    }

    @Test
    fun tellsAnOlderComputerFromAFailure() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        assertNull(client.peopleSummary())
        for (code in listOf(401, 403, 500)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"no"}"""))
            assertFailsWith<APIError.Status>("$code") { client.peopleSummary() }
        }
    }

    private companion object {
        const val ADA = """{"entry":"ada@example.com","role":"admin","lastSeenAt":5,"devices":1}"""
    }
}

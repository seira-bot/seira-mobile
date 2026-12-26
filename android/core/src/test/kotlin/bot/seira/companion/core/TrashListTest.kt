package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class TrashListTest {
    private val server = MockWebServer()
    private lateinit var client: CompanionClient

    private val ofBot = TrashedThread(
        isGroup = false,
        ownerId = "12c49abf-db4f-4010-9365-801a1c40f84b",
        ownerName = "Scout",
        threadId = "23fc248b-76b9-4973-9b84-52cd65d2d199",
        title = "Trip to Bandung",
        purgeAt = 1_800_885_310_150.0,
    )
    private val ofGroup = TrashedThread(
        isGroup = true,
        ownerId = "aa577351-6200-4cf7-9813-2425402961ea",
        ownerName = "Launch",
        threadId = "8b8cc94a-c6da-4c73-a1bf-6e77298b42f4",
        title = "Launch plan",
        purgeAt = 1_800_885_310_123.0,
    )

    @BeforeTest
    fun setUp() {
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private fun trash(body: String) = TrashedThread.listOf(CompanionJson.parseToJsonElement(body).jsonObject)

    private fun row(
        kind: String = "\"bot\"",
        owner: String = "\"b1\"",
        name: String = "\"Ada\"",
        thread: String = "\"t1\"",
        title: String = "\"Trip\"",
        purgeAt: String = "9",
    ) = """{"kind":$kind,"ownerId":$owner,"ownerName":$name,"task":{"threadId":$thread,"title":$title},"purgeAt":$purgeAt}"""

    @Test
    fun aFullAnswerKeepsTheOrderOfTheComputer() {
        assertEquals(listOf(ofBot, ofGroup), TrashedThread.listOf(decodeFixture<JsonObject>("trash")))
    }

    @Test
    fun anEmptyTrashIsNotAnUnknownAnswer() {
        assertEquals(emptyList(), trash("""{"threads":[]}"""))
        for (body in listOf("{}", """{"threads":null}""", """{"threads":{}}""", """{"threads":[4,{}]}""")) {
            assertNull(trash(body), body)
        }
    }

    @Test
    fun aConversationWithoutATitleHasNone() {
        for (title in listOf("null", "\"\"", "\"  \"", "7")) {
            assertNull(requireNotNull(trash("""{"threads":[${row(title = title)}]}""")).single().title, title)
        }
    }

    @Test
    fun anUnreadableConversationIsLeftOut() {
        val unreadable = listOf(
            row(kind = "\"cloud\""), row(kind = "null"), row(owner = "\"../b1\""), row(owner = "\"\""), row(name = "null"),
            row(thread = "\"t/1\""), row(thread = "null"), row(purgeAt = "\"9\""), row(purgeAt = "null"), "[]",
        )
        for (bad in unreadable) {
            assertEquals(listOf("t2"), trash("""{"threads":[$bad,${row(thread = "\"t2\"")}]}""")?.map { it.threadId }, bad)
        }
    }

    @Test
    fun theDaysLeftAreRoundedUpAndNeverLessThanOne() {
        val day = 86_400_000L
        val thread = ofBot.copy(purgeAt = 30.0 * day)
        val days = mapOf(0L to 30, 1L to 30, day - 1 to 30, day to 29, 29 * day + 1 to 1, 30 * day to 1, 40 * day to 1)
        for ((now, left) in days) assertEquals(left, thread.daysLeft(now), "$now")
    }

    @Test
    fun tellsAnOlderComputerFromAFailure() = runBlocking<Unit> {
        server.enqueue(MockResponse().setBody("""{"threads":[]}"""))
        assertEquals(emptyList(), client.trash())
        assertEquals("GET /api/trash", server.takeRequest().let { "${it.method} ${it.path}" })
        for (code in listOf(403, 404)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("{}"))
            assertNull(client.trash(), "$code")
        }
        server.enqueue(MockResponse().setResponseCode(502).setBody("""{"error":"Seira did not respond"}"""))
        assertFailsWith<APIError.Status> { client.trash() }
    }

    @Test
    fun aRestoreGoesToItsOwnBotOrGroup() = runBlocking<Unit> {
        val bot = decodeFixture<Fleet>("bots-full").bots.first()
        server.enqueue(MockResponse().setBody("""{"bot":${CompanionJson.encodeToString(Bot.serializer(), bot)}}"""))
        assertEquals(bot.id, assertIs<Frame.Bot>(client.restore(ofBot)).bot.id)
        assertEquals(
            "POST /api/bots/${ofBot.ownerId}/tasks/${ofBot.threadId}/restore",
            server.takeRequest().let { "${it.method} ${it.path}" },
        )
        server.enqueue(MockResponse().setBody(GROUP))
        assertEquals("g1", assertIs<Frame.Room>(client.restore(ofGroup)).room.id)
        assertEquals(
            "POST /api/groups/${ofGroup.ownerId}/tasks/${ofGroup.threadId}/restore",
            server.takeRequest().let { "${it.method} ${it.path}" },
        )
    }

    private companion object {
        const val GROUP = """{"group":{"id":"g1","threadId":"t1","name":"Launch","memberIds":[],
            "defaultResponder":{"kind":"mentions"},"bulletin":"","unread":false,"createdAt":1}}"""
    }
}

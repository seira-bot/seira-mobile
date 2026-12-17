package bot.seira.companion.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionAllowCompactTest {
    private lateinit var server: MockWebServer
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "device-token")
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun contextAndFreshStartUseOnlyTheSelectedThread() = runBlocking {
        server.enqueue(reply("""{"threadId":"t2","breakdown":{"tokens":790,"window":1000,"autoCompact":true,"categories":[{"id":"free_space","kind":"free","tokens":160},{"id":"compact_buffer","kind":"buffer","tokens":50},{"id":"messages","kind":"used","tokens":590},{"id":"skills","kind":"used","tokens":10},{"id":"system_prompt","kind":"used","tokens":40},{"id":"system_tools","kind":"used","tokens":15},{"id":"custom_agents","kind":"used","tokens":20},{"id":"mcp_tools","kind":"used","tokens":5},{"id":"mcp_instructions","kind":"used","tokens":10},{"id":"memory_files","kind":"used","tokens":10},{"id":"unknown","kind":"used","tokens":90}],"messages":{"toolCalls":3,"toolResults":99,"attachments":4,"assistant":280,"user":204}}}"""))
        server.enqueue(reply("""{"threadId":"t2","breakdown":null}"""))
        server.enqueue(reply("""{"ok":true,"threadId":"t2","message":null}"""))
        val report = client.contextReport("b1", "t2")
        assertEquals(null, report.leafId)
        val breakdown = requireNotNull(report.breakdown)
        assertEquals(79, breakdown.percent)
        assertTrue(breakdown.autoCompact == true)
        assertEquals(ContextRowId.entries.toList(), breakdown.rows.map { it.id })
        assertEquals(listOf(40L, 10L, 30L, 30L, 102L, 488L, 90L, 50L, 160L), breakdown.rows.map { it.tokens })
        assertEquals(10.2, breakdown.rows[4].percent)
        assertEquals(null, client.contextReport("b1", "t2").breakdown)
        client.startFresh("b1", "t2", "m1")
        for (route in listOf("context", "context", "start-fresh")) {
            val request = server.takeRequest()
            assertEquals("POST /api/bots/b1/$route", "${request.method} ${request.path}")
            val body = if (route == "start-fresh") """{"threadId":"t2","leafId":"m1"}""" else """{"threadId":"t2"}"""
            assertEquals(body, request.body.readUtf8())
        }
    }

    @Test
    fun capturedContextSuppliesTheLeafForFreshStart() = runBlocking {
        server.enqueue(reply(fixtureText("context")))
        server.enqueue(MockResponse().setResponseCode(409))
        server.enqueue(reply(fixtureText("start-fresh")))
        val report = client.contextReport("b1", "fixture-thread-1")
        val leaf = requireNotNull(report.leafId)
        assertEquals("fixture-leaf-2", leaf)
        val breakdown = requireNotNull(report.breakdown)
        assertEquals(5, breakdown.percent)
        assertEquals(false, breakdown.autoCompact)
        assertEquals(listOf(150L, 350L, 9500L), breakdown.rows.map { it.tokens })
        val stale = kotlin.test.assertFailsWith<APIError.Status> {
            client.startFresh("b1", report.threadId, "old-leaf")
        }
        assertEquals(409, stale.code)
        assertEquals(2, server.requestCount)
        client.startFresh("b1", report.threadId, leaf)
        assertEquals(3, server.requestCount)
        server.takeRequest()
        server.takeRequest()
        val sent = CompanionJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(leaf, sent.getValue("leafId").jsonPrimitive.content)
        assertEquals(report.threadId, sent.getValue("threadId").jsonPrimitive.content)
    }

    @Test
    fun readingContextNeverFollowsARedirectOrRepeatsAnAction() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/api/bots/b1/start-fresh"))
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(reply("""{"ok":true,"threadId":"t2"}"""))
        kotlin.test.assertFailsWith<APIError> { client.contextReport("b1", "t2") }
        assertEquals(1, server.requestCount)
        kotlin.test.assertFailsWith<APIError> { client.startFresh("b1", "t2", "m1") }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aStaleConfirmationCannotReachTheComputer() = runBlocking {
        server.enqueue(reply("""{"ok":true,"threadId":"t2"}"""))
        kotlin.test.assertFailsWith<APIError> { client.startFresh("b1", "t2", "m1") { false } }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun contextRejectsAnotherThreadAndOlderHosts() = runBlocking {
        server.enqueue(reply("""{"threadId":"t2","breakdown":null}"""))
        server.enqueue(reply("""{"ok":true,"threadId":"t2","message":null}"""))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(409))
        kotlin.test.assertFailsWith<APIError> { client.contextReport("b1", "wrong") }
        kotlin.test.assertFailsWith<APIError> { client.startFresh("b1", "wrong", "m1") }
        kotlin.test.assertFailsWith<APIError> { client.contextReport("b1", "t2") }
        kotlin.test.assertFailsWith<APIError> { client.startFresh("b1", "t2", "m1") }
        assertEquals(4, server.requestCount)
    }

    @Test
    fun contextRowsNeverEstimateOrDoubleCountTokens() {
        val limited = CompanionJson.decodeFromString(ContextBreakdown.serializer(), """{"tokens":5,"window":100,"categories":[{"id":"messages","kind":"used","tokens":5}],"messages":{"toolCalls":2,"toolResults":99}}""")
        assertEquals(listOf(ContextRow(ContextRowId.TOOL_CALLS, 5, 5.0)), limited.rows)
        val empty = CompanionJson.decodeFromString(ContextBreakdown.serializer(), """{"tokens":0,"window":100,"categories":[{"id":"free_space","kind":"free","tokens":100}]}""")
        assertTrue(empty.rows.isEmpty())
        assertTrue(limited.copy(window = 0).rows.isEmpty())
    }

    @Test
    fun contextActionsFollowTheVisibleBranch() {
        val message = Message("m", Message.Role.BOT, Message.Kind.TEXT, 0.0)
        val divider = CompanionJson.decodeFromString(Message.serializer(), """{"id":"d","role":"bot","kind":"compaction","at":1,"compaction":{"summary":"","tokensBefore":0,"fresh":true}}""")
        val summary = divider.copy(compaction = Compaction("Summary", 7))
        fun state(vararg messages: Message, busy: Boolean = false) =
            ContextTarget.from("bot", "selected", busy, messages.toList())
        assertFalse(state().canStartFresh)
        assertFalse(state(message, busy = true).canStartFresh)
        assertFalse(state(message, divider).canStartFresh)
        assertFalse(state(message, summary).canCompact)
        assertTrue(state(message, summary).canStartFresh)
        assertTrue(state(divider, message).canCompact)
        assertTrue(state(message).canStartFresh)
        assertTrue(state(message).confirmsLeaf("m"))
        assertFalse(state(message).confirmsLeaf("other"))
        assertFalse(state(message).confirmsLeaf(null))
    }

    private fun card(allowSession: Boolean?, tool: String? = "Bash", answered: String? = null) = OptionCard(
        title = "Run a command?",
        subtitle = "git status",
        options = listOf("Allow once", "Deny", "Always allow"),
        requestId = "r1",
        tool = tool,
        answered = answered,
        allowSession = allowSession,
    )

    private fun reply(body: String = "{}") = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    @Test
    fun `respond puts always in the body only for an allow with always`() = runBlocking {
        repeat(3) { server.enqueue(reply()) }
        client.respond("t1", "r1", "allow", always = true)
        client.respond("t1", "r1", "allow")
        client.respond("t1", "r1", "deny", always = true)
        val sent = List(3) { CompanionJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject }
        assertEquals("true", sent[0].getValue("always").jsonPrimitive.content)
        assertEquals("allow", sent[0].getValue("behavior").jsonPrimitive.content)
        assertFalse(sent[1].containsKey("always"))
        assertFalse(sent[2].containsKey("always"))
    }

    @Test
    fun `a card decodes allowSession and the button needs advanced mode, a permission card and a pending request`() {
        val decoded = CompanionJson.decodeFromString(
            OptionCard.serializer(),
            """{"title":"t","subtitle":"s","options":["Allow once","Deny"],"requestId":"r","tool":"Bash","allowSession":true}""",
        )
        assertEquals(true, decoded.allowSession)
        assertTrue(decoded.offersSessionAllow(advancedMode = true))
        assertFalse(decoded.offersSessionAllow(advancedMode = false))
        assertFalse(card(allowSession = false).offersSessionAllow(advancedMode = true))
        assertFalse(card(allowSession = null).offersSessionAllow(advancedMode = true))
        assertFalse(card(allowSession = true, tool = null).offersSessionAllow(advancedMode = true))
        assertFalse(card(allowSession = true, answered = "allow").offersSessionAllow(advancedMode = true))
    }

    @Test
    fun `compact posts the thread and sends nothing else`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(202).setHeader("Content-Type", "application/json").setBody("""{"ok":true,"threadId":"t2"}"""))
        server.enqueue(reply())
        client.compact("b1", "t2")
        client.compact("b1")
        val first = server.takeRequest()
        assertEquals("POST /api/bots/b1/compact", "${first.method} ${first.path}")
        assertEquals("t2", CompanionJson.parseToJsonElement(first.body.readUtf8()).jsonObject.getValue("threadId").jsonPrimitive.content)
        val second = server.takeRequest()
        assertFalse(CompanionJson.parseToJsonElement(second.body.readUtf8().ifEmpty { "{}" }).jsonObject.containsKey("threadId"))
    }
}

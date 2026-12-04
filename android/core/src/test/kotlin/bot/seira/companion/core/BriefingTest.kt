package bot.seira.companion.core

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BriefingTest {
    private lateinit var server: MockWebServer
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        client = CompanionClient(connection, "paired-token")
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun readsTheDeckTheServerSends() = runBlocking {
        server.enqueue(json(fixtureText("briefing")))

        val view = requireNotNull(client.briefing())

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/briefing", request.path)
        assertEquals("Bearer paired-token", request.getHeader("Authorization"))
        assertEquals("2026-12-04", view.day)
        assertEquals(2, view.summary.size)
        assertEquals(listOf("card-email-1", "card-question-1", "card-suggestion-1", "card-future-1"), view.cards.map { it.id })
        assertEquals(1764813600000L, view.morningAt)
        assertEquals(3, view.rhythmDaysLeft)
        assertEquals(BriefingThread("bot-a", "thread-home"), view.home)
        assertTrue(view.cards[2].skipForgets)
        assertEquals("Draft a reply", view.cards[0].accept)
    }

    @Test
    fun aComputerWithoutTheDeckGivesNull() = runBlocking {
        server.enqueue(json("""{"error":"Not found"}""", 404))
        assertNull(client.briefing())
        server.enqueue(json("""{"error":"Forbidden"}""", 403))
        assertNull(client.briefing())
    }

    @Test
    fun aServerErrorIsNotReadAsNoDeck() = runBlocking {
        server.enqueue(json("""{"error":"boom"}""", 500))
        assertFailsWith<APIError.Status> { client.briefing() }
        Unit
    }

    @Test
    fun postsTheNamedActionForTheCard() = runBlocking {
        server.enqueue(json("""{"ok":true,"open":{"botId":"b","threadId":"t"},"view":{"day":"2026-12-04","cards":[]}}"""))

        val answer = client.briefingAction("card-email-1", BriefingAction.ACCEPT)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/briefing/cards/card-email-1", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("accept", body.getValue("action").jsonPrimitive.content)
        assertTrue(answer.ok)
        assertEquals(BriefingThread("b", "t"), answer.open)
        assertEquals(emptyList(), answer.view?.cards)
    }

    @Test
    fun sendsEachActionByItsWireName() = runBlocking {
        listOf(BriefingAction.SKIP to "skip", BriefingAction.LATER to "later", BriefingAction.UNDO to "undo").forEach { (action, wire) ->
            server.enqueue(json("""{"ok":true}"""))
            client.briefingAction("c1", action)
            val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals(wire, body.getValue("action").jsonPrimitive.content)
        }
    }

    @Test
    fun presencePingCarriesTheStateAndThePhoneSource() = runBlocking {
        server.enqueue(json("""{"ok":true}"""))
        client.presence(PresenceState.AWAY, "Asia/Jakarta", "id-ID")

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/presence/active", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("phone", body.getValue("source").jsonPrimitive.content)
        assertEquals("away", body.getValue("state").jsonPrimitive.content)
        assertEquals("Asia/Jakarta", body.getValue("timeZone").jsonPrimitive.content)
        assertEquals("id-ID", body.getValue("language").jsonPrimitive.content)
    }

    private val runtimeOne = Session.AccessBinding(Session.RuntimeBinding("c1", 1), 1)
    private val runtimeTwo = Session.AccessBinding(Session.RuntimeBinding("c1", 1), 2)

    @Test
    fun theReporterSendsActiveThenAwayAndSwallowsFailures() = runTest {
        val sent = mutableListOf<PresenceState>()
        val reporter = PresenceReporter({ runtimeOne }, { it == runtimeOne }) { state, _ -> sent += state }
        reporter.foreground(this)?.join()
        reporter.background(this)?.join()
        assertEquals(listOf(PresenceState.ACTIVE, PresenceState.AWAY), sent)

        PresenceReporter({ runtimeOne }, { true }) { _, _ -> throw java.io.IOException("offline") }
            .foreground(this)?.join()
    }

    @Test
    fun aPingQueuedForAnOldRuntimeIsNotSent() = runTest {
        var current = runtimeOne
        val sent = mutableListOf<Pair<PresenceState, Session.AccessBinding>>()
        val reporter = PresenceReporter({ current }, { it == current }) { state, bound -> sent += state to bound }

        val job = reporter.foreground(this)
        current = runtimeTwo
        job?.join()

        assertTrue(sent.isEmpty())
    }

    @Test
    fun aPingOlderThanTheLatestLifecycleStateIsNotSent() = runTest {
        val sent = mutableListOf<PresenceState>()
        val reporter = PresenceReporter({ runtimeOne }, { true }) { state, _ -> sent += state }

        val first = reporter.foreground(this)
        val second = reporter.background(this)
        first?.join()
        second?.join()

        assertEquals(listOf(PresenceState.AWAY), sent)
    }

    @Test
    fun noRuntimeQueuesNoPing() = runTest {
        val reporter = PresenceReporter({ null }, { true }) { _, _ -> throw AssertionError("sent") }
        assertNull(reporter.foreground(this))
    }

    @Test
    fun onlyAnActCardWithALabelRunsAnAction() {
        val view = CompanionJson.decodeFromString<BriefingView>(fixtureText("briefing"))
        assertEquals(BriefingPrimary.Accept("card-email-1"), BriefingRules.primary(view.cards[0]))
        assertEquals(
            BriefingPrimary.OpenChat(BriefingThread("bot-a", "thread-1")),
            BriefingRules.primary(view.cards[1]),
        )
        assertEquals(BriefingPrimary.Accept("card-suggestion-1"), BriefingRules.primary(view.cards[2]))
        assertEquals(
            BriefingPrimary.Nothing,
            BriefingRules.primary(view.cards[3]),
            "an unknown swipe kind never runs an action",
        )
    }

    @Test
    fun aQuestionCardNeverAccepts() {
        val card = BriefingCard(
            id = "q",
            kind = "question",
            swipe = "open",
            accept = "Yes",
            open = BriefingOpen(botId = "b", threadId = "t"),
        )
        assertFalse(card.runsAction)
        assertTrue(BriefingRules.primary(card) is BriefingPrimary.OpenChat)
    }

    @Test
    fun onlyHttpsPagesOpen() {
        assertEquals("https://example.com/a", BriefingOpen(url = "https://example.com/a").webUrl)
        assertNull(BriefingOpen(url = "http://example.com").webUrl)
        assertNull(BriefingOpen(url = "javascript:alert(1)").webUrl)
        assertNull(BriefingOpen(url = "intent://x#Intent;end").webUrl)
        assertNull(BriefingOpen(url = "https://").webUrl)
    }

    @Test
    fun theEntryShowsOnlyWithCards() {
        assertFalse(BriefingRules.showsEntry(null))
        assertFalse(BriefingRules.showsEntry(BriefingView()))
        assertTrue(BriefingRules.showsEntry(BriefingView(cards = listOf(BriefingCard(id = "a")))))
    }

    @Test
    fun theNotificationFiresOnlyForAFutureMorning() {
        assertEquals(2_000L, BriefingRules.notifyAt(BriefingView(morningAt = 2_000L), now = 1_000L))
        assertNull(BriefingRules.notifyAt(BriefingView(morningAt = 1_000L), now = 1_000L))
        assertNull(BriefingRules.notifyAt(BriefingView(morningAt = 500L), now = 1_000L))
        assertNull(BriefingRules.notifyAt(BriefingView(), now = 1_000L))
        assertNull(BriefingRules.notifyAt(null, now = 1_000L))
    }

    @Test
    fun removingACardKeepsTheRest() {
        val view = BriefingView(cards = listOf(BriefingCard(id = "a"), BriefingCard(id = "b")))
        assertEquals(listOf("b"), view.without("a").cards.map { it.id })
    }
}

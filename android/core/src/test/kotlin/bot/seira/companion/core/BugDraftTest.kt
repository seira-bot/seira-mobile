package bot.seira.companion.core

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy

class BugDraftTest {
    private val offer = BugOffer("draft_001", "member:7", "devs", "offer")
    private val path = "/api/bug-reports/drafts/draft_001"
    private val server = MockWebServer()
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()
    private val gate = Mutex()
    private lateinit var client: CompanionClient
    @Volatile private var config = """{"reader":"member:7"}"""
    @Volatile private var digest = "c".repeat(64)
    @Volatile private var current = true
    @Volatile private var response = "saved"
    @Volatile private var error = 0
    @Volatile private var disconnect = false
    @Volatile private var hold: String? = null
    private val started = CompletableDeferred<Unit>()
    private val release = CountDownLatch(1)

    private fun draft(state: String) =
        """{"id":"draft_001","from":"devs","state":"$state","title":"Example","description":"Example","diagnostics":"SYNTHETIC_MARKER","included":{"version":"2","platform":"test","activity":2},"direct":true,"formUrl":"","digest":"$digest"}"""

    @BeforeTest
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                if (request.path == hold) {
                    started.complete(Unit)
                    release.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS)
                }
                if (request.method == "POST" && disconnect) {
                    return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                }
                if (request.method == "POST" && error != 0) {
                    return MockResponse().setResponseCode(error).setHeader("Retry-After", "0")
                        .setBody("""{"error":"SYNTHETIC_MARKER"}""")
                }
                return when (request.path) {
                    "/api/config" -> MockResponse().setBody(config)
                    path -> MockResponse().setBody(draft("offer"))
                    "$path/send" -> MockResponse().setBody(draft(response))
                    "$path/dismiss" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        client = CompanionClient(Connection("fixture", "Fixture", "127.0.0.1", server.port), "device-token")
    }

    @AfterTest
    fun tearDown() {
        release.countDown()
        server.shutdown()
    }

    private fun card(value: BugOffer = offer) = BugReview(value, client, gate) { current }

    @Test
    fun onlyARefusalFromTheActiveComputerEndsAccess() = runBlocking<Unit> {
        var refused = 0
        val card = BugReview(offer, client, gate, { refused++ }) { current }
        val shown = preview(card)
        error = 401
        card.send(shown)
        assertEquals(1, refused)
        assertIs<BugReviewState.Hidden>(card.state.value)
    }

    private suspend fun preview(card: BugReview): BugReviewState.Preview {
        card.identify()
        card.review()
        return assertIs<BugReviewState.Preview>(card.state.value)
    }

    @Test
    fun onlyTheKnownReaderCanReviewANormalDraft() = runBlocking {
        for (unknown in listOf(offer.copy(reader = "other"), offer.copy(id = "../escape"), offer.copy(answer = true),
            offer.copy(from = "other"), offer.copy(state = "future"))) {
            val card = card(unknown)
            card.identify()
            card.review()
            assertIs<BugReviewState.Hidden>(card.state.value)
        }
        config = "{}"
        val old = card(offer.copy(reader = "user"))
        old.identify()
        old.review()
        assertIs<BugReviewState.Hidden>(old.state.value)
        assertTrue(requests.none { it.path != "/api/config" })
        val malformed = CompanionJson.decodeFromString<Message>(
            """{"id":"m","kind":"text","at":1,"role":"user","text":"fallback","bugOffer":{"for":3}}""",
        )
        assertEquals("fallback", malformed.text)
        assertNull(malformed.bugOffer)
    }

    @Test
    fun aChangedReaderOrDigestRequiresANewReview() = runBlocking {
        val card = card()
        val first = preview(card)
        digest = "e".repeat(64)
        card.send(first)
        assertIs<BugReviewState.Failed>(card.state.value)
        card.review()
        val second = assertIs<BugReviewState.Preview>(card.state.value)
        card.send(first)
        config = """{"reader":"other"}"""
        card.send(second)
        assertIs<BugReviewState.Hidden>(card.state.value)
        assertTrue(requests.none { it.method == "POST" })
    }

    @Test
    fun noReceiptWithoutTheAuthoritativeState() = runBlocking {
        for (result in listOf("saved", "sent", "joined", "unknown", "opened")) {
            response = result
            val card = card()
            val shown = preview(card)
            assertFalse(shown.toString().contains("SYNTHETIC_MARKER"))
            assertFalse(shown.draft.toString().contains("SYNTHETIC_MARKER"))
            card.send(shown)
            if (result == "unknown" || result == "opened") assertIs<BugReviewState.Failed>(card.state.value)
            else assertEquals(result, assertIs<BugReviewState.Result>(card.state.value).state)
        }
        assertTrue(requests.all { it.getHeader("Cache-Control") == "no-store" })
        assertTrue(requests.all { it.getHeader("Authorization") == "Bearer device-token" })
        assertTrue(requests.none { it.path.orEmpty().contains("SYNTHETIC_MARKER") })
    }

    @Test
    fun anotherReviewOfTheSameOfferCannotReuseConsent() = runBlocking {
        val first = card()
        val previous = preview(first)
        first.close()
        val next = card()
        val shown = preview(next)
        next.send(previous)
        next.dismiss(previous)
        first.send(previous)
        assertTrue(requests.none { it.method == "POST" })
        assertTrue(next.state.value === shown)
    }

    @Test
    fun losingTheResponseDoesNotRepeatConsent() = runBlocking {
        val card = card()
        val shown = preview(card)
        disconnect = true
        card.send(shown)
        assertIs<BugReviewState.Failed>(card.state.value)
        card.send(shown)
        assertEquals(1, requests.count { it.method == "POST" })
    }

    @Test
    fun failedPostsDoNotReplayOrRetainDiagnostics() = runBlocking {
        for (code in listOf(403, 404, 409, 503)) {
            val card = card()
            val shown = preview(card)
            error = code
            val before = requests.count { it.method == "POST" }
            card.send(shown)
            card.send(shown)
            card.dismiss(shown)
            assertEquals(before + 1, requests.count { it.method == "POST" })
            assertFalse(card.state.value is BugReviewState.Preview)
            assertFalse(card.state.value.toString().contains("SYNTHETIC_MARKER"))
        }
    }

    @Test
    fun noLatePreviewAfterLeavingTheConversation() = runBlocking<Unit> {
        val card = card()
        card.identify()
        hold = path
        val read = async { card.review() }
        withTimeout(TestWaits.ASYNC_MS) { started.await() }
        current = false
        release.countDown()
        read.await()
        assertIs<BugReviewState.Hidden>(card.state.value)
        assertTrue(requests.none { it.method == "POST" })
    }

    @Test
    fun aSecondTapCannotRaceTheSendAndALateResultCannotRestoreTheCard() = runBlocking {
        val card = card()
        val shown = preview(card)
        hold = "$path/send"
        val sending = async { card.send(shown) }
        withTimeout(TestWaits.ASYNC_MS) { started.await() }
        card.send(shown)
        card.dismiss(shown)
        card.close()
        release.countDown()
        sending.await()
        assertIs<BugReviewState.Hidden>(card.state.value)
        assertEquals(1, requests.count { it.method == "POST" })
    }

    @Test
    fun aFormMustUseTheExpectedRouteAndShowTheActualFields() {
        val root = "https://github.com/seira-bot/seira/issues/new"
        val address = "$root?template=bug_report.yml&title=A%2BB&what-happened=Short+copy&version=2"
        val form = assertNotNull(BugForm.parse(address))
        assertEquals("A+B", form.fields["title"])
        assertEquals("Short copy", form.fields["what-happened"])
        assertNotNull(BugForm.parse("$root?template=feature_request.yml&title=A&problem=B"))
        for (url in listOf("", address.replace("https:", "http:"), address.replace("github.com", "github.com.example"),
            address.replace("github.com", "user@github.com"), address.replace("/new?", "/new/other?"),
            address.replace("bug_report.yml", "unknown.yml"), "$address#fragment", "$address&title=Other",
            "$address&secret=unknown", "$address&logs=" + "a".repeat(8_000))) {
            assertNull(BugForm.parse(url))
        }
    }
}

package bot.seira.companion.core

import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

class AnnouncementsTest {
    private val server = MockWebServer()
    private val answers = mutableMapOf<String, MockResponse>()
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                answers[request.path] ?: MockResponse().setResponseCode(404).setBody("{}")
        }
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private val sent = checkNotNull(javaClass.getResource("/announcements.json")).readText()
    private val facts = AnnouncementFacts(
        now = Instant.parse("2026-12-25T00:00:00Z").toEpochMilli(),
        platform = "android",
        language = "en",
    )

    private fun json(body: String): JsonObject = CompanionJson.parseToJsonElement(body).jsonObject

    private fun ids(facts: AnnouncementFacts) = AnnouncementRules.cards(json(sent), facts).map { it.id }

    @Test
    fun listsOnlyWhatThePhoneCanTellIsForThePersonNewestFirst() {
        assertEquals(listOf("newest", "everyone", "android-only", "english", "oldest"), ids(facts))
        assertEquals(listOf("newest", "everyone", "ios-only", "english", "oldest"), ids(facts.copy(platform = "ios")))
    }

    @Test
    fun readsACard() {
        val cards = AnnouncementRules.cards(json(sent), facts)
        val newest = cards.first()
        assertEquals(Instant.parse("2026-12-20T02:00:00Z").toEpochMilli(), newest.at)
        assertEquals(
            listOf(
                AnnouncementLink("Open", "https://example.com/newest"),
                AnnouncementLink("More", "https://example.com/more"),
            ),
            newest.links,
        )
        val everyone = cards[1]
        assertEquals("First line.\nSecond line.", everyone.body)
        assertEquals("New", everyone.label)
        assertEquals(Instant.parse("2026-12-01T09:00:00Z").toEpochMilli(), everyone.at, "the date of the list")
        assertNull(newest.label)
    }

    @Test
    fun usesTheLanguageOfTheReader() {
        fun title(tag: String) = AnnouncementRules.cards(json(sent), facts.copy(language = tag)).single { it.id == "everyone" }.title
        assertEquals("Hallo", title("de-AT"))
        assertEquals("Olá", title("pt-BR-u-fw-mon"))
        assertEquals("Olá", title("pt-PT"))
        assertEquals("你好", title("zh-Hans-TW"))
        assertEquals("您好", title("zh-Hant"))
        assertEquals("您好", title("zh-TW"))
        assertEquals("Hello", title("id"))
        assertTrue("german" in ids(facts.copy(language = "de-AT")))
        assertTrue("english" in ids(facts.copy(language = "id")), "the desktop is in English for this person")
        assertFalse("english" in ids(facts.copy(language = "de")))
        assertTrue("portuguese" in ids(facts.copy(language = "pt")))
    }

    @Test
    fun needsTheVersionOfTheComputerForACardOfAVersion() {
        assertTrue("new-version" in ids(facts.copy(computerVersion = "0.1.240")))
        assertFalse("old-version" in ids(facts.copy(computerVersion = "0.1.240")))
        assertTrue("old-version" in ids(facts.copy(computerVersion = "0.1.239")))
        assertFalse("new-version" in ids(facts.copy(computerVersion = "0.1.99")))
        assertTrue(ids(facts.copy(computerVersion = "unknown")).none { it.endsWith("-version") })
    }

    @Test
    fun showsASponsorOnlyToWhoeverChoosesTheProviders() {
        val alone = facts.copy(isTeam = false, providersLimited = false)
        assertTrue("sponsor" in ids(alone))
        assertFalse("sponsor" in ids(alone.copy(providersLimited = true)))
        assertFalse("sponsor" in ids(alone.copy(providersLimited = null, canAdminister = true)))
        assertFalse("sponsor" in ids(alone.copy(isTeam = true)))
        assertFalse("sponsor" in ids(alone.copy(isTeam = null)))
        assertTrue("sponsor" in ids(alone.copy(isTeam = true, canAdminister = true)))
        assertTrue("team-plan" in ids(alone.copy(isTeam = true)))
    }

    @Test
    fun readsThePolicyOfAnOrganization() {
        fun limited(policy: String) = AnnouncementRules.providersLimited(json("""{"managedPolicy":$policy}"""))
        assertEquals(false, limited("null"))
        assertEquals(false, limited("""{"companyModelsOnly":false,"allowedEngines":"all"}"""))
        assertEquals(true, limited("""{"companyModelsOnly":true,"allowedEngines":"all"}"""))
        assertEquals(true, limited("""{"companyModelsOnly":false,"allowedEngines":["codex"]}"""))
        assertEquals(false, limited("""{"team":true,"companyModelsOnly":true,"allowedEngines":"all"}"""))
        assertNull(AnnouncementRules.providersLimited(json("{}")))
    }

    @Test
    fun aCardIsUnreadUntilThePersonLooks() {
        val cards = AnnouncementRules.cards(json(sent), facts)
        val old = cards.filter { it.id == "oldest" }
        assertTrue(AnnouncementRules.hasUnread(cards, readAt = null))
        assertFalse(AnnouncementRules.hasUnread(old, readAt = null), "older than the page itself")
        val slowClock = cards.first().at - 60_000
        assertTrue(AnnouncementRules.hasUnread(cards, slowClock))
        assertFalse(AnnouncementRules.hasUnread(cards, AnnouncementRules.readMark(cards, now = slowClock)))
        assertEquals(facts.now, AnnouncementRules.readMark(cards, facts.now))
        assertEquals(facts.now, AnnouncementRules.readMark(emptyList(), facts.now))
    }

    @Test
    fun opensOnlyAPlainHttpsAddress() {
        assertEquals("https://discord.gg/a?b=c#d", AnnouncementRules.webAddress("https://discord.gg/a?b=c#d"))
        for (address in listOf(
            "http://example.com/", "javascript:alert(1)", "https://user:pass@example.com/", "https://localhost/",
            "https://example.com./", "https:///path", "https://example.com/a b", "https://example.com\\@evil.example/",
            "https://example.com/" + "a".repeat(500), "", "https://example.com/\u202Egpj", "https://example.com/a\u200Bb",
        )) {
            assertNull(AnnouncementRules.webAddress(address), address)
        }
    }

    @Test
    fun asksTheComputerForWhatItNeeds() = runBlocking {
        answers["/api/announcements"] = MockResponse().setBody(sent)
        answers["/api/config"] = MockResponse().setBody("""{"managedPolicy":null}""")
        answers["/api/health"] = MockResponse().setBody("""{"version":"0.1.240"}""")
        val shown = checkNotNull(client.announcements(facts)).map { it.id }
        assertTrue("sponsor" in shown)
        assertTrue("new-version" in shown)

        answers["/api/config"] = MockResponse().setResponseCode(500)
        answers["/api/health"] = MockResponse().setResponseCode(500)
        assertEquals(listOf("newest", "everyone", "android-only", "english", "oldest"), client.announcements(facts)?.map { it.id })
    }

    @Test
    fun hasNoPageWhereTheComputerOffersNone() = runBlocking {
        assertNull(client.announcements(facts), "an older computer answers 404")
        for (body in listOf(
            """{"cards":[],"disabled":true}""",
            """{"cards":[],"disabled":true,"branded":false}""",
            """{"cards":[],"branded":true}""",
            """{"cards":[],"updatedAt":"2026-12-01T09:00:00Z"}""",
        )) {
            answers["/api/announcements"] = MockResponse().setBody(body)
            assertNull(client.announcements(facts), body)
        }
    }

    @Test
    fun tellsAnEmptyListFromAFailure() = runBlocking<Unit> {
        answers["/api/announcements"] = MockResponse().setBody("""{"cards":[],"updatedAt":"2026-12-01T09:00:00Z","branded":false}""")
        assertEquals(emptyList(), client.announcements(facts))
        answers["/api/announcements"] = MockResponse().setResponseCode(500)
        assertFailsWith<APIError.Status> { client.announcements(facts) }
    }
}

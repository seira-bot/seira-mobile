package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class TemplatesClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: CompanionClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun json(body: String) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private val bot = """{"id":"b1","threadId":"t1","name":"Scout","title":"","description":"","notifications":true,
        "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}}"""

    @Test
    fun readsTheCatalog() = runBlocking {
        server.enqueue(
            json(
                """{"repositoryUrl":"https://example.test/repo","teams":[
                {"slug":"seo","name":"SEO Growth Team","summary":"Grow","category":"marketing","outcome":"More traffic",
                 "setupMinutes":10,"members":3,"skills":["a","b"],"requires":{"apps":["Search Console"]},"manifest":"x","readme":"y"}]}""",
            ),
        )

        val catalog = client.teamCatalog()

        assertEquals("/api/team-library/catalog", server.takeRequest().path)
        val entry = catalog.teams.single()
        assertEquals("seo", entry.slug)
        assertEquals(3, entry.members)
        assertEquals(listOf("Search Console"), entry.requires.apps)
        assertEquals("More traffic", entry.outcome)
    }

    @Test
    fun loadsOneTeamAndAddsItAlongsideTheRest() = runBlocking {
        server.enqueue(json("""{"format":"seira.package","version":2,"package":{"name":"SEO"}}"""))
        server.enqueue(json("""{"bots":[$bot],"connections":[{"id":"c"}],"presets":[]}"""))

        val manifest = client.libraryTeam("seo")
        val result = client.importTeam(manifest)

        assertEquals("/api/team-library/teams/seo", server.takeRequest().path)
        val import = server.takeRequest()
        assertEquals("POST", import.method)
        assertEquals("/api/teams/import?mode=add", import.path)
        assertTrue(import.body.readUtf8().contains("\"format\":\"seira.package\""))
        assertEquals(listOf("b1"), result.bots.map { it.id })
        assertEquals(1, result.connections.size)
        assertEquals("seira.package", manifest["format"]?.jsonPrimitive?.content)
    }

    @Test
    fun previewsAPackageLikeDesktop() {
        val manifest = CompanionJson.decodeFromString<JsonObject>(
            """{"format":"seira.package","version":2,"package":{"name":"SEO","summary":"Grow traffic",
            "agents":[{"key":"lead","name":"Ana","title":"Lead","soul":"Be kind","skills":["audit"],"appearance":{"color":"cyan"}},
                      {"key":"w","name":"Wes","appearance":{"color":"red"}}],
            "skills":{"entries":[{"name":"audit","description":"Audit a site"},{"name":"unused","description":"x"}]},
            "routines":[{"name":"Daily check","agent":"w","prompt":"Check rankings"}],
            "requirements":{"apps":[{"label":"Search Console","reason":"Read rankings"}]},
            "connections":[{"label":"Ahrefs","reason":"Backlinks"}],
            "rooms":[{"name":"SEO room","members":["lead","w"]}],
            "team":{"name":"SEO","leader":"lead","brief":"Grow organic traffic"}}}""",
        )

        val preview = requireNotNull(TemplatePreview.of(manifest))

        assertEquals("SEO", preview.name)
        assertEquals(listOf(true, false), preview.bots.map { it.lead })
        assertEquals("Be kind", preview.bots[0].instructions)
        assertEquals(listOf("audit"), preview.skills.map { it.name })
        assertEquals(TemplatePreview.Routine("Daily check", "Wes", "Check rankings"), preview.routines.single())
        assertEquals(listOf("Search Console", "Ahrefs"), preview.apps.map { it.name })
        assertEquals(listOf("Ana", "Wes"), preview.groupChats.single().members)
        assertEquals("Grow organic traffic", preview.brief)
    }

    @Test
    fun previewsALegacyTeamAndAnOlderPackageLead() {
        val legacy = CompanionJson.decodeFromString<JsonObject>(
            """{"format":"seira.team","team":{"name":"Ops","description":"Run ops","members":[{"name":"Kai","title":"Ops"},{"name":" "}]}}""",
        )
        val v1 = CompanionJson.decodeFromString<JsonObject>(
            """{"format":"openmaus.package","version":1,"package":{"name":"Old","chiefOfStaff":"a",
            "agents":[{"key":"a","name":"Ada","appearance":{"color":"cyan"}}]}}""",
        )

        val team = requireNotNull(TemplatePreview.of(legacy))
        assertEquals(listOf("Kai"), team.bots.map { it.name })
        assertEquals("Run ops", team.summary)
        assertTrue(requireNotNull(TemplatePreview.of(v1)).bots.single().lead)
        assertNull(TemplatePreview.of(CompanionJson.decodeFromString<JsonObject>("""{"format":"other"}""")))
    }
}

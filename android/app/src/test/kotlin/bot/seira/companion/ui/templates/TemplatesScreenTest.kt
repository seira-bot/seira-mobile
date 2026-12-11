package bot.seira.companion.ui.templates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import bot.seira.companion.core.Bot
import bot.seira.companion.core.ChatTarget
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.TeamCatalog
import bot.seira.companion.core.TeamCatalogEntry
import bot.seira.companion.core.TeamCatalogRequires
import bot.seira.companion.core.TeamImportResult
import bot.seira.companion.core.TemplatePreview
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.NewChatSheet
import bot.seira.companion.ui.WiringScene
import bot.seira.companion.ui.theme.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TemplatesScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val scene by lazy { WiringScene() }

    private val seo = TeamCatalogEntry(
        slug = "seo", name = "SEO Growth Team", summary = "Grow", category = "marketing", outcome = "More traffic",
        members = 3, skills = listOf("a", "b"), requires = TeamCatalogRequires(listOf("Search Console")),
    )
    private val custom = TeamCatalogEntry(slug = "ops", name = "Ops Crew", summary = "Run the shop", members = 1)

    private fun bot(id: String, hidden: Boolean = false) = CompanionJson.decodeFromString<Bot>(
        """{"id":"$id","threadId":"t-$id","name":"Mira","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,"hidden":$hidden,"modelSelection":{"instanceId":"codex","model":"m"}}""",
    )

    private fun themed(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalCompanion provides scene.environment) {
            CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) { content() }
        }
    }

    @Test
    fun `the list shows desktop's words, filters by search and loads a template`() {
        val loaded = mutableListOf<String>()
        themed {
            TemplatesListBody(
                catalog = TeamCatalog(teams = listOf(seo, custom)),
                failed = false, loadingSlug = null, error = null,
                onRetry = {}, onLoad = { loaded += it.slug }, onBack = {},
            )
        }

        compose.onNodeWithText("Community templates").assertIsDisplayed()
        compose.onNodeWithText("Find and prioritize the search work most likely to grow qualified traffic.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("3 bot(s) · 2 playbook(s) · Search Console", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("template-ops").performClick()
        assertEquals(listOf("ops"), loaded)

        compose.onNodeWithTag("templates-search").performTextInput("shop")
        compose.onNodeWithText("Search results").assertIsDisplayed()
        compose.onNodeWithTag("template-ops").assertIsDisplayed()
        compose.onNodeWithTag("template-seo").assertDoesNotExist()
    }

    @Test
    fun `a failed catalog offers a retry`() {
        var retried = false
        themed {
            TemplatesListBody(
                catalog = null, failed = true, loadingSlug = null, error = null,
                onRetry = { retried = true }, onLoad = {}, onBack = {},
            )
        }
        compose.onNodeWithTag("templates-failed").assertIsDisplayed()
        compose.onNodeWithText("Try again", substring = true).performClick()
        assertTrue(retried)
    }

    @Test
    fun `details show what arrives before Add team`() {
        val preview = requireNotNull(
            TemplatePreview.of(
                CompanionJson.decodeFromString<JsonObject>(
                    """{"format":"seira.package","version":2,"package":{"name":"SEO","summary":"Grow traffic",
                    "agents":[{"key":"lead","name":"Ana","appearance":{"color":"cyan"}}],
                    "routines":[{"name":"Daily check","agent":"lead","prompt":"Check rankings"}],
                    "team":{"name":"SEO","leader":"lead"}}}""",
                ),
            ),
        )
        var added = 0
        themed {
            TemplateDetailsBody(entry = seo, preview = preview, adding = false, error = "Nope", onAdd = { added++ }, onBack = {})
        }

        compose.onNodeWithText("Ana · Chief of Staff").assertIsDisplayed()
        compose.onNodeWithTag("template-routines").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Daily check · Ana").assertIsDisplayed()
        compose.onNodeWithText("Routines arrive paused. Apps connect with your own accounts.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("templates-error").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("template-add").performScrollTo().performClick()
        assertEquals(1, added)
    }

    @Test
    fun `adding opens the first visible bot`() {
        assertEquals(
            ChatTarget.Bot("b2", "t-b2"),
            TemplatesRules.firstChat(TeamImportResult(bots = listOf(bot("b1", hidden = true), bot("b2")))),
        )
        assertNull(TemplatesRules.firstChat(TeamImportResult()))
    }

    @Test
    fun `the new chat sheet offers templates only when asked to`() {
        var opened = false
        themed {
            NewChatSheet(
                bots = emptyList(), canCreateBot = true, canOrganize = false, showTemplates = true,
                onBot = {}, onNewGroup = {}, onNewBot = {}, onOrganize = {}, onTemplates = { opened = true }, onDismiss = {},
            )
        }
        compose.onNodeWithTag("new-chat-templates").performClick()
        assertTrue(opened)
    }
}

package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.seira.companion.R
import bot.seira.companion.core.BotOverview
import bot.seira.companion.core.BotOverviewWho
import bot.seira.companion.core.BotSetupStep
import bot.seira.companion.core.SystemPromptPreview
import bot.seira.companion.ui.theme.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverviewExtrasTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val scene by lazy { WiringScene() }
    private val opened = mutableListOf<String>()
    private var setups = 0
    private var viewAlls = 0

    private val overview = BotOverview(
        who = BotOverviewWho(name = "Kiwi", title = "Tracker", blurb = "Files bugs.", soulLead = "File bugs."),
        setup = listOf(
            BotSetupStep("identity", "Give it a name and a role", done = true, section = "identity"),
            BotSetupStep("folder", "Choose a working folder", done = false),
            BotSetupStep("schedule", "Add a schedule or a trigger", done = false, section = "routines"),
            BotSetupStep("later", "A step this phone does not know", done = false, section = "soul"),
        ),
    )

    private val prompt = SystemPromptPreview(
        sections = listOf(SystemPromptPreview.Section("soul", "Standing instructions", "File bugs.", 10)),
        totalBytes = 1234,
        approxTokens = 309,
        note = "Tools are not shown.",
    )

    private fun show(extras: OverviewExtras?) = compose.setContent {
        CompositionLocalProvider(LocalCompanion provides scene.environment) {
            CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) {
                Column { OverviewBody(overview, extras) }
            }
        }
    }

    private fun extras(prompt: SystemPromptPreview? = this.prompt, failed: Boolean = false, canSetUp: Boolean = true) =
        OverviewExtras(
            prompt = prompt,
            promptFailed = failed,
            onOpenSection = { opened += it },
            onSetup = if (canSetUp) ({ setups += 1 }) else null,
            onViewAll = { viewAlls += 1 },
        )

    @Test
    fun theRulesKeepOnlyStepsStillToDo() {
        assertEquals(listOf("folder", "schedule", "later"), OverviewExtrasRules.remaining(overview.setup).map { it.id })
        assertEquals(R.string.overview_setup_soul, OverviewExtrasRules.labelRes("soul"))
        assertNull(OverviewExtrasRules.labelRes("later"))
    }

    @Test
    fun thePlainOverviewShowsNoAdvancedParts() {
        show(null)

        compose.onAllNodesWithTag("overview-setup-ideas").assertCountEquals(0)
        compose.onAllNodesWithTag("overview-read-all").assertCountEquals(0)
        compose.onAllNodesWithTag("overview-prompt-preview").assertCountEquals(0)
        compose.onAllNodesWithTag("overview-view-all").assertCountEquals(0)
    }

    @Test
    fun viewAllOpensTheHistory() {
        show(extras())

        compose.onNodeWithTag("overview-view-all").performClick()

        assertEquals(1, viewAlls)
    }

    @Test
    fun setupIdeasListTheOpenStepsAndOpenTheirPage() {
        show(extras())

        compose.onAllNodesWithText("Give it a name and a role").assertCountEquals(0)
        compose.onNodeWithText("Choose a working folder").assertExists()
        compose.onNodeWithText("A step this phone does not know").assertExists()
        compose.onNodeWithTag("overview-setup-schedule").performClick()
        compose.onNodeWithTag("overview-read-all").performClick()
        compose.onNodeWithTag("overview-setup-with-bot").performClick()

        assertEquals(listOf("routines", "soul"), opened)
        assertEquals(1, setups)
    }

    @Test
    fun aBotThatCannotSetUpNowHasNoSetupButton() {
        show(extras(canSetUp = false))

        compose.onNodeWithTag("overview-setup-ideas").assertExists()
        compose.onAllNodesWithTag("overview-setup-with-bot").assertCountEquals(0)
    }

    @Test
    fun thePromptPreviewOpensToItsSections() {
        show(extras())

        compose.onNodeWithText("Prompt preview · 1,234 bytes ≈ 309 tokens").assertExists()
        compose.onAllNodesWithText("Standing instructions").assertCountEquals(0)
        compose.onNodeWithTag("overview-prompt-preview").performClick()
        compose.onNodeWithText("Standing instructions").assertExists()
        compose.onNodeWithText("Tools are not shown.").assertExists()
        compose.onNodeWithTag("overview-prompt-section-soul").performClick()
        compose.onAllNodesWithText("File bugs.").assertCountEquals(2)
    }

    @Test
    fun aFailedPromptReadSaysSo() {
        show(extras(prompt = null, failed = true))

        compose.onNodeWithTag("overview-prompt-preview").performClick()
        compose.onNodeWithText("Couldn’t load the prompt preview.").assertExists()
    }
}

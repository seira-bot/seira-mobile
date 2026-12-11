package bot.seira.companion.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.seira.companion.core.BotHistory
import bot.seira.companion.core.BotHistoryRow
import bot.seira.companion.ui.CompanionTheme
import bot.seira.companion.ui.LocalCompanion
import bot.seira.companion.ui.WiringScene
import bot.seira.companion.ui.theme.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BotHistoryListTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val scene by lazy { WiringScene() }
    private val undone = mutableListOf<String>()

    private val restorable = BotHistoryRow("h1", at = 1_000.0, actor = "you", via = "desktop", field = "soul", summary = "Instructions changed", canRestore = true)
    private val lost = BotHistoryRow("h2", at = 3_000.0, actor = "Kiwi", via = "tool", field = "soul", summary = "Instructions rewritten", restoreUnavailableReason = "Too old to restore.")
    private val title = BotHistoryRow("h3", at = 2_000.0, actor = "you", via = "phone", field = "title", summary = "Title changed")

    private fun show(history: BotHistory?, loading: Boolean = false, admin: Boolean = true) = compose.setContent {
        CompositionLocalProvider(LocalCompanion provides scene.environment) {
            CompanionTheme(mode = ThemeMode.LIGHT, darkTheme = false) {
                Column {
                    BotHistoryList(history, loading, canAdminister = admin, rollingBack = false, onUndo = { undone += it.id })
                }
            }
        }
    }

    @Test
    fun theRulesSortNewestFirstAndUndoOnlyRestorableInstructions() {
        assertEquals(listOf("h2", "h3", "h1"), BotHistoryRules.sorted(listOf(restorable, lost, title)).map { it.id })
        assertTrue(BotHistoryRules.canUndo(restorable, canAdminister = true))
        assertFalse(BotHistoryRules.canUndo(restorable, canAdminister = false))
        assertFalse(BotHistoryRules.canUndo(lost, canAdminister = true))
        assertFalse(BotHistoryRules.canUndo(title, canAdminister = true))
        assertTrue(BotHistoryRules.showsReason(lost))
        assertFalse(BotHistoryRules.showsReason(title))
    }

    @Test
    fun anAdminCanUndoARestorableInstructionsChange() {
        show(BotHistory(listOf(restorable, lost, title), revision = "rev-7"))

        compose.onNodeWithText("Too old to restore.").assertExists()
        compose.onAllNodesWithTag("history-undo-h2").assertCountEquals(0)
        compose.onAllNodesWithTag("history-undo-h3").assertCountEquals(0)
        compose.onNodeWithTag("history-undo-h1").performClick()
        assertEquals(listOf("h1"), undone)
    }

    @Test
    fun aClientPairingSeesNoUndo() {
        show(BotHistory(listOf(restorable), revision = "rev-7"), admin = false)

        compose.onNodeWithTag("history-row-h1").assertExists()
        compose.onAllNodesWithTag("history-undo-h1").assertCountEquals(0)
    }

    @Test
    fun aLoadingHistorySaysSo() {
        show(null, loading = true)
        compose.onNodeWithText("Loading…").assertExists()
    }

    @Test
    fun aFailedReadSaysSo() {
        show(null)
        compose.onNodeWithText("Couldn’t load history.").assertExists()
    }

    @Test
    fun anEmptyHistorySaysSo() {
        show(BotHistory(emptyList(), revision = "rev-7"))
        compose.onNodeWithText("No changes recorded yet.").assertExists()
    }
}

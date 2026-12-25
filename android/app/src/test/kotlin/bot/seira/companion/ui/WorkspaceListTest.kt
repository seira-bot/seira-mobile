package bot.seira.companion.ui

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.seira.companion.R
import bot.seira.companion.core.PhoneWorkspace
import bot.seira.companion.core.WorkspaceNotice
import bot.seira.companion.core.WorkspacePickerState
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
class WorkspaceListTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private val state = WorkspacePickerState(
        workspaces = listOf(
            PhoneWorkspace(id = "home", name = "Home", current = true),
            PhoneWorkspace(id = "trading", name = "Trading"),
            PhoneWorkspace(id = "studio", name = "Studio", state = "waiting"),
            PhoneWorkspace(id = "old", name = "Old", state = "unavailable"),
        ),
        canOpen = true,
    )

    private fun show(state: WorkspacePickerState) = compose.setContent {
        CompanionTheme(darkTheme = false) { WorkspaceList(state, onOpen = { opened += it }) }
    }

    private fun row(id: String) = compose.onNodeWithTag("workspace-row.$id")

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun aTapOpensOnlyAWorkspaceThatIsReady() {
        show(state)
        row("home").assertHasNoClickAction()
        row("studio").assertHasNoClickAction()
        row("old").assertHasNoClickAction()
        row("trading").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(listOf("trading"), opened) }
    }

    @Test
    fun aPairingThatMayNotOpenGetsAReadOnlyList() {
        show(state.copy(canOpen = false))
        row("trading").assertIsDisplayed().assertHasNoClickAction()
    }

    @Test
    fun aWorkspaceThatOpensSaysSoAndTakesNoSecondTap() {
        show(state.copy(opening = "trading"))
        compose.onNodeWithText(text(R.string.workspace_status_opening), useUnmergedTree = true).assertIsDisplayed()
        row("trading").assertHasNoClickAction()
    }

    @Test
    fun aNoticeSaysWhyNothingOpened() {
        show(state.copy(workspaces = state.workspaces.take(1), notice = WorkspaceNotice.NOT_ALLOWED))
        compose.onNodeWithTag("workspace-notice").assertIsDisplayed()
            .assertTextEquals(text(R.string.workspace_notice_not_allowed))
    }
}

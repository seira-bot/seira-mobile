package bot.seira.companion.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
    private val hurried = mutableListOf<String>()
    private val cancelled = mutableListOf<String>()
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
        CompanionTheme(darkTheme = false) { WorkspaceList(state, { opened += it }, { hurried += it }, { cancelled += it }) }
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
    fun openNowAsksFirstBecauseRunningWorkStops() {
        show(state)
        compose.onNodeWithTag("workspace-open-now.trading").assertDoesNotExist()
        compose.onNodeWithTag("workspace-open-now.studio").performClick()
        compose.onNodeWithText(text(R.string.workspace_open_now_info)).assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList(), hurried) }
        compose.onNodeWithTag("workspace-open-now-confirm").performClick()
        compose.onNodeWithTag("workspace-open-now-confirm").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("studio"), hurried) }
    }

    @Test
    fun theQuestionDoesNotComeBackForALaterWait() {
        var shown by mutableStateOf(state)
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                WorkspaceList(shown, { opened += it }, { hurried += it }, { cancelled += it })
            }
        }
        compose.onNodeWithTag("workspace-open-now.studio").performClick()
        compose.onNodeWithTag("workspace-open-now-confirm").assertIsDisplayed()
        shown = state.copy(workspaces = state.workspaces.map { it.copy(state = "ready") })
        compose.onNodeWithTag("workspace-open-now-confirm").assertDoesNotExist()
        shown = state
        compose.onNodeWithTag("workspace-open-now.studio").assertIsDisplayed()
        compose.onNodeWithTag("workspace-open-now-confirm").assertDoesNotExist()
    }

    @Test
    fun cancelShowsOnlyForTheSwitchOfThisPhone() {
        var shown by mutableStateOf(state.copy(canCancel = true))
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                WorkspaceList(shown, { opened += it }, { hurried += it }, { cancelled += it })
            }
        }
        compose.onNodeWithTag("workspace-cancel.studio").assertDoesNotExist()
        shown = shown.copy(opening = "studio")
        compose.onNodeWithTag("workspace-cancel.studio").performClick()
        compose.runOnIdle { assertEquals(listOf("studio"), cancelled) }
        shown = shown.copy(asking = true)
        compose.onNodeWithTag("workspace-cancel.studio").assertIsNotEnabled()
        shown = shown.copy(canOpen = false, asking = false)
        compose.onNodeWithTag("workspace-cancel.studio").assertDoesNotExist()
        compose.onNodeWithTag("workspace-open-now.studio").assertDoesNotExist()
    }

    @Test
    fun aNoticeSaysWhyNothingOpened() {
        show(state.copy(workspaces = state.workspaces.take(1), notice = WorkspaceNotice.NOT_ALLOWED))
        compose.onNodeWithTag("workspace-notice").assertIsDisplayed()
            .assertTextEquals(text(R.string.workspace_notice_not_allowed))
    }
}

package bot.seira.companion.ui.home.chats

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import bot.seira.companion.core.DepartmentPauseNote
import bot.seira.companion.core.DepartmentPauseView
import bot.seira.companion.ui.theme.CompanionTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
class DepartmentPauseRowTest {
    @get:Rule val compose = createComposeRule()

    private var view by mutableStateOf(DepartmentPauseView("Sales"))
    private val taps = mutableListOf<String>()

    private fun show() = compose.setContent {
        CompanionTheme(darkTheme = false) {
            Column {
                DepartmentPauseRow(view, onPause = { taps += "pause" }, onResume = { taps += "resume" }, onPauseAgain = { taps += "again" })
            }
        }
    }

    private fun set(next: DepartmentPauseView) {
        compose.runOnIdle { view = next }
        compose.waitForIdle()
    }

    @Test
    fun theRowFollowsTheStateOfTheComputer() {
        show()
        compose.onNodeWithTag("department-menu-pause").assertDoesNotExist()

        set(DepartmentPauseView("Sales", paused = false))
        compose.onNodeWithText("Pause department").performClick()

        set(DepartmentPauseView("Sales", paused = false, busy = true))
        compose.onNodeWithTag("department-menu-pause").assertIsNotEnabled()

        set(DepartmentPauseView("Sales", paused = true, note = DepartmentPauseNote.Paused))
        compose.onNodeWithTag("department-menu-pause").assertIsEnabled()
        compose.onNodeWithTag("department-menu-pause-again").assertDoesNotExist()
        compose.onNodeWithText("Resume department").performClick()

        assertEquals(listOf("pause", "resume"), taps)
    }

    @Test
    fun eachNoteHasItsWords() {
        show()
        val words = listOf(
            DepartmentPauseNote.Paused to "Department paused",
            DepartmentPauseNote.MayStillRun to "Paused. Some work may still be running.",
            DepartmentPauseNote.Resumed to "Department resumed",
            DepartmentPauseNote.ResumedSomeHeld(2) to "Sales is resumed. Bots still paused on their own: 2.",
            DepartmentPauseNote.ResumedAllHeld to "Sales is resumed, but every bot is still paused.",
            DepartmentPauseNote.PauseFailed to "Could not pause the department.",
            DepartmentPauseNote.ResumeFailed to "Could not resume the department.",
            DepartmentPauseNote.Unknown to "Could not check if the department is paused.",
        )
        for ((note, text) in words) {
            set(DepartmentPauseView("Sales", paused = true, note = note))
            compose.onNodeWithTag("department-menu-pause-note").assertTextEquals(text)
        }

        set(DepartmentPauseView("Sales", paused = true, note = DepartmentPauseNote.MayStillRun))
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("again"), taps)
    }

    @Test
    fun aPauseAsksFirst() {
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                PauseDepartmentDialog("Sales", enabled = true, onPause = { taps += "yes" }, onDismiss = { taps += "no" })
            }
        }
        compose.onNodeWithText("Pause Sales department?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("department-pause-confirm").performClick()
        assertEquals(listOf("no", "yes"), taps)
    }
}

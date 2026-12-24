package bot.seira.companion.ui.home.chats

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import bot.seira.companion.core.SavedChat
import bot.seira.companion.core.SavedCopy
import bot.seira.companion.core.SavedCopyOwner
import bot.seira.companion.core.SavedMessage
import bot.seira.companion.core.SavedRow
import bot.seira.companion.core.SavedSection
import bot.seira.companion.ui.CompanionTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedChatsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val chat = SavedChat(
        ownerId = "ada",
        threadId = "ada-1",
        name = "Ada",
        messages = listOf(
            SavedMessage(id = "m1", mine = true, name = "", text = "Is the build ready?", at = 1.0),
            SavedMessage(id = "m2", mine = false, name = "Ada", text = "It is ready.", at = 2.0),
        ),
    )
    private val copy = SavedCopy(
        owner = SavedCopyOwner("computer", "workspace", "owner", ""),
        savedAt = 1L,
        sections = listOf(SavedSection("Team", listOf(SavedRow("ada", "Ada"), SavedRow("max", "Max")))),
        chat = chat,
    )

    private fun list(syncing: Boolean, onOpenChat: () -> Unit = {}) = compose.setContent {
        CompanionTheme(darkTheme = false) {
            LazyColumn { savedChats(copy, syncing = syncing, startPadding = 16.dp, onOpenChat = onOpenChat) }
        }
    }

    @Test
    fun `the saved list says Syncing and opens only the saved chat`() {
        var opened = 0
        list(syncing = true) { opened++ }

        compose.onNodeWithTag("saved-syncing").assertIsDisplayed()
        compose.onNodeWithText("Team").assertIsDisplayed()
        compose.onNodeWithTag("saved-row.max").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithTag("saved-row.ada").assertHasClickAction().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `the saved list does not claim to sync without a connection`() {
        list(syncing = false)
        compose.onNodeWithTag("saved-row.ada").assertIsDisplayed()
        compose.onNodeWithTag("saved-syncing").assertDoesNotExist()
    }

    @Test
    fun `the saved chat shows its text and no field to write in`() {
        compose.setContent { CompanionTheme(darkTheme = false) { SavedChatSheet(chat, onDismiss = {}) } }

        compose.onNodeWithText("Is the build ready?").assertExists()
        compose.onNodeWithText("It is ready.").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }
}

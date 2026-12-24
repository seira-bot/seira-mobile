package bot.seira.companion.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarkdownSpoilerTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun hiddenWordsAreNotInTheTextAScreenReaderGets() {
        compose.setContent { MarkdownText("Ending: ~~butler~~\n\n| Who | What |\n| --- | --- |\n| ~~cook~~ | knife |") }
        compose.onAllNodesWithText("butler", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("cook", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Reveal spoiler", substring = true).assertCountEquals(2)
    }
}

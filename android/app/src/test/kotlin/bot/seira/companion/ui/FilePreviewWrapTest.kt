package bot.seira.companion.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilePreviewWrapTest {
    @get:Rule val compose = createComposeRule()

    private val prose = "A long line with *literal* text. ".repeat(20).trimEnd()
    private val horizontalScroll =
        SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

    private fun showTextPreview() {
        compose.setContent {
            FilePreviewSheet(
                item = FilePreviewItem(File("letter.txt"), "letter.txt", "text/plain", prose.toByteArray()),
                onDismiss = {},
                onShare = { null },
                onOpen = { null },
            )
        }
    }

    @Test
    fun `plain text wraps by default and keeps literal characters`() {
        showTextPreview()
        compose.onNodeWithText(prose).assertExists()
        compose.onAllNodes(horizontalScroll, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `wrap lines control restores horizontal scrolling and wraps again`() {
        showTextPreview()
        compose.onNodeWithText("Wrap lines").assertIsSelected().performClick()
        compose.onNodeWithText("Wrap lines").assertIsNotSelected()
        compose.onAllNodes(horizontalScroll, useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("Wrap lines").performClick()
        compose.onNodeWithText("Wrap lines").assertIsSelected()
        compose.onAllNodes(horizontalScroll, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText(prose).assertExists()
    }
}

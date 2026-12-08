package bot.seira.companion.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarkdownCodeCopyTest {

    @get:Rule
    val compose = createComposeRule()

    private val reply = "Run this first.\n\n```sh\nnpm install\nnpm test\n```\n\nThen this.\n\n```\n  indented\n```\n"

    private fun clipboardText(): String? {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return manager.primaryClip?.getItemAt(0)?.text?.toString()
    }

    @Test
    fun eachCodeBlockHasItsOwnCopyButton() {
        compose.setContent { MarkdownText(reply) }
        compose.onAllNodesWithTag(CODE_COPY_TAG).assertCountEquals(2)
    }

    @Test
    fun theButtonCopiesOnlyItsOwnBlockWithoutFences() {
        compose.setContent { MarkdownText(reply) }
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        compose.waitForIdle()
        assertEquals("npm install\nnpm test", clipboardText())

        compose.onAllNodesWithTag(CODE_COPY_TAG)[1].performClick()
        compose.waitForIdle()
        assertEquals("  indented", clipboardText())
    }

    @Test
    fun theButtonSaysCopiedAfterTheCopy() {
        compose.setContent { MarkdownText(reply) }
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Copied").assertCountEquals(1)
    }
}

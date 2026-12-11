package bot.seira.companion.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import bot.seira.companion.core.Message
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

    // The tests below drive the clock by hand. The caret of a live reply blinks
    // for ever, so a clock that runs by itself never goes idle.
    private fun settle() = compose.mainClock.advanceTimeBy(50)

    @Test
    fun feedbackLastsTwoSecondsFromTheLatestTap() {
        compose.mainClock.autoAdvance = false
        compose.setContent { MarkdownText(reply) }
        settle()

        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        settle()
        compose.onAllNodesWithText("Copied").assertCountEquals(1)

        // A second tap before the first interval ends starts a new interval.
        compose.mainClock.advanceTimeBy(COPIED_VISIBLE_MS - 500)
        compose.onAllNodesWithText("Copied").assertCountEquals(1)
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        settle()
        compose.mainClock.advanceTimeBy(COPIED_VISIBLE_MS - 500)
        compose.onAllNodesWithText("Copied").assertCountEquals(1)

        // It expires two seconds after that second tap, not after the first.
        compose.mainClock.advanceTimeBy(1_000)
        compose.onAllNodesWithText("Copied").assertCountEquals(0)
        compose.onAllNodesWithText("Copy").assertCountEquals(2)
    }

    @Test
    fun eachBlockKeepsItsOwnFeedback() {
        compose.mainClock.autoAdvance = false
        compose.setContent { MarkdownText(reply) }
        settle()

        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        settle()
        compose.onAllNodesWithText("Copied").assertCountEquals(1)
        compose.onAllNodesWithText("Copy").assertCountEquals(1)

        compose.mainClock.advanceTimeBy(1_000)
        compose.onAllNodesWithTag(CODE_COPY_TAG)[1].performClick()
        settle()
        compose.onAllNodesWithText("Copied").assertCountEquals(2)

        // The first block expires first; the second still says Copied.
        compose.mainClock.advanceTimeBy(1_100)
        compose.onAllNodesWithText("Copied").assertCountEquals(1)
        compose.onAllNodesWithText("Copy").assertCountEquals(1)
    }

    @Test
    fun theLiveTailBlockHasNoCopyButtonUntilItSettles() {
        compose.mainClock.autoAdvance = false
        val live = mutableStateOf(true)
        val source = "Intro.\n\n```sh\nnpm inst"
        compose.setContent { MarkdownText(source, caret = live.value) }
        settle()
        compose.onAllNodesWithTag(CODE_COPY_TAG).assertCountEquals(0)

        live.value = false
        settle()
        compose.onAllNodesWithTag(CODE_COPY_TAG).assertCountEquals(1)
    }

    @Test
    fun aSettledBlockBeforeTheLiveTailKeepsItsButton() {
        compose.mainClock.autoAdvance = false
        val source = "```sh\nfirst\n```\n\nNext:\n\n```sh\nsecon"
        compose.setContent { MarkdownText(source, caret = true) }
        settle()
        compose.onAllNodesWithTag(CODE_COPY_TAG).assertCountEquals(1)
    }

    @Test
    fun aBlockWhoseTextChangesDoesNotKeepCopied() {
        compose.mainClock.autoAdvance = false
        val source = mutableStateOf("```sh\nold\n```\n")
        compose.setContent { MarkdownText(source.value) }
        settle()
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        settle()
        compose.onAllNodesWithText("Copied").assertCountEquals(1)

        // Write the state on the UI thread and move the paused clock one frame,
        // so the recomposition for the new text runs before the checks.
        compose.runOnUiThread { source.value = "```sh\nnew\n```\n" }
        compose.mainClock.advanceTimeByFrame()
        settle()
        compose.onAllNodesWithText("Copied").assertCountEquals(0)
        compose.onAllNodesWithText("Copy").assertCountEquals(1)
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        settle()
        assertEquals("new", clipboardText())
    }

    @Test
    fun anUnlabeledFenceKeepsMultilineWhitespaceExactly() {
        compose.mainClock.autoAdvance = false
        val body = "  indented\n    deeper\n\nafter a gap"
        compose.setContent { MarkdownText("Before.\n\n```\n$body\n```\n\nAfter.") }
        settle()
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        settle()
        assertEquals(body, clipboardText())
    }

    @Test
    fun theWholeMessageCopyStillReturnsTheRawReplyWithFences() {
        val message = Message("b", Message.Role.BOT, Message.Kind.TEXT, 1.0, text = reply)
        // The whole-message copy drops the trailing line break of the reply;
        // everything else, fences included, stays as the bot wrote it.
        assertEquals(reply.trimEnd('\n'), MessageActions.copyableText(message))
    }
}

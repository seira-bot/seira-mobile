package bot.seira.companion.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
    fun eachCopyButtonIsAtLeast48dpInBothDirections() {
        compose.setContent { MarkdownText(reply) }
        val buttons = compose.onAllNodesWithTag(CODE_COPY_TAG)
        for (index in 0 until 2) {
            buttons[index].assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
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

        compose.mainClock.advanceTimeBy(COPIED_VISIBLE_MS - 500)
        compose.onAllNodesWithText("Copied").assertCountEquals(1)
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        settle()
        compose.mainClock.advanceTimeBy(COPIED_VISIBLE_MS - 500)
        compose.onAllNodesWithText("Copied").assertCountEquals(1)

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
        // No caret here, so nothing animates for ever and the clock can run by
        // itself: waitForIdle applies the new text and recomposes. The 2 second
        // timer is a delay, and waitForIdle does not run it out.
        val source = mutableStateOf("```sh\nold\n```\n")
        compose.setContent { MarkdownText(source.value) }
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Copied").assertCountEquals(1)

        compose.runOnIdle { source.value = "```sh\nnew\n```\n" }
        compose.waitForIdle()
        compose.onAllNodesWithText("Copied").assertCountEquals(0)
        compose.onAllNodesWithText("Copy").assertCountEquals(1)
        compose.onAllNodesWithTag(CODE_COPY_TAG)[0].performClick()
        compose.waitForIdle()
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
        assertEquals(reply.trimEnd('\n'), MessageActions.copyableText(message))
    }
}

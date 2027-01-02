package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Message
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A long press on a message opens one menu: Seira's (reactions, Copy, Select
 * text). Part of a reply is selected from "Select text", which opens the text in
 * its own dialog. The reply itself is not a selection surface, so Android's own
 * text toolbar does not open on top of the menu (seira-bot/seira#574).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class MessageRowMenuTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private val bot: Bot = bot()
    private val chat = Chat.BotChat(bot)

    @Test
    fun `a long press on a bot reply opens the message menu`() {
        showRow(Message("b", Message.Role.BOT, Message.Kind.TEXT, 1.0, text = REPLY))
        compose.onNodeWithText(REPLY, useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("Copy").assertExists()
        compose.onNodeWithText("Select text").assertExists()
    }

    @Test
    fun `a long press on your own message opens the message menu`() {
        showRow(Message("u", Message.Role.USER, Message.Kind.TEXT, 1.0, text = REPLY))
        compose.onNodeWithText(REPLY, useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("Copy").assertExists()
        compose.onNodeWithText("Select text").assertExists()
    }

    @Test
    fun `Select text opens the raw text in its own dialog`() {
        showRow(Message("b", Message.Role.BOT, Message.Kind.TEXT, 1.0, text = REPLY))
        compose.onNodeWithText(REPLY, useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("Select text").performClick()
        compose.onNodeWithText("Touch and hold the text to select part of it.").assertExists()
    }

    @Test
    fun `a tap on an address in backticks opens it and a long press opens the menu`() {
        showRow(Message("b", Message.Role.BOT, Message.Kind.TEXT, 1.0, text = "`$ADDRESS`"))
        checkTapAndLongPress()
    }

    @Test
    fun `a tap on an address in your own message opens it and a long press opens the menu`() {
        showRow(Message("u", Message.Role.USER, Message.Kind.TEXT, 1.0, text = ADDRESS))
        checkTapAndLongPress()
    }

    @Test
    fun `your own message keeps its markdown as typed around a readable link`() {
        showRow(Message("u", Message.Role.USER, Message.Kind.TEXT, 1.0, text = "**Look** at `$ADDRESS`"))
        val node = compose.onNodeWithText("**Look** at `$ADDRESS`", useUnmergedTree = true)
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val input = results.single().layoutInput
        val link = input.text.getLinkAnnotations(0, input.text.length).single()
        assertEquals(ADDRESS, input.text.substring(link.start, link.end))
        assertEquals(input.style.color, link.item.styles?.style?.color)
        assertEquals(TextDecoration.Underline, link.item.styles?.style?.textDecoration)
    }

    private fun checkTapAndLongPress() {
        val text = compose.onNodeWithText(ADDRESS, useUnmergedTree = true)
        text.performTouchInput { longClick() }
        compose.onNodeWithText("Select text").assertExists()
        assertEquals(emptyList(), opened)
        compose.onNodeWithText("Select text").performClick()
        compose.onNodeWithText("Done").performClick()
        text.performTouchInput { click() }
        assertEquals(listOf(ADDRESS), opened)
    }

    private val opened = mutableListOf<String>()

    private fun showRow(message: Message) = show {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            MessageRow(chat, message, openLink = { url, _ -> opened += url })
        }
    }

    private fun show(content: @Composable () -> Unit) {
        val wiring = WiringScene(fleet = Fleet(listOf(bot), emptyList()))
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides wiring.environment) {
                CompanionTheme(darkTheme = false) { content() }
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val ADDRESS = "https://example.com/page"
        const val REPLY = "Run the check again, then send the March invoices to Dina."
    }
}

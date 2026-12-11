package bot.seira.companion.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Message
import bot.seira.companion.core.SeiraLookCatalog
import bot.seira.companion.core.UserBubbleTint
import bot.seira.companion.ui.theme.Seira
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file you attach sits in your own bubble. When the bubble takes the bot's
 * colour, the file card uses white ink on a dark scrim, not the theme ink.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class TintedAttachmentInkTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private val bot: Bot = bot()
    private val chat = Chat.BotChat(bot)
    private lateinit var scene: WiringScene
    private var themeInk = Color.Unspecified

    @Test
    fun `a tinted bubble draws the attachment in white, in the light theme`() {
        showAttachment(dark = false, tinted = true)
        assertEquals(Color.White, nameColor())
    }

    @Test
    fun `a tinted bubble draws the attachment in white, in the dark theme`() {
        showAttachment(dark = true, tinted = true)
        assertEquals(Color.White, nameColor())
    }

    @Test
    fun `a neutral bubble keeps the theme ink on the attachment, in the light theme`() {
        showAttachment(dark = false, tinted = false)
        assertEquals(themeInk, nameColor())
    }

    @Test
    fun `a neutral bubble keeps the theme ink on the attachment, in the dark theme`() {
        showAttachment(dark = true, tinted = false)
        assertEquals(themeInk, nameColor())
    }

    @Test
    fun `turning the switch off returns the attachment to the theme ink`() {
        showAttachment(dark = false, tinted = true)
        assertEquals(Color.White, nameColor())
        compose.runOnIdle { scene.environment.chatPreferences.setBotColorBubbles(false) }
        compose.waitForIdle()
        assertEquals(themeInk, nameColor())
    }

    @Test
    fun `Simple mode keeps the theme ink even with the switch on`() {
        showAttachment(dark = false, tinted = true)
        compose.runOnIdle { scene.environment.chatPreferences.setAdvancedMode(false) }
        compose.waitForIdle()
        assertEquals(themeInk, nameColor())
    }

    @Test
    fun `the dark scrim keeps white text above 4_5 to 1 on every bot colour`() {
        val scrim = AttachmentInk.OnTint.surface
        assertEquals(0f, scrim.red)
        for (name in SeiraLookCatalog.colorHex.keys) {
            val top = UserBubbleTint.fill(name).top
            fun shaded(shift: Int): Int = (((top shr shift) and 0xFF) * (1f - scrim.alpha)).toInt()
            val under = (shaded(16) shl 16) or (shaded(8) shl 8) or shaded(0)
            assertTrue(UserBubbleTint.contrastWithWhite(under) >= UserBubbleTint.MIN_CONTRAST, name)
        }
    }

    @Test
    fun `muted text on the bare tint stays at 4_5 to 1 on every bot colour`() {
        for (alpha in listOf(0.55f, 0.68f, 0.80f, 0.90f)) {
            assertEquals(Color.White, AttachmentInk.OnTint.muted(alpha))
        }
        for (name in SeiraLookCatalog.colorHex.keys) {
            val top = UserBubbleTint.fill(name).top
            assertTrue(UserBubbleTint.contrastWithWhite(top) >= UserBubbleTint.MIN_CONTRAST, name)
        }
    }

    private fun showAttachment(dark: Boolean, tinted: Boolean) {
        val message = Message(
            "u", Message.Role.USER, Message.Kind.TEXT, 1.0,
            text = "Please check this.\n<attached-file path=\"/files/report.md\" name=\"report.md\" />",
        )
        scene = WiringScene(fleet = Fleet(listOf(bot), emptyList()))
        scene.environment.chatPreferences.setAdvancedMode(tinted)
        scene.environment.chatPreferences.setBotColorBubbles(tinted)
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides scene.environment) {
                CompanionTheme(darkTheme = dark) {
                    themeInk = Seira.colors.ink
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { MessageRow(chat, message) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun nameColor(): Color {
        val node: SemanticsNodeInteraction = compose.onNodeWithText("report.md", useUnmergedTree = true)
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().layoutInput.style.color
    }
}

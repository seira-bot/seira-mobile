package bot.seira.companion.ui

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import bot.seira.companion.core.Chat
import bot.seira.companion.core.Fleet
import bot.seira.companion.ui.chat.composer.ComposerPlus
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The row of format buttons in the message box, and the row of the + sheet that opens it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class ComposerFormatRowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private val chat = Chat.BotChat(bot())
    private var draft by mutableStateOf("a big dog")

    @Before
    fun reduceMotion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun `the row is closed by default`() {
        showComposer()
        compose.onNodeWithTag("composer-format-row").assertDoesNotExist()
        compose.onNodeWithContentDescription("Bold").assertDoesNotExist()
    }

    @Test
    fun `each button has a label and is at least 48 dp square`() {
        showComposer(formatOpen = true)
        LABELS.forEach { label ->
            val bounds = compose.onNodeWithContentDescription(label).getBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp, "$label is ${bounds.width} by ${bounds.height}")
        }
    }

    @Test
    fun `a press formats the selection, keeps it and the focus, and a second press undoes it`() {
        showComposer(formatOpen = true)
        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        field.performTextInputSelection(TextRange(2, 5))

        compose.onNodeWithContentDescription("Bold").performClick()
        assertEquals("a **big** dog", draft)
        field.assertIsFocused()
        assertEquals(TextRange(4, 7), selection())

        compose.onNodeWithContentDescription("Bold").performClick()
        assertEquals("a big dog", draft)
        field.assertIsFocused()
        assertEquals(TextRange(2, 5), selection())
    }

    @Test
    fun `the buttons wait while dictation holds the field`() {
        showComposer(formatOpen = true, dictationLocked = true)
        LABELS.forEach { compose.onNodeWithContentDescription(it).assertIsNotEnabled() }
    }

    @Test
    fun `the sheet's Formatting row says what a tap does and reports it`() {
        var open by mutableStateOf(false)
        val actions = ComposerPlus.actions(chat, hasPendingApproval = false, canAddAttachment = true, hasCamera = true, offersSchedule = true)
        show {
            Box(Modifier.fillMaxSize()) {
                ChatPlusSheet(
                    open = true,
                    chat = chat,
                    actions = actions,
                    onDismiss = {},
                    onAction = { if (it == ChatActionId.FORMATTING) open = !open },
                    formatOpen = open,
                )
            }
        }
        compose.onNodeWithText("Show the format buttons", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Formatting").performClick()
        compose.waitForIdle()
        assertTrue(open)
        compose.onNodeWithText("Hide the format buttons", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a large upload says how far it is and can be cancelled`() {
        var cancelled = 0
        showComposer(uploadPercent = 42, onCancelUpload = { cancelled += 1 })

        compose.onNodeWithText("Sending… 42%", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()

        compose.runOnIdle { assertEquals(1, cancelled) }
    }

    private fun selection(): TextRange =
        compose.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    private fun showComposer(
        formatOpen: Boolean = false,
        dictationLocked: Boolean = false,
        uploadPercent: Int? = null,
        onCancelUpload: () -> Unit = {},
    ) = show {
        ChatComposer(
            name = chat.name,
            draft = draft,
            accessory = ComposerAccessory.NONE,
            commands = emptyList(),
            plusOpen = false,
            dictationListening = false,
            dictationLocked = dictationLocked,
            dictationError = null,
            onTogglePlus = {},
            onDraftChange = { draft = it },
            onToggleDictation = {},
            onSend = {},
            onToggleHud = {},
            onCloseHud = {},
            onSelectCommand = {},
            chips = emptyList(),
            onSelectChip = {},
            attachments = emptyList(),
            sending = uploadPercent != null,
            uploadPercent = uploadPercent,
            onCancelUpload = onCancelUpload,
            preparing = false,
            busy = false,
            engineCanSteer = false,
            questionAsker = null,
            queuedSends = emptyList(),
            steering = false,
            onSteer = null,
            onCancelQueued = {},
            onEditQueued = {},
            openingFileName = null,
            attachmentError = null,
            onRemoveAttachment = {},
            onDismissError = {},
            mentions = emptyList(),
            mentionBots = emptyList(),
            onSelectMention = {},
            stoppable = false,
            onStop = {},
            formatOpen = formatOpen,
        )
    }

    private fun show(content: @Composable () -> Unit) {
        val wiring = WiringScene(fleet = Fleet(listOf(chat.bot), emptyList()))
        compose.setContent {
            CompositionLocalProvider(LocalCompanion provides wiring.environment) {
                CompanionTheme(darkTheme = false) { content() }
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        val LABELS = listOf("Bold", "Italic", "Code", "Code block", "Quote", "List", "Link")
    }
}

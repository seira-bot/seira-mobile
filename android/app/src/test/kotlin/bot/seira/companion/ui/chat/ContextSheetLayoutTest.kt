package bot.seira.companion.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import bot.seira.companion.R
import bot.seira.companion.core.ContextReport
import bot.seira.companion.core.ContextTarget
import bot.seira.companion.ui.CompanionTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Issue #758: the meter filled the whole sheet height and drew a vertical bar. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ContextSheetLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale { override val scaleFactor = 0f },
    )

    private fun show(percent: Int, darkTheme: Boolean) {
        compose.setContent {
            CompanionTheme(darkTheme = darkTheme) {
                ContextSheet(
                    meter = ContextMeter(percent, percent * 2_000L, 200_000L),
                    phase = CompactPhase.IDLE,
                    canCompact = true,
                    onCompact = {},
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun startFreshRequiresConfirmationEvenWithoutBreakdownRows() {
        var starts = 0
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                ContextSheet(
                    meter = ContextMeter(42, 84_000, 200_000),
                    phase = CompactPhase.IDLE,
                    canCompact = true,
                    onCompact = {},
                    onDismiss = {},
                    report = ContextReport("selected", null),
                    canStartFresh = true,
                    onStartFresh = { starts++ },
                )
            }
        }
        compose.onNodeWithText("42%").assertIsDisplayed()
        compose.onNodeWithTag(CONTEXT_FRESH_TAG).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, starts) }
        compose.onNodeWithText(compose.activity.getString(R.string.bot_action_cancel)).performClick()
        compose.onNodeWithTag(CONTEXT_FRESH_CONFIRM_TAG).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, starts) }
        compose.onNodeWithTag(CONTEXT_FRESH_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(CONTEXT_FRESH_CONFIRM_TAG).performClick()
        compose.runOnIdle { assertEquals(1, starts) }
    }

    @Test
    fun compactFeedbackBelongsToOneTarget() {
        val thread = mutableStateOf("first")
        lateinit var phase: MutableState<CompactPhase>
        compose.setContent {
            val target = ContextTarget.from("bot", thread.value, false, emptyList())
            val current = rememberCompactPhase(target)
            phase = current
            CompanionTheme(darkTheme = false) {
                ContextSheet(
                    meter = ContextMeter(40, 80_000, 200_000),
                    phase = current.value,
                    canCompact = true,
                    onCompact = {},
                    onDismiss = {},
                )
            }
        }
        val first = compose.runOnIdle { phase }
        compose.runOnIdle { first.value = CompactPhase.FAILED }
        val failure = compose.activity.getString(R.string.chat3_context_failed)
        compose.onNodeWithText(failure).assertIsDisplayed()
        compose.runOnIdle { thread.value = "second" }
        compose.onNodeWithText(failure).assertDoesNotExist()
        compose.runOnIdle { first.value = CompactPhase.DONE }
        compose.runOnIdle { assertEquals(CompactPhase.IDLE, phase.value) }
    }

    @Test
    fun pendingActionsDisableBothButtons() {
        compose.setContent {
            CompanionTheme(darkTheme = false) {
                ContextSheet(
                    meter = ContextMeter(40, 80_000, 200_000),
                    phase = CompactPhase.WORKING,
                    canCompact = true,
                    onCompact = {},
                    onDismiss = {},
                    report = ContextReport("selected", null),
                    canStartFresh = true,
                )
            }
        }
        compose.onNodeWithTag(CONTEXT_FRESH_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(CONTEXT_COMPACT_TAG).assertIsNotEnabled()
    }

    @Test
    fun unsupportedHostsKeepOnlyCompact() {
        show(percent = 42, darkTheme = false)
        compose.onNodeWithTag(CONTEXT_FRESH_TAG).assertDoesNotExist()
        compose.onNodeWithTag(CONTEXT_COMPACT_TAG).assertIsDisplayed()
    }

    private fun assertThinBar() {
        val track = compose.onNodeWithTag(CONTEXT_METER_TAG, useUnmergedTree = true).getBoundsInRoot()
        val fill = compose.onNodeWithTag(CONTEXT_METER_FILL_TAG, useUnmergedTree = true).getBoundsInRoot()

        assertEquals(10f, track.height.value, 0.5f)
        assertEquals(10f, fill.height.value, 0.5f)
        assertTrue(track.width > track.height * 10, "track is ${track.width} wide")
        assertEquals(track.top.value, fill.top.value, 0.5f)
    }

    @Test
    fun `the meter is a thin horizontal bar in light mode`() {
        show(percent = 4, darkTheme = false)
        assertThinBar()
    }

    @Test
    fun `the meter is a thin horizontal bar in dark mode`() {
        show(percent = 4, darkTheme = true)
        assertThinBar()
    }

    @Test
    fun `the fill width follows the percent`() {
        show(percent = 42, darkTheme = false)
        val track = compose.onNodeWithTag(CONTEXT_METER_TAG, useUnmergedTree = true).getBoundsInRoot()
        val fill = compose.onNodeWithTag(CONTEXT_METER_FILL_TAG, useUnmergedTree = true).getBoundsInRoot()

        val share = fill.width.value / track.width.value
        assertTrue(abs(share - 0.42f) < 0.02f, "fill share is $share")
        assertEquals(10f, fill.height.value, 0.5f)
    }
}

package bot.seira.companion.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback

/** Opens the menu of the message a text sits in, or null outside a message. */
internal val LocalMessageMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * For a text with links in a message. Compose consumes the press on a link, so the long press of the row
 * never starts there; this opens the message menu instead, and the link does not open on release.
 */
@Composable
internal fun messageMenuOverLinks(): Modifier {
    val menu = LocalMessageMenu.current ?: return Modifier
    val openMenu by rememberUpdatedState(menu)
    val haptics by rememberUpdatedState(LocalHapticFeedback.current)
    return Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!down.isConsumed) return@awaitEachGesture
            val held = try {
                withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                false
            } catch (_: PointerEventTimeoutCancellationException) {
                true
            }
            if (!held) return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            openMenu()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

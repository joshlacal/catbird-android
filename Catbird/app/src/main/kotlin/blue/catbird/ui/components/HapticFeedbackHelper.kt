package blue.catbird.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import blue.catbird.theme.LocalAccessibilityPreferences

/**
 * Helper providing tactile micro-interaction haptic feedback.
 */
class HapticFeedbackController(
    private val hapticFeedback: HapticFeedback,
    private val hapticsDisabled: Boolean = false,
) {
    fun performTap() {
        if (!hapticsDisabled) {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun performLongPress() {
        if (!hapticsDisabled) {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    fun performSuccess() {
        if (!hapticsDisabled) {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
}

@Composable
fun rememberHapticFeedbackController(
    hapticsDisabled: Boolean = LocalAccessibilityPreferences.current.hapticsDisabled,
): HapticFeedbackController {
    val hapticFeedback = LocalHapticFeedback.current
    return remember(hapticFeedback, hapticsDisabled) {
        HapticFeedbackController(hapticFeedback, hapticsDisabled)
    }
}

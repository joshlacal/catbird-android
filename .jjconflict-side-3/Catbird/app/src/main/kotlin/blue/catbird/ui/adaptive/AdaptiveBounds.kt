package blue.catbird.ui.adaptive

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Standard Material 3 adaptive dimension bounds for Catbird.
 */
object AdaptiveDimensions {
    /**
     * Maximum width for single-column content (feeds, threads, profile feed, search results).
     * 680dp corresponds to optimal reading measure (60-75 characters per line).
     */
    val MaxContentWidth: Dp = 680.dp

    /**
     * Maximum width for modal dialogs.
     */
    val MaxDialogWidth: Dp = 560.dp

    /**
     * Maximum width for bottom sheets in expanded landscape/tablet mode.
     */
    val MaxSheetWidth: Dp = 640.dp
}

/**
 * Constrains a content container to a maximum width of [maxWidth] (default 680dp)
 * and centers it horizontally within wide viewports (expanded tablets and desktops).
 */
fun Modifier.adaptiveContentWidth(
    maxWidth: Dp = AdaptiveDimensions.MaxContentWidth,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
): Modifier = this
    .fillMaxSize()
    .wrapContentWidth(alignment)
    .widthIn(max = maxWidth)

/**
 * Centers and clamps non-full-height containers (e.g. headers, tab bars) to [maxWidth].
 */
fun Modifier.adaptiveContainerWidth(
    maxWidth: Dp = AdaptiveDimensions.MaxContentWidth,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
): Modifier = this
    .wrapContentWidth(alignment)
    .widthIn(max = maxWidth)

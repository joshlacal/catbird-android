package blue.catbird.ui.adaptive

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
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

    /**
     * Maximum height for single image embeds in feeds to prevent tall portrait images
     * from monopolizing the viewport on tablets, landscape, and large displays.
     */
    val MaxSingleImageHeight: Dp = 480.dp
}

/**
 * Calculates a responsive maximum height for single image embeds.
 * In standard portrait viewports, caps at [AdaptiveDimensions.MaxSingleImageHeight] (480dp).
 * On short or landscape viewports (e.g. landscape phone where screenHeightDp is ~360-400dp),
 * scales down to [maxFractionOfScreenHeight] (default 65%) of the viewport height,
 * ensuring the post card header and engagement actions remain visible without monopolizing the screen.
 */
@Composable
fun rememberResponsiveSingleImageMaxHeight(
    maxHeight: Dp = AdaptiveDimensions.MaxSingleImageHeight,
    maxFractionOfScreenHeight: Float = 0.65f,
): Dp {
    // Window container height (not whole-screen), so split-screen windows get their own bound.
    val windowHeight =
        with(LocalDensity.current) {
            LocalWindowInfo.current.containerSize.height
                .toDp()
        }
    return remember(windowHeight, maxHeight, maxFractionOfScreenHeight) {
        // Before the first layout the container is unmeasured (0); do not collapse images then.
        if (windowHeight <= 0.dp) maxHeight else minOf(maxHeight, windowHeight * maxFractionOfScreenHeight)
    }
}

/**
 * Constrains a single image embed to a responsive maximum height and fills available width.
 */
fun Modifier.adaptiveSingleImageBounds(maxHeight: Dp = AdaptiveDimensions.MaxSingleImageHeight): Modifier =
    this
        .fillMaxWidth()
        .heightIn(max = maxHeight)

/**
 * Constrains a modal bottom sheet container or its content to [maxWidth] (default 640dp)
 * and centers it horizontally within wide viewports (expanded tablets and foldables).
 */
fun Modifier.adaptiveSheetWidth(
    maxWidth: Dp = AdaptiveDimensions.MaxSheetWidth,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
): Modifier =
    this
        .fillMaxWidth()
        .wrapContentWidth(alignment)
        .widthIn(max = maxWidth)

/**
 * Constrains a modal dialog container or content to [maxWidth] (default 560dp)
 * and centers it horizontally within wide viewports.
 */
fun Modifier.adaptiveDialogWidth(
    maxWidth: Dp = AdaptiveDimensions.MaxDialogWidth,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
): Modifier =
    this
        .fillMaxWidth()
        .wrapContentWidth(alignment)
        .widthIn(max = maxWidth)

/**
 * Constrains a content container to a maximum width of [maxWidth] (default 680dp)
 * and centers it horizontally within wide viewports (expanded tablets and desktops).
 */
fun Modifier.adaptiveContentWidth(
    maxWidth: Dp = AdaptiveDimensions.MaxContentWidth,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
): Modifier =
    this
        .fillMaxSize()
        .wrapContentWidth(alignment)
        .widthIn(max = maxWidth)

/**
 * Centers and clamps non-full-height containers (e.g. headers, tab bars) to [maxWidth].
 */
fun Modifier.adaptiveContainerWidth(
    maxWidth: Dp = AdaptiveDimensions.MaxContentWidth,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
): Modifier =
    this
        .wrapContentWidth(alignment)
        .widthIn(max = maxWidth)

package blue.catbird.feature.composer

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.delight.isSystemReduceMotionEnabled
import java.util.Locale

private val VideoScrubberThumbShadow = Color(0xFF171C21)
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L

internal fun formatVideoDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSeconds = durationMs / MILLIS_PER_SECOND
    val minutes = totalSeconds / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

internal fun formatVideoTimecode(positionMs: Long): String {
    val safeMs = positionMs.coerceAtLeast(0L)
    val totalSeconds = safeMs / MILLIS_PER_SECOND
    val minutes = totalSeconds / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

internal fun formatVideoTimecodeLabel(
    elapsedMs: Long,
    durationMs: Long,
    showElapsed: Boolean,
): String {
    val totalLabel = formatVideoDuration(durationMs)
    return when {
        totalLabel.isEmpty() -> ""
        !showElapsed -> totalLabel
        else -> "${formatVideoTimecode(elapsedMs.coerceIn(0L, durationMs))} / $totalLabel"
    }
}

@Composable
internal fun ComposerVideoScrubber(
    progress: Float,
    durationMs: Long,
    isScrubbing: Boolean,
    onScrubStart: () -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val reduceMotion =
        LocalAccessibilityPreferences.current.reduceMotion ||
            isSystemReduceMotionEnabled(LocalContext.current)
    val density = LocalDensity.current
    val horizontalPaddingPx = remember(density) { with(density) { 12.dp.toPx() } }
    val activeTrackColor = MaterialTheme.colorScheme.primary
    val inactiveTrackColor = Color.White.copy(alpha = 0.35f)
    val thumbColor = Color.White
    val thumbRadius by
        animateDpAsState(
            targetValue = if (isScrubbing) 8.dp else 6.5.dp,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "scrubberThumbRadius",
        )
    val effectiveThumbRadius = if (reduceMotion) (if (isScrubbing) 8.dp else 6.5.dp) else thumbRadius

    val currentProgress by rememberUpdatedState(clampedProgress)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnSeek by rememberUpdatedState(onSeekToFraction)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)

    fun xToFraction(
        x: Float,
        totalWidthPx: Int,
    ): Float {
        val trackWidth = (totalWidthPx - horizontalPaddingPx * 2f).coerceAtLeast(1f)
        return ((x - horizontalPaddingPx) / trackWidth).coerceIn(0f, 1f)
    }

    val accessibilityState =
        if (durationMs > 0L) {
            val elapsedMs = (clampedProgress * durationMs).toLong()
            "${formatVideoTimecode(elapsedMs)} of ${formatVideoDuration(durationMs)}"
        } else {
            "${(clampedProgress * 100).toInt()}%"
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Video playback position"
                    stateDescription = accessibilityState
                    progressBarRangeInfo = ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
                    setProgress(label = "Seek video") { targetValue ->
                        currentOnSeek(targetValue.coerceIn(0f, 1f))
                        true
                    }
                }.pointerInput(horizontalPaddingPx) {
                    detectTapGestures { offset ->
                        if (size.width > 0) {
                            val target = xToFraction(offset.x, size.width)
                            currentOnScrubStart()
                            currentOnScrubEnd(target)
                        }
                    }
                }.pointerInput(horizontalPaddingPx) {
                    var lastDragFraction = currentProgress
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            if (size.width > 0) {
                                currentOnScrubStart()
                                lastDragFraction = xToFraction(startOffset.x, size.width)
                                currentOnSeek(lastDragFraction)
                            }
                        },
                        onDragEnd = {
                            currentOnScrubEnd(lastDragFraction)
                        },
                        onDragCancel = {
                            currentOnScrubEnd(lastDragFraction)
                        },
                        onHorizontalDrag = { change, _ ->
                            if (size.width > 0) {
                                change.consume()
                                lastDragFraction = xToFraction(change.position.x, size.width)
                                currentOnSeek(lastDragFraction)
                            }
                        },
                    )
                }.testTag("video_scrubber"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(48.dp),
        ) {
            val trackStartX = horizontalPaddingPx
            val trackEndX = (size.width - horizontalPaddingPx).coerceAtLeast(trackStartX)
            val trackWidth = (trackEndX - trackStartX).coerceAtLeast(0f)
            val trackHeight = 4.dp.toPx()
            val centerY = size.height / 2f
            val cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            drawRoundRect(
                color = inactiveTrackColor,
                topLeft = Offset(trackStartX, centerY - trackHeight / 2f),
                size = Size(trackWidth, trackHeight),
                cornerRadius = cornerRadius,
            )

            val filledWidth = trackWidth * clampedProgress
            if (filledWidth > 0f) {
                drawRoundRect(
                    color = activeTrackColor,
                    topLeft = Offset(trackStartX, centerY - trackHeight / 2f),
                    size = Size(filledWidth, trackHeight),
                    cornerRadius = cornerRadius,
                )
            }

            val thumbX = trackStartX + filledWidth
            drawCircle(
                color = VideoScrubberThumbShadow.copy(alpha = 0.45f),
                radius = effectiveThumbRadius.toPx() + 1.5.dp.toPx(),
                center = Offset(thumbX, centerY),
            )
            drawCircle(
                color = thumbColor,
                radius = effectiveThumbRadius.toPx(),
                center = Offset(thumbX, centerY),
            )
        }
    }
}

package blue.catbird.ui.video

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import blue.catbird.theme.CatbirdMotion
import blue.catbird.ui.components.isHighContrastOverlayEnabled
import blue.catbird.ui.components.rememberHapticFeedbackController
import java.util.Locale

private const val BOUNDARY_SNAP_EPSILON = 0.005f

@Stable
data class PlaybackPositionState(
    val positionMs: Long,
    val durationMs: Long,
)

/**
 * Formats a media duration or playback position in milliseconds as `m:ss` (or `h:mm:ss` when >= 1 hour).
 */
fun formatVideoTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * Computes the scrub fraction in `[0f, 1f]` for [positionMs] within [durationMs].
 */
fun scrubFractionForPosition(
    positionMs: Long,
    durationMs: Long,
): Float {
    if (durationMs <= 0L) return 0f
    return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Computes the seek target in milliseconds for a scrub [fraction] in `[0f, 1f]`.
 */
fun scrubPositionForFraction(
    fraction: Float,
    durationMs: Long,
): Long {
    if (durationMs <= 0L || fraction.isNaN()) return 0L
    return (fraction.coerceIn(0f, 1f) * durationMs).toLong().coerceIn(0L, durationMs)
}

/**
 * Observes a Media3 [Player]'s position and duration at display frame cadence while [isActive]
 * and not currently [isScrubbing], avoiding coarse 500 ms stepping.
 */
@Composable
fun rememberPlaybackPositionState(
    player: Player,
    isActive: Boolean,
    isScrubbing: Boolean = false,
): PlaybackPositionState {
    var positionMs by remember(player) { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var durationMs by remember(player) { mutableLongStateOf(player.duration.coerceAtLeast(0L)) }

    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                        durationMs = player.duration.coerceAtLeast(0L)
                        if (!isScrubbing) {
                            positionMs = player.currentPosition.coerceAtLeast(0L)
                        }
                    }
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    if (!isScrubbing) {
                        positionMs = player.currentPosition.coerceAtLeast(0L)
                    }
                }
            }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, isActive, isScrubbing) {
        if (!isScrubbing) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
        }
        while (isActive && !isScrubbing) {
            withFrameMillis {
                val nextPos = player.currentPosition.coerceAtLeast(0L)
                val nextDur = player.duration.coerceAtLeast(0L)
                if (nextPos != positionMs) positionMs = nextPos
                if (nextDur != durationMs) durationMs = nextDur
            }
        }
    }

    return PlaybackPositionState(
        positionMs = positionMs,
        durationMs = durationMs,
    )
}

/**
 * Tabular-numeral (`tnum`) timecode text that prevents horizontal jitter as digits tick.
 */
@Composable
fun VideoTimecodeText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    style: TextStyle = MaterialTheme.typography.labelMedium,
) {
    Text(
        text = text,
        color = color,
        style = style.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
        modifier = modifier,
    )
}

/**
 * Tactile, accessible 48 dp video scrub rail with deferred seek on drag release,
 * boundary-snap haptic feedback, TalkBack progress semantics, and high-contrast track support.
 */
@Composable
fun VideoScrubBar(
    positionMs: Long,
    durationMs: Long,
    onSeekFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = durationMs > 0L,
    contentDescription: String = "Seek video",
    activeTrackColor: Color = MaterialTheme.colorScheme.primary,
    inactiveTrackColor: Color = Color.White.copy(alpha = 0.30f),
    thumbColor: Color = activeTrackColor,
    thumbRingColor: Color = Color.White,
    onScrubPreview: ((Long) -> Unit)? = null,
    onScrubbingChanged: ((Boolean) -> Unit)? = null,
) {
    val highContrast = isHighContrastOverlayEnabled()
    val hapticController = rememberHapticFeedbackController()

    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentOnSeekFinished by rememberUpdatedState(onSeekFinished)
    val currentOnScrubPreview by rememberUpdatedState(onScrubPreview)
    val currentOnScrubbingChanged by rememberUpdatedState(onScrubbingChanged)
    val currentHapticController by rememberUpdatedState(hapticController)

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var trackWidthPx by remember { mutableIntStateOf(0) }
    var lastBoundarySnap by remember { mutableIntStateOf(0) } // -1 = start, 1 = end, 0 = middle

    val displayFraction = if (isScrubbing) scrubFraction else scrubFractionForPosition(positionMs, durationMs)
    val displayedPositionMs = if (isScrubbing) scrubPositionForFraction(scrubFraction, durationMs) else positionMs

    val thumbRadius by animateDpAsState(
        targetValue = if (isScrubbing) 9.dp else 7.dp,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "videoScrubThumbRadius",
    )
    val trackHeight by animateDpAsState(
        targetValue = if (isScrubbing) 6.dp else 4.dp,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "videoScrubTrackHeight",
    )

    val resolvedInactiveTrackColor = if (highContrast) MaterialTheme.colorScheme.inverseSurface else inactiveTrackColor
    val highContrastBorderColor = MaterialTheme.colorScheme.inverseOnSurface
    val stateDesc = "${formatVideoTime(displayedPositionMs)} of ${formatVideoTime(durationMs)}"
    val canScrub = enabled && durationMs > 0L

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .onSizeChanged { trackWidthPx = it.width }
                .semantics(mergeDescendants = true) {
                    this.contentDescription = contentDescription
                    this.stateDescription = stateDesc
                    this.progressBarRangeInfo = ProgressBarRangeInfo(current = displayFraction, range = 0f..1f)
                    if (canScrub) {
                        setProgress { targetFraction ->
                            val targetMs = scrubPositionForFraction(targetFraction, currentDurationMs)
                            currentOnSeekFinished(targetMs)
                            true
                        }
                    }
                }.pointerInput(canScrub, durationMs) {
                    if (!canScrub) return@pointerInput
                    detectTapGestures { offset ->
                        val fraction = scrubFractionForOffsetX(offset.x, trackWidthPx)
                        val targetMs = scrubPositionForFraction(fraction, currentDurationMs)
                        currentHapticController.performTap()
                        currentOnScrubPreview?.invoke(targetMs)
                        currentOnSeekFinished(targetMs)
                    }
                }.pointerInput(canScrub, durationMs) {
                    if (!canScrub) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            isScrubbing = true
                            lastBoundarySnap = 0
                            val fraction = scrubFractionForOffsetX(startOffset.x, trackWidthPx)
                            scrubFraction = fraction
                            currentOnScrubbingChanged?.invoke(true)
                            currentOnScrubPreview?.invoke(scrubPositionForFraction(fraction, currentDurationMs))
                            lastBoundarySnap = nextBoundarySnap(fraction, lastBoundarySnap, currentHapticController::performTap)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val fraction = scrubFractionForOffsetX(change.position.x, trackWidthPx)
                            scrubFraction = fraction
                            currentOnScrubPreview?.invoke(scrubPositionForFraction(fraction, currentDurationMs))
                            lastBoundarySnap = nextBoundarySnap(fraction, lastBoundarySnap, currentHapticController::performTap)
                        },
                        onDragEnd = {
                            val targetMs = scrubPositionForFraction(scrubFraction, currentDurationMs)
                            isScrubbing = false
                            lastBoundarySnap = 0
                            currentOnScrubbingChanged?.invoke(false)
                            currentOnSeekFinished(targetMs)
                        },
                        onDragCancel = {
                            isScrubbing = false
                            lastBoundarySnap = 0
                            currentOnScrubbingChanged?.invoke(false)
                        },
                    )
                },
    ) {
        VideoScrubTrackCanvas(
            displayFraction = displayFraction,
            trackHeight = trackHeight,
            thumbRadius = thumbRadius,
            highContrast = highContrast,
            activeTrackColor = activeTrackColor,
            inactiveTrackColor = resolvedInactiveTrackColor,
            thumbColor = thumbColor,
            thumbRingColor = thumbRingColor,
            highContrastBorderColor = highContrastBorderColor,
        )
    }
}

private fun scrubFractionForOffsetX(
    x: Float,
    trackWidthPx: Int,
): Float {
    if (trackWidthPx <= 0) return 0f
    return (x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
}

private fun nextBoundarySnap(
    fraction: Float,
    previousBoundary: Int,
    onBoundarySnap: () -> Unit,
): Int {
    val boundary =
        when {
            fraction <= BOUNDARY_SNAP_EPSILON -> -1
            fraction >= 1f - BOUNDARY_SNAP_EPSILON -> 1
            else -> 0
        }
    if (boundary != 0 && boundary != previousBoundary) {
        onBoundarySnap()
    }
    return boundary
}

@Composable
private fun VideoScrubTrackCanvas(
    displayFraction: Float,
    trackHeight: androidx.compose.ui.unit.Dp,
    thumbRadius: androidx.compose.ui.unit.Dp,
    highContrast: Boolean,
    activeTrackColor: Color,
    inactiveTrackColor: Color,
    thumbColor: Color,
    thumbRingColor: Color,
    highContrastBorderColor: Color,
) {
    Canvas(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 24.dp),
    ) {
        val trackHeightPx = trackHeight.toPx()
        val thumbRadiusPx = thumbRadius.toPx()
        val ringStrokePx = if (highContrast) 2.dp.toPx() else 1.5.dp.toPx()
        val centerY = size.height / 2f
        val trackLeft = thumbRadiusPx
        val trackRight = (size.width - thumbRadiusPx).coerceAtLeast(trackLeft)
        val usableWidth = (trackRight - trackLeft).coerceAtLeast(0f)
        val trackTop = centerY - trackHeightPx / 2f
        val cornerRadius = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)

        drawRoundRect(
            color = inactiveTrackColor,
            topLeft = Offset(trackLeft, trackTop),
            size = Size(usableWidth, trackHeightPx),
            cornerRadius = cornerRadius,
        )

        if (highContrast) {
            drawRoundRect(
                color = highContrastBorderColor,
                topLeft = Offset(trackLeft, trackTop),
                size = Size(usableWidth, trackHeightPx),
                cornerRadius = cornerRadius,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        val activeWidth = (usableWidth * displayFraction).coerceIn(0f, usableWidth)
        if (activeWidth > 0f) {
            drawRoundRect(
                color = activeTrackColor,
                topLeft = Offset(trackLeft, trackTop),
                size = Size(activeWidth, trackHeightPx),
                cornerRadius = cornerRadius,
            )
        }

        val thumbCenterX = trackLeft + activeWidth
        drawCircle(
            color = thumbColor,
            radius = thumbRadiusPx,
            center = Offset(thumbCenterX, centerY),
        )
        drawCircle(
            color = if (highContrast) highContrastBorderColor else thumbRingColor,
            radius = thumbRadiusPx,
            center = Offset(thumbCenterX, centerY),
            style = Stroke(width = ringStrokePx),
        )
    }
}

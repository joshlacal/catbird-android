package blue.catbird.feature.chat.voice

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import blue.catbird.R
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.CatbirdMotionSpecs
import blue.catbird.theme.LocalAccessibilityPreferences
import kotlin.math.roundToInt

private const val PULSE_DURATION_MS = 700
private const val BUBBLE_WAVEFORM_BARS = 30
private const val RECORDER_WAVEFORM_BARS = 28
internal const val BUBBLE_INACTIVE_BAR_ALPHA = 0.72f
internal const val RECORDER_INACTIVE_BAR_ALPHA = 0.75f
private const val THUMB_RESTING_RADIUS_DP = 5f
private const val THUMB_DRAG_SCALE = 1.6f
private const val THUMB_HALO_SCALE = 1.65f
private const val THUMB_HALO_ALPHA = 0.25f

/**
 * Accessible >=48dp microphone button shown when the chat composer text field is empty.
 * Tap starts a locked recording session; long-press starts hold-to-record.
 */
@Composable
fun VoiceRecordButton(
    enabled: Boolean,
    onTapRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.voice_record_action)
    FilledIconButton(
        onClick = onTapRecord,
        enabled = enabled,
        modifier = modifier.size(48.dp).semantics { contentDescription = label },
        shape = CircleShape,
        colors =
            IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            ),
    ) {
        Icon(Icons.Default.Mic, contentDescription = null)
    }
}

/**
 * Inline voice recorder bar replacing `MessageInputBar` during active recording,
 * pre-send review, encryption/upload, or retryable send failure.
 * Honors [LocalAccessibilityPreferences.reduceMotion] and maintains >=48dp controls.
 */
@Composable
fun VoiceRecorderBar(
    state: VoiceRecordingState,
    onCancel: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    previewState: VoicePreviewPlaybackState = VoicePreviewPlaybackState(),
    onStopForReview: () -> Unit = {},
    onTogglePreviewPlayPause: () -> Unit = {},
    onSeekPreview: (Float) -> Unit = {},
    onRetrySend: () -> Unit = {},
) {
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (state) {
            is VoiceRecordingState.Recording -> {
                VoiceRecordingRow(
                    state = state,
                    reduceMotion = reduceMotion,
                    onCancel = onCancel,
                    onStopForReview = onStopForReview,
                    onSend = onSend,
                )
            }

            is VoiceRecordingState.Reviewing -> {
                if (state.isMaxDurationReached) {
                    Text(
                        text = stringResource(R.string.voice_max_duration_reached),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
                VoiceReviewRow(
                    durationMs = state.durationMs,
                    waveformSamples = state.waveformSamples,
                    previewState = previewState,
                    onDiscard = onCancel,
                    onTogglePlayPause = onTogglePreviewPlayPause,
                    onSeek = onSeekPreview,
                    trailingAction = {
                        val sendDesc = stringResource(R.string.voice_send_recording)
                        FilledIconButton(
                            onClick = onSend,
                            modifier = Modifier.size(48.dp).semantics { contentDescription = sendDesc },
                            shape = CircleShape,
                            colors =
                                IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                        }
                    },
                )
            }

            VoiceRecordingState.Processing -> {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (reduceMotion) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            CircularWavyProgressIndicator(
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.voice_encrypting),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is VoiceRecordingState.SendFailed -> {
                Text(
                    text = state.errorMessage.ifBlank { stringResource(R.string.voice_send_failed) },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                VoiceReviewRow(
                    durationMs = state.durationMs,
                    waveformSamples = state.waveformSamples,
                    previewState = previewState,
                    onDiscard = onCancel,
                    onTogglePlayPause = onTogglePreviewPlayPause,
                    onSeek = onSeekPreview,
                    trailingAction = {
                        val retryDesc = stringResource(R.string.voice_retry_send_cd)
                        Button(
                            onClick = onRetrySend,
                            modifier =
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { contentDescription = retryDesc },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.voice_retry_send),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    },
                )
            }

            VoiceRecordingState.Idle, is VoiceRecordingState.Error -> Unit
        }
    }
}

@Composable
private fun VoiceRecordingRow(
    state: VoiceRecordingState.Recording,
    reduceMotion: Boolean,
    onCancel: () -> Unit,
    onStopForReview: () -> Unit,
    onSend: () -> Unit,
) {
    val recordingWaveformDesc = stringResource(R.string.voice_waveform_recording_label)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val cancelDesc = stringResource(R.string.voice_cancel_recording)
        IconButton(
            onClick = onCancel,
            modifier = Modifier.size(48.dp).semantics { contentDescription = cancelDesc },
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        }

        val indicatorAlpha =
            if (reduceMotion) {
                1f
            } else {
                val transition = rememberInfiniteTransition(label = "voiceRecordingPulse")
                val animated by transition.animateFloat(
                    initialValue = 1f,
                    targetValue = 0.3f,
                    animationSpec = CatbirdMotionSpecs.ambientPulse(durationMillis = PULSE_DURATION_MS),
                    label = "voiceRecordingDotAlpha",
                )
                animated
            }

        Box(
            modifier =
                Modifier
                    .size(10.dp)
                    .alpha(indicatorAlpha)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error),
        )

        Text(
            text = formatVoiceDuration(state.elapsedMs),
            style =
                MaterialTheme.typography.labelLarge.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold,
                ),
            color = MaterialTheme.colorScheme.onSurface,
        )

        WaveformCanvas(
            bars = normalizeWaveform(state.waveformSamples, targetBars = RECORDER_WAVEFORM_BARS),
            progress = 1f,
            activeColor = MaterialTheme.colorScheme.primary,
            inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = RECORDER_INACTIVE_BAR_ALPHA),
            modifier =
                Modifier
                    .weight(1f)
                    .height(28.dp)
                    .semantics {
                        contentDescription = recordingWaveformDesc
                    },
        )

        val stopDesc = stringResource(R.string.voice_stop_recording)
        FilledIconButton(
            onClick = onStopForReview,
            modifier = Modifier.size(48.dp).semantics { contentDescription = stopDesc },
            shape = CircleShape,
            colors =
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
        ) {
            Icon(Icons.Default.Stop, contentDescription = null)
        }

        val sendDesc = stringResource(R.string.voice_send_recording)
        FilledIconButton(
            onClick = onSend,
            modifier = Modifier.size(48.dp).semantics { contentDescription = sendDesc },
            shape = CircleShape,
            colors =
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
        }
    }
}

@Composable
private fun VoiceReviewRow(
    durationMs: Long,
    waveformSamples: List<Float>,
    previewState: VoicePreviewPlaybackState,
    onDiscard: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    trailingAction: @Composable () -> Unit,
) {
    val discardDesc = stringResource(R.string.voice_discard_recording)
    val playPauseDesc =
        stringResource(
            if (previewState.isPlaying) R.string.voice_preview_pause else R.string.voice_preview_play,
        )
    val waveformBars =
        remember(waveformSamples) {
            normalizeWaveform(waveformSamples, targetBars = RECORDER_WAVEFORM_BARS)
        }
    val progress = previewState.progress.coerceIn(0f, 1f)
    val displayDurationMs =
        if (previewState.isPlaying || previewState.positionMs > 0L) {
            previewState.positionMs
        } else {
            durationMs
        }
    val waveformSeekDesc =
        stringResource(
            R.string.voice_waveform_seek_label,
            formatVoiceDuration(positionMsForProgress(durationMs, progress)),
            formatVoiceDuration(durationMs),
        )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledIconButton(
            onClick = onDiscard,
            modifier = Modifier.size(48.dp).semantics { contentDescription = discardDesc },
            shape = CircleShape,
            colors =
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
        ) {
            Icon(Icons.Default.Delete, contentDescription = null)
        }

        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier.size(48.dp).semantics { contentDescription = playPauseDesc },
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (previewState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            WaveformCanvas(
                bars = waveformBars,
                progress = progress,
                activeColor = MaterialTheme.colorScheme.primary,
                inactiveColor = MaterialTheme.colorScheme.outlineVariant,
                modifier =
                    Modifier
                        .weight(1f)
                        .height(28.dp)
                        .semantics {
                            contentDescription = waveformSeekDesc
                            progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                        }.pointerInput(onSeek) {
                            detectTapGestures { offset ->
                                if (size.width > 0) {
                                    onSeek((offset.x / size.width).coerceIn(0f, 1f))
                                }
                            }
                        }.pointerInput(onSeek) {
                            detectHorizontalDragGestures { change, _ ->
                                if (size.width > 0) {
                                    change.consume()
                                    onSeek((change.position.x / size.width).coerceIn(0f, 1f))
                                }
                            }
                        },
            )

            Text(
                text = formatVoiceDuration(displayDurationMs),
                style =
                    MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                    ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }

        trailingAction()
    }
}

/**
 * Playable encrypted voice message bubble rendered inside `ChatMessageBubbleShell`.
 * Supports play/pause, direct 48dp tactile tap-and-drag waveform scrubbing with haptic detents,
 * floating scrub timestamp tooltip, error retry, and TalkBack `setProgress` semantics.
 */
@Composable
fun VoiceMessageBubble(
    embed: MLSAudioEmbedData,
    playbackState: VoicePlaybackState,
    isActiveMessage: Boolean,
    isError: Boolean,
    contentColor: Color,
    onTogglePlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPlaying = isActiveMessage && playbackState.isPlaying
    val isLoading = isActiveMessage && playbackState.isLoading
    val hasError = isError
    val totalDurationMs =
        if (isActiveMessage && playbackState.durationMs > 0L) {
            playbackState.durationMs
        } else {
            embed.durationMs
        }
    val playbackProgress = if (isActiveMessage) playbackState.progress.coerceIn(0f, 1f) else 0f
    var isScrubbing by remember(embed.blobId) { mutableStateOf(false) }
    var scrubProgress by remember(embed.blobId) { mutableFloatStateOf(playbackProgress) }
    val displayProgress = if (isScrubbing) scrubProgress else playbackProgress
    val elapsedMs = positionMsForProgress(totalDurationMs, displayProgress)
    val displayDurationMs =
        when {
            isScrubbing -> elapsedMs
            isActiveMessage && playbackState.positionMs > 0L -> playbackState.positionMs
            else -> totalDurationMs
        }
    val waveformBars = remember(embed.waveform) { normalizeWaveform(embed.waveform, targetBars = BUBBLE_WAVEFORM_BARS) }
    val playLabel = stringResource(if (isPlaying) R.string.voice_pause else R.string.voice_play)
    val retryLabel = stringResource(R.string.voice_retry)
    val waveformLabel =
        stringResource(
            R.string.voice_waveform_seek_label,
            formatVoiceDuration(elapsedMs),
            formatVoiceDuration(totalDurationMs),
        )
    val inactiveColor = contentColor.copy(alpha = BUBBLE_INACTIVE_BAR_ALPHA)

    Column(
        modifier = modifier.widthIn(min = 216.dp, max = 260.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            VoicePlayButton(
                isLoading = isLoading,
                isPlaying = isPlaying,
                hasError = hasError,
                contentColor = contentColor,
                contentDesc = if (hasError) retryLabel else playLabel,
                onClick = onTogglePlayPause,
            )

            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                WaveformScrubber(
                    bars = waveformBars,
                    displayProgress = displayProgress,
                    totalDurationMs = totalDurationMs,
                    isActiveMessage = isActiveMessage,
                    isScrubbing = isScrubbing,
                    activeColor = contentColor,
                    inactiveColor = inactiveColor,
                    contentDesc = waveformLabel,
                    onScrubStart = { fraction ->
                        scrubProgress = fraction
                        isScrubbing = true
                    },
                    onScrubMove = { fraction ->
                        scrubProgress = fraction
                    },
                    onScrubEnd = { fraction ->
                        isScrubbing = false
                        onSeek(fraction)
                    },
                    onScrubCancel = {
                        isScrubbing = false
                    },
                    onSeek = onSeek,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text =
                            if (hasError) {
                                stringResource(R.string.voice_playback_error)
                            } else {
                                formatVoiceDuration(displayDurationMs)
                            },
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                            ),
                        color = contentColor,
                    )
                    Text(
                        text = stringResource(R.string.voice_message_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun WaveformScrubber(
    bars: List<Float>,
    displayProgress: Float,
    totalDurationMs: Long,
    isActiveMessage: Boolean,
    isScrubbing: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    contentDesc: String,
    onScrubStart: (Float) -> Unit,
    onScrubMove: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onScrubCancel: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubMove by rememberUpdatedState(onScrubMove)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val currentOnScrubCancel by rememberUpdatedState(onScrubCancel)
    var trackWidthPx by remember { mutableIntStateOf(0) }

    val animatedProgress by animateFloatAsState(
        targetValue = displayProgress.coerceIn(0f, 1f),
        animationSpec = CatbirdMotion.spatialFast(),
        label = "voicePlayheadProgress",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isScrubbing) THUMB_DRAG_SCALE else 1f,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "voicePlayheadScale",
    )

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(48.dp)
                .onSizeChanged { trackWidthPx = it.width }
                .semantics {
                    contentDescription = contentDesc
                    progressBarRangeInfo = ProgressBarRangeInfo(displayProgress.coerceIn(0f, 1f), 0f..1f)
                    setProgress { targetValue ->
                        val clamped = if (targetValue.isFinite()) targetValue.coerceIn(0f, 1f) else 0f
                        currentOnSeek(clamped)
                        true
                    }
                }.pointerInput(bars.size) {
                    detectTapGestures { offset ->
                        if (size.width > 0) {
                            val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnSeek(fraction)
                        }
                    }
                }.pointerInput(bars.size) {
                    var lastProgress = 0f
                    var lastBarIndex = -1
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            if (size.width > 0) {
                                lastProgress = (startOffset.x / size.width).coerceIn(0f, 1f)
                                lastBarIndex = barIndexForProgress(lastProgress, bars.size)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnScrubStart(lastProgress)
                            }
                        },
                        onDragEnd = {
                            currentOnScrubEnd(lastProgress)
                        },
                        onDragCancel = {
                            currentOnScrubCancel()
                        },
                        onHorizontalDrag = { change, _ ->
                            if (size.width > 0) {
                                change.consume()
                                lastProgress = (change.position.x / size.width).coerceIn(0f, 1f)
                                val currentBarIndex = barIndexForProgress(lastProgress, bars.size)
                                if (currentBarIndex != lastBarIndex) {
                                    lastBarIndex = currentBarIndex
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                currentOnScrubMove(lastProgress)
                            }
                        },
                    )
                },
        contentAlignment = Alignment.Center,
    ) {
        WaveformCanvas(
            bars = bars,
            progress = animatedProgress,
            activeColor = activeColor,
            inactiveColor = inactiveColor,
            showPlayhead = isActiveMessage || isScrubbing,
            isScrubbing = isScrubbing,
            thumbScale = thumbScale,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(30.dp),
        )

        if (isScrubbing) {
            ScrubTimestampTooltip(
                elapsedMs = positionMsForProgress(totalDurationMs, displayProgress),
                totalMs = totalDurationMs,
                progress = animatedProgress,
                trackWidthPx = trackWidthPx,
            )
        }
    }
}

@Composable
private fun ScrubTimestampTooltip(
    elapsedMs: Long,
    totalMs: Long,
    progress: Float,
    trackWidthPx: Int,
) {
    val density = LocalDensity.current
    var tooltipWidthPx by remember { mutableIntStateOf(0) }
    val verticalOffsetPx = with(density) { 28.dp.roundToPx() }
    val anchorX = (progress.coerceIn(0f, 1f) * trackWidthPx).roundToInt()
    val maxX = (trackWidthPx - tooltipWidthPx).coerceAtLeast(0)
    val clampedX = (anchorX - tooltipWidthPx / 2).coerceIn(0, maxX)

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(x = clampedX, y = -verticalOffsetPx),
        properties = PopupProperties(focusable = false),
    ) {
        Box(
            modifier =
                Modifier
                    .onSizeChanged { tooltipWidthPx = it.width }
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.inverseSurface)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "${formatVoiceDuration(elapsedMs)} / ${formatVoiceDuration(totalMs)}",
                style =
                    MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Medium,
                    ),
                color = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }
    }
}

@Composable
private fun VoicePlayButton(
    isLoading: Boolean,
    isPlaying: Boolean,
    hasError: Boolean,
    contentColor: Color,
    contentDesc: String,
    onClick: () -> Unit,
) {
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    IconButton(
        onClick = onClick,
        enabled = !isLoading,
        modifier =
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(contentColor.copy(alpha = 0.16f))
                .semantics {
                    contentDescription = contentDesc
                },
    ) {
        when {
            isLoading -> {
                if (reduceMotion) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = contentColor)
                } else {
                    CircularWavyProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = contentColor,
                    )
                }
            }
            hasError -> Icon(Icons.Default.Refresh, contentDescription = null, tint = contentColor)
            isPlaying -> Icon(Icons.Default.Pause, contentDescription = null, tint = contentColor)
            else -> Icon(Icons.Default.PlayArrow, contentDescription = null, tint = contentColor)
        }
    }
}

@Composable
private fun WaveformCanvas(
    bars: List<Float>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
    showPlayhead: Boolean = false,
    isScrubbing: Boolean = false,
    thumbScale: Float = 1f,
) {
    Canvas(modifier = modifier) {
        if (bars.isEmpty()) return@Canvas
        val barCount = bars.size
        val slotWidth = size.width / barCount
        val barWidth = (slotWidth * 0.58f).coerceAtLeast(2f)
        val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val maxHeight = size.height
        val centerY = maxHeight / 2f
        val clampedProgress = progress.coerceIn(0f, 1f)
        val progressIndex = clampedProgress * barCount

        for (index in bars.indices) {
            val amplitude = bars[index].coerceIn(0.08f, 1f)
            val barHeight = (amplitude * maxHeight).coerceAtLeast(barWidth)
            val x = index * slotWidth + (slotWidth - barWidth) / 2f
            val y = centerY - barHeight / 2f
            val color = if (index < progressIndex) activeColor else inactiveColor
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = cornerRadius,
            )
        }

        if (showPlayhead) {
            val baseRadiusPx = THUMB_RESTING_RADIUS_DP.dp.toPx()
            val thumbRadiusPx = baseRadiusPx * thumbScale
            val thumbX = (clampedProgress * size.width).coerceIn(thumbRadiusPx, (size.width - thumbRadiusPx).coerceAtLeast(thumbRadiusPx))
            val thumbCenter = Offset(thumbX, centerY)
            if (isScrubbing) {
                drawCircle(
                    color = activeColor.copy(alpha = THUMB_HALO_ALPHA),
                    radius = thumbRadiusPx * THUMB_HALO_SCALE,
                    center = thumbCenter,
                )
            }
            drawCircle(
                color = activeColor,
                radius = thumbRadiusPx,
                center = thumbCenter,
            )
        }
    }
}

internal fun barIndexForProgress(
    progress: Float,
    barCount: Int,
): Int {
    if (barCount <= 0) return 0
    val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    return (clamped * barCount).toInt().coerceIn(0, barCount - 1)
}

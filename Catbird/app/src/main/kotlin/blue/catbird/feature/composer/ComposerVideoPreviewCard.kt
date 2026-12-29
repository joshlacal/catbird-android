package blue.catbird.feature.composer

import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import blue.catbird.R
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.components.isHighContrastOverlayEnabled
import blue.catbird.ui.delight.isSystemReduceMotionEnabled
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import timber.log.Timber

private val VideoPlaceholderSurface = Color(0xFF1A1F2B)
private val VideoOverlaySurface = Color(0xFF171C21)
private val VideoScrubberVignetteBottom = Color(0xD9171C21)
private val VideoScrubberVignetteMid = Color(0x66171C21)
private const val PLAYBACK_POLL_INTERVAL_MS = 200L
private const val SCRUB_SEEK_THROTTLE_MS = 60L

private data class VideoSeekRequest(
    val fraction: Float,
    val sequence: Long,
    val coalesce: Boolean,
)

@Composable
internal fun ComposerVideoPreviewCard(
    video: ComposerVideoState,
    requireAltText: Boolean,
    isPlaybackActive: Boolean,
    onTogglePlayback: () -> Unit,
    onStopPlayback: () -> Unit,
    onEditAlt: (String) -> Unit,
    onEditCaptions: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    onSeekToFraction: (Float) -> Unit = {},
    inlinePlayerContent: (
        @Composable (
            uri: String,
            isMuted: Boolean,
            onProgress: (Float) -> Unit,
            onFirstFrame: () -> Unit,
            onBackgroundPause: () -> Unit,
        ) -> Unit
    )? = null,
) {
    var isMuted by remember(video.uri) { mutableStateOf(true) }
    var playbackProgress by remember(video.uri) { mutableFloatStateOf(0f) }
    var isScrubbing by remember(video.uri) { mutableStateOf(false) }
    var resolvedDurationMs by remember(video.uri, video.durationMs) { mutableLongStateOf(video.durationMs) }
    var seekSequence by remember(video.uri) { mutableLongStateOf(0L) }
    var pendingSeekRequest by remember(video.uri) { mutableStateOf<VideoSeekRequest?>(null) }
    var hasRenderedFirstFrame by remember(video.uri, isPlaybackActive) { mutableStateOf(false) }
    var thumbnailFailed by remember(video.thumbnailUri) { mutableStateOf(false) }

    LaunchedEffect(isPlaybackActive) {
        if (!isPlaybackActive) {
            hasRenderedFirstFrame = false
        }
    }

    val effectiveDurationMs = if (resolvedDurationMs > 0L) resolvedDurationMs else video.durationMs
    val showElapsedTimecode = isPlaybackActive || isScrubbing || playbackProgress > 0f
    val elapsedMs =
        if (effectiveDurationMs > 0L) {
            (playbackProgress.coerceIn(0f, 1f) * effectiveDurationMs).toLong()
        } else {
            0L
        }
    val timecodeLabel =
        remember(elapsedMs, effectiveDurationMs, showElapsedTimecode) {
            formatVideoTimecodeLabel(
                elapsedMs = elapsedMs,
                durationMs = effectiveDurationMs,
                showElapsed = showElapsedTimecode,
            )
        }

    fun dispatchSeek(
        fraction: Float,
        coalesce: Boolean,
    ) {
        val clamped = fraction.coerceIn(0f, 1f)
        playbackProgress = clamped
        val nextSeq = seekSequence + 1L
        seekSequence = nextSeq
        pendingSeekRequest = VideoSeekRequest(fraction = clamped, sequence = nextSeq, coalesce = coalesce)
        onSeekToFraction(clamped)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = VideoPlaceholderSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier =
            modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp))
                .testTag("composer_video_preview"),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 1. Inline TextureView ExoPlayer when active
            if (isPlaybackActive) {
                if (inlinePlayerContent != null) {
                    inlinePlayerContent(
                        video.uri,
                        isMuted,
                        { progress ->
                            if (!isScrubbing) {
                                playbackProgress = progress.coerceIn(0f, 1f)
                            }
                        },
                        { hasRenderedFirstFrame = true },
                        onStopPlayback,
                    )
                } else {
                    ComposerInlineTextureVideoPlayer(
                        uri = video.uri,
                        isMuted = isMuted,
                        isScrubbing = isScrubbing,
                        fallbackDurationMs = effectiveDurationMs,
                        seekRequest = pendingSeekRequest,
                        onProgress = { progress ->
                            if (!isScrubbing) {
                                playbackProgress = progress.coerceIn(0f, 1f)
                            }
                        },
                        onDurationResolved = { durationMs ->
                            if (durationMs > 0L) {
                                resolvedDurationMs = durationMs
                            }
                        },
                        onFirstFrame = { hasRenderedFirstFrame = true },
                        onBackgroundPause = onStopPlayback,
                    )
                }
            }

            // 2. Thumbnail or dark placeholder fallback (stays visible until first video frame renders)
            if (!isPlaybackActive || !hasRenderedFirstFrame) {
                ComposerVideoThumbnailLayer(
                    thumbnailUri = video.thumbnailUri,
                    altText = video.altText,
                    thumbnailFailed = thumbnailFailed,
                    onThumbnailError = { thumbnailFailed = true },
                )
            }

            // 3. Subtle dark bottom gradient vignette behind bottom controls and scrub rail
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(92.dp)
                        .background(
                            Brush.verticalGradient(
                                colors =
                                    listOf(
                                        Color.Transparent,
                                        VideoScrubberVignetteMid,
                                        VideoScrubberVignetteBottom,
                                    ),
                            ),
                        ),
            )

            // 4. Top-left: Transcoding / Uploading / Processing / Error status overlay
            ComposerVideoStatusOverlay(
                video = video,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, top = 10.dp, end = 60.dp),
            )

            // 5. Top-right: Remove button (48dp touch target)
            ComposerVideoRemoveButton(
                onClick = {
                    onStopPlayback()
                    onRemove()
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
            )

            // 6. Center: Play / Pause toggle (56dp touch target)
            ComposerVideoPlayToggleButton(
                isPlaybackActive = isPlaybackActive,
                onClick = onTogglePlayback,
                modifier = Modifier.align(Alignment.Center),
            )

            // 7. Bottom-left: ALT and CC chips positioned cleanly above the 48dp scrub rail
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, bottom = 48.dp),
            ) {
                AltBadgeChip(
                    altText = video.altText,
                    requireAltText = requireAltText,
                    onClick = { onEditAlt(video.altText) },
                    modifier = Modifier.testTag("video_alt_badge"),
                )
                CaptionBadgeChip(
                    captionCount = video.captions.size,
                    onClick = onEditCaptions,
                    modifier = Modifier.testTag("video_caption_badge"),
                )
            }

            // 8. Bottom-right: Mute toggle + tabular timecode pill above the 48dp scrub rail
            ComposerVideoBottomRightControls(
                isMuted = isMuted,
                durationLabel = timecodeLabel,
                onToggleMute = { isMuted = !isMuted },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 48.dp),
            )

            // 9. Bottom edge: 48dp interactive scrub rail
            ComposerVideoScrubber(
                progress = playbackProgress,
                durationMs = effectiveDurationMs,
                isScrubbing = isScrubbing,
                onScrubStart = { isScrubbing = true },
                onSeekToFraction = { fraction -> dispatchSeek(fraction, coalesce = isScrubbing) },
                onScrubEnd = { finalFraction ->
                    isScrubbing = false
                    dispatchSeek(finalFraction, coalesce = false)
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun ComposerVideoThumbnailLayer(
    thumbnailUri: String?,
    altText: String,
    thumbnailFailed: Boolean,
    onThumbnailError: () -> Unit,
) {
    val thumbUri = thumbnailUri?.takeIf { it.isNotBlank() }
    if (thumbUri != null && !thumbnailFailed) {
        AsyncImage(
            model = thumbUri,
            contentDescription = altText.ifBlank { "Video preview thumbnail" },
            contentScale = ContentScale.Crop,
            onError = { onThumbnailError() },
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag("video_thumbnail"),
        )
    } else {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(VideoPlaceholderSurface)
                    .testTag("video_thumbnail_placeholder"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Videocam,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.25f),
                modifier = Modifier.size(48.dp),
            )
        }
    }
}

@Composable
private fun ComposerVideoRemoveButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val highContrast = isHighContrastOverlayEnabled()
    IconButton(
        onClick = onClick,
        modifier =
            modifier
                .size(48.dp)
                .testTag("video_remove_button"),
    ) {
        Surface(
            shape = CircleShape,
            color = VideoOverlaySurface,
            contentColor = Color.White,
            border = if (highContrast) BorderStroke(1.5.dp, Color.White) else null,
            modifier = Modifier.size(32.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove video",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ComposerVideoPlayToggleButton(
    isPlaybackActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val actionLabel = if (isPlaybackActive) "Pause video" else "Play video"
    val highContrast = isHighContrastOverlayEnabled()
    Box(
        modifier =
            modifier
                .size(56.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = actionLabel,
                    onClick = onClick,
                ).semantics {
                    contentDescription = actionLabel
                    stateDescription = if (isPlaybackActive) "Playing" else "Paused"
                }.testTag("video_play_toggle"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = VideoOverlaySurface,
            contentColor = Color.White,
            border = if (highContrast) BorderStroke(1.5.dp, Color.White) else null,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isPlaybackActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

@Composable
private fun ComposerVideoBottomRightControls(
    isMuted: Boolean,
    durationLabel: String,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val highContrast = isHighContrastOverlayEnabled()
    val overlayBorder = if (highContrast) BorderStroke(1.5.dp, Color.White) else null
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        IconButton(
            onClick = onToggleMute,
            modifier =
                Modifier
                    .size(48.dp)
                    .testTag("video_mute_toggle"),
        ) {
            Surface(
                shape = CircleShape,
                color = VideoOverlaySurface,
                contentColor = Color.White,
                border = overlayBorder,
                modifier = Modifier.size(30.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector =
                            if (isMuted) {
                                Icons.AutoMirrored.Filled.VolumeOff
                            } else {
                                Icons.AutoMirrored.Filled.VolumeUp
                            },
                        contentDescription = if (isMuted) "Unmute video" else "Mute video",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        if (durationLabel.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VideoOverlaySurface,
                contentColor = Color.White,
                border = overlayBorder,
                modifier = Modifier.testTag("video_duration_badge"),
            ) {
                Text(
                    text = durationLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ComposerVideoStatusOverlay(
    video: ComposerVideoState,
    modifier: Modifier = Modifier,
) {
    val label =
        when (video) {
            is ComposerVideoState.Transcoding -> "Transcoding ${(video.progress.coerceIn(0f, 1f) * 100).toInt()}%"
            is ComposerVideoState.Uploading -> "Uploading ${(video.progress.coerceIn(0f, 1f) * 100).toInt()}%"
            is ComposerVideoState.Processing -> "Processing..."
            is ComposerVideoState.Error -> video.message.ifBlank { "Video upload failed" }
            is ComposerVideoState.Idle,
            is ComposerVideoState.Done,
            -> return
        }

    val determinateProgress: Float? =
        when (video) {
            is ComposerVideoState.Transcoding -> video.progress.coerceIn(0f, 1f)
            is ComposerVideoState.Uploading -> video.progress.coerceIn(0f, 1f)
            else -> null
        }

    val isError = video is ComposerVideoState.Error
    val highContrast = isHighContrastOverlayEnabled()
    val containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else VideoOverlaySurface
    val contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else Color.White

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
        border = if (!isError && highContrast) BorderStroke(1.5.dp, Color.White) else null,
        modifier = modifier.testTag("video_status_overlay"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            ComposerVideoStatusIndicator(
                isError = isError,
                determinateProgress = determinateProgress,
                contentColor = contentColor,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ComposerVideoStatusIndicator(
    isError: Boolean,
    determinateProgress: Float?,
    contentColor: Color,
) {
    if (isError) {
        Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        return
    }
    val reduceMotion =
        LocalAccessibilityPreferences.current.reduceMotion ||
            isSystemReduceMotionEnabled(LocalContext.current)
    val ringColor = MaterialTheme.colorScheme.primary
    val trackColor = Color.White.copy(alpha = 0.25f)
    val density = LocalDensity.current
    val stroke = remember(density) { Stroke(width = with(density) { 2.dp.toPx() }, cap = StrokeCap.Round) }

    when {
        determinateProgress != null && reduceMotion -> {
            CircularProgressIndicator(
                progress = { determinateProgress },
                color = ringColor,
                trackColor = trackColor,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp).testTag("video_status_progress_static"),
            )
        }

        determinateProgress != null -> {
            CircularWavyProgressIndicator(
                progress = { determinateProgress },
                color = ringColor,
                trackColor = trackColor,
                stroke = stroke,
                trackStroke = stroke,
                wavelength = 8.dp,
                modifier = Modifier.size(18.dp).testTag("video_status_progress_wavy"),
            )
        }

        reduceMotion -> {
            CircularProgressIndicator(
                color = contentColor,
                trackColor = trackColor,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp).testTag("video_status_progress_indeterminate"),
            )
        }

        else -> {
            CircularWavyProgressIndicator(
                color = contentColor,
                trackColor = trackColor,
                stroke = stroke,
                trackStroke = stroke,
                wavelength = 8.dp,
                modifier = Modifier.size(18.dp).testTag("video_status_progress_indeterminate"),
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ComposerInlineTextureVideoPlayer(
    uri: String,
    isMuted: Boolean,
    isScrubbing: Boolean,
    fallbackDurationMs: Long,
    seekRequest: VideoSeekRequest?,
    onProgress: (Float) -> Unit,
    onDurationResolved: (Long) -> Unit,
    onFirstFrame: () -> Unit,
    onBackgroundPause: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentIsScrubbing by rememberUpdatedState(isScrubbing)
    val currentSeekRequest by rememberUpdatedState(seekRequest)
    val currentFallbackDurationMs by rememberUpdatedState(fallbackDurationMs)

    val player =
        remember(uri) {
            runCatching {
                ExoPlayer.Builder(context).build().apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    volume = 0f
                    setMediaItem(MediaItem.fromUri(uri))
                    prepare()
                    playWhenReady = true
                }
            }.onFailure { error ->
                Timber.w(error, "Failed to initialize inline composer ExoPlayer for %s", uri)
            }.getOrNull()
        }

    LaunchedEffect(player, isMuted) {
        player?.volume = if (isMuted) 0f else 1f
    }

    ComposerVideoSeekEffect(
        player = player,
        seekRequest = currentSeekRequest,
        fallbackDurationMs = currentFallbackDurationMs,
    )

    DisposableEffect(player, lifecycleOwner) {
        if (player == null) {
            return@DisposableEffect onDispose { }
        }
        val listener =
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    onFirstFrame()
                }
            }
        val lifecycleObserver =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                    player.pause()
                    onBackgroundPause()
                }
            }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            player.stop()
            player.release()
        }
    }

    LaunchedEffect(player) {
        if (player == null) return@LaunchedEffect
        while (true) {
            val duration = player.duration
            if (duration > 0L) {
                onDurationResolved(duration)
                if (!currentIsScrubbing) {
                    val position = player.currentPosition.coerceIn(0L, duration)
                    onProgress(position.toFloat() / duration.toFloat())
                }
            }
            delay(PLAYBACK_POLL_INTERVAL_MS)
        }
    }

    if (player != null) {
        AndroidView(
            factory = { ctx ->
                (
                    LayoutInflater
                        .from(ctx)
                        .inflate(R.layout.composer_texture_player_view, FrameLayout(ctx), false) as PlayerView
                ).apply {
                    layoutParams =
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    this.player = player
                }
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                }
            },
            onRelease = { view ->
                view.player = null
            },
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag("video_texture_player"),
        )
    }
}

@Composable
private fun ComposerVideoSeekEffect(
    player: ExoPlayer?,
    seekRequest: VideoSeekRequest?,
    fallbackDurationMs: Long,
) {
    val currentSeekRequest by rememberUpdatedState(seekRequest)
    val currentFallbackDurationMs by rememberUpdatedState(fallbackDurationMs)

    LaunchedEffect(player) {
        if (player == null) return@LaunchedEffect
        var lastAppliedSequence = -1L
        var lastSeekElapsedMs = 0L
        snapshotFlow { currentSeekRequest }
            .collect { request ->
                if (request == null || request.sequence == lastAppliedSequence) return@collect
                if (request.coalesce) {
                    val remainingDelay = SCRUB_SEEK_THROTTLE_MS - (SystemClock.elapsedRealtime() - lastSeekElapsedMs)
                    if (remainingDelay > 0L) {
                        delay(remainingDelay)
                    }
                }
                val latest = currentSeekRequest ?: return@collect
                val duration = player.duration.takeIf { it > 0L } ?: currentFallbackDurationMs
                if (duration > 0L) {
                    val targetMs = (latest.fraction.coerceIn(0f, 1f) * duration).toLong().coerceIn(0L, duration)
                    player.seekTo(targetMs)
                }
                lastAppliedSequence = latest.sequence
                lastSeekElapsedMs = SystemClock.elapsedRealtime()
            }
    }
}

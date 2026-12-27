package blue.catbird.feature.composer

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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import timber.log.Timber
import java.util.Locale

private val VideoPlaceholderSurface = Color(0xFF1A1F2B)
private val VideoOverlayScrim = Color.Black.copy(alpha = 0.62f)
private val VideoCenterButtonScrim = Color.Black.copy(alpha = 0.55f)
private const val PLAYBACK_POLL_INTERVAL_MS = 200L
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L

internal fun formatVideoDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSeconds = durationMs / MILLIS_PER_SECOND
    val minutes = totalSeconds / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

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
    inlinePlayerContent: @Composable (
        uri: String,
        isMuted: Boolean,
        onProgress: (Float) -> Unit,
        onFirstFrame: () -> Unit,
        onBackgroundPause: () -> Unit,
    ) -> Unit = { uri, isMuted, onProgress, onFirstFrame, onBackgroundPause ->
        ComposerInlineTextureVideoPlayer(
            uri = uri,
            isMuted = isMuted,
            onProgress = onProgress,
            onFirstFrame = onFirstFrame,
            onBackgroundPause = onBackgroundPause,
        )
    },
) {
    var isMuted by remember(video.uri) { mutableStateOf(true) }
    var playbackProgress by remember(video.uri) { mutableFloatStateOf(0f) }
    var hasRenderedFirstFrame by remember(video.uri, isPlaybackActive) { mutableStateOf(false) }
    var thumbnailFailed by remember(video.thumbnailUri) { mutableStateOf(false) }

    LaunchedEffect(isPlaybackActive) {
        if (!isPlaybackActive) {
            playbackProgress = 0f
            hasRenderedFirstFrame = false
        }
    }

    val durationLabel = remember(video.durationMs) { formatVideoDuration(video.durationMs) }
    val uploadProgress: Float? =
        when (video) {
            is ComposerVideoState.Transcoding -> video.progress.coerceIn(0f, 1f)
            is ComposerVideoState.Uploading -> video.progress.coerceIn(0f, 1f)
            is ComposerVideoState.Processing -> video.progress.coerceIn(0f, 1f)
            else -> null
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
                inlinePlayerContent(
                    video.uri,
                    isMuted,
                    { progress -> playbackProgress = progress },
                    { hasRenderedFirstFrame = true },
                    onStopPlayback,
                )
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

            // 3. Top-left: Transcoding / Uploading / Processing / Error status overlay
            ComposerVideoStatusOverlay(
                video = video,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, top = 10.dp, end = 60.dp),
            )

            // 4. Top-right: Remove button (48dp touch target)
            ComposerVideoRemoveButton(
                onClick = {
                    onStopPlayback()
                    onRemove()
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
            )

            // 5. Center: Play / Pause toggle (48dp touch target)
            ComposerVideoPlayToggleButton(
                isPlaybackActive = isPlaybackActive,
                onClick = onTogglePlayback,
                modifier = Modifier.align(Alignment.Center),
            )

            // 6. Bottom-left: ALT and CC chips
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, bottom = 10.dp),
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

            // 7. Bottom-right: Mute toggle + Duration pill
            ComposerVideoBottomRightControls(
                isMuted = isMuted,
                durationLabel = durationLabel,
                onToggleMute = { isMuted = !isMuted },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 10.dp),
            )

            // 8. Bottom edge: Thin playback scrubber or upload progress bar
            val barProgress = if (isPlaybackActive) playbackProgress else uploadProgress
            if (barProgress != null) {
                ComposerVideoProgressBar(
                    progress = barProgress,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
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
    IconButton(
        onClick = onClick,
        modifier =
            modifier
                .size(48.dp)
                .testTag("video_remove_button"),
    ) {
        Box(
            modifier =
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(VideoOverlayScrim),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Remove video",
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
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
        Box(
            modifier =
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(VideoCenterButtonScrim),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isPlaybackActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) {
        IconButton(
            onClick = onToggleMute,
            modifier =
                Modifier
                    .size(48.dp)
                    .testTag("video_mute_toggle"),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(VideoOverlayScrim),
                contentAlignment = Alignment.Center,
            ) {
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
        if (durationLabel.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = VideoOverlayScrim,
                contentColor = Color.White,
                modifier = Modifier.testTag("video_duration_badge"),
            ) {
                Text(
                    text = durationLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ComposerVideoProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(Color.White.copy(alpha = 0.3f))
                .testTag("video_progress_bar"),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .background(MaterialTheme.colorScheme.primary),
        )
    }
}

@Composable
private fun ComposerVideoStatusOverlay(
    video: ComposerVideoState,
    modifier: Modifier = Modifier,
) {
    val label =
        when (video) {
            is ComposerVideoState.Transcoding -> "Transcoding ${(video.progress * 100).toInt()}%"
            is ComposerVideoState.Uploading -> "Uploading ${(video.progress * 100).toInt()}%"
            is ComposerVideoState.Processing -> "Processing..."
            is ComposerVideoState.Error -> video.message.ifBlank { "Video upload failed" }
            is ComposerVideoState.Idle,
            is ComposerVideoState.Done,
            -> return
        }

    val isError = video is ComposerVideoState.Error
    val containerColor =
        if (isError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.94f)
        } else {
            VideoOverlayScrim
        }
    val contentColor =
        if (isError) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            Color.White
        }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier.testTag("video_status_overlay"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            if (isError) {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            } else {
                CircularProgressIndicator(
                    color = contentColor,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp),
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ComposerInlineTextureVideoPlayer(
    uri: String,
    isMuted: Boolean,
    onProgress: (Float) -> Unit,
    onFirstFrame: () -> Unit,
    onBackgroundPause: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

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
                val position = player.currentPosition.coerceIn(0L, duration)
                onProgress(position.toFloat() / duration.toFloat())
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

package blue.catbird.ui.video

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoLibrary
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.components.GifBadge
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max

@OptIn(UnstableApi::class)
@Composable
fun FeedVideoEmbed(
    video: FeedEmbed.Video,
    postUri: String,
    modifier: Modifier = Modifier,
    coordinator: FeedPlaybackCoordinator = LocalFeedPlaybackCoordinator.current,
) {
    val context = LocalContext.current
    // Window container (not whole-screen) height, so split-screen visibility is measured correctly.
    val windowHeightPx =
        LocalWindowInfo.current.containerSize.height
            .toFloat()

    val key = remember(postUri, video.playlist) { "$postUri/${video.playlist}" }
    val activeKey by coordinator.activeKey.collectAsStateWithLifecycle()
    val isActive = activeKey == key
    val muted by coordinator.muted.collectAsStateWithLifecycle()
    val videoFeedLauncher = LocalVideoFeedLauncher.current

    val rawRatio = (video.aspectRatio?.let { (w, h) -> w.toFloat() / h.toFloat() }) ?: (16f / 9f)
    val clampedRatio = rawRatio.coerceAtLeast(0.5f)

    var showFullscreen by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var remainingTimeMs by remember { mutableLongStateOf(0L) }

    val shape = RoundedCornerShape(12.dp)

    DisposableEffect(key) {
        onDispose {
            coordinator.reportGone(key)
            coordinator.releasePlayer(key)
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .aspectRatio(clampedRatio)
                .clip(shape)
                .background(Color.Black)
                .onGloballyPositioned { coords ->
                    val bounds = coords.boundsInWindow()
                    val viewTop = bounds.top
                    val viewBottom = bounds.bottom
                    val viewHeight = bounds.height
                    if (viewHeight > 0f && windowHeightPx > 0f) {
                        val visibleTop = viewTop.coerceIn(0f, windowHeightPx)
                        val visibleBottom = viewBottom.coerceIn(0f, windowHeightPx)
                        val visibleHeight = max(0f, visibleBottom - visibleTop)
                        val visibleFraction = (visibleHeight / viewHeight).coerceIn(0f, 1f)

                        val viewCenterY = (viewTop + viewBottom) / 2f
                        val screenCenterY = windowHeightPx / 2f
                        val centerDistance = abs(viewCenterY - screenCenterY)

                        coordinator.reportVisibility(key, visibleFraction, centerDistance)
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        if (!isActive || hasError) {
            // Poster thumbnail + play button / error state
            if (!video.thumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = video.thumbnail,
                    contentDescription = video.alt ?: "Video preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (hasError) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.6f)),
                ) {
                    Text(
                        text = "Couldn't play video",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    IconButton(
                        onClick = {
                            hasError = false
                            coordinator.requestActivation(key)
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Retry",
                            tint = Color.White,
                        )
                    }
                }
            } else {
                // Centered play button for inactive video
                Box(
                    modifier =
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .clickable {
                                coordinator.requestActivation(key)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play video",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }

            // Alt badge on inactive thumbnail
            if (!video.alt.isNullOrBlank()) {
                AltBadge(
                    text = video.alt,
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                )
            }
        } else {
            // Active player
            val player = remember(key) { coordinator.acquirePlayer(key, video.playlist) }

            DisposableEffect(player) {
                val listener =
                    object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            isBuffering = playbackState == Player.STATE_BUFFERING
                            if (playbackState == Player.STATE_READY) {
                                hasError = false
                            }
                        }

                        override fun onIsPlayingChanged(playing: Boolean) {
                            isPlaying = playing
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            hasError = true
                        }
                    }
                player.addListener(listener)
                player.playWhenReady = true

                if (video.isGifPresentation) {
                    player.volume = 0f
                }

                onDispose {
                    player.removeListener(listener)
                }
            }

            // Time polling
            LaunchedEffect(isActive, isPlaying) {
                while (isActive) {
                    val duration = player.duration.coerceAtLeast(0L)
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    remainingTimeMs = max(0L, duration - pos)
                    delay(500)
                }
            }

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (!video.isGifPresentation) {
                                showFullscreen = true
                            } else {
                                if (player.isPlaying) player.pause() else player.play()
                            }
                        },
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            this.player = player
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            layoutParams =
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                            keepScreenOn = true
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                // Loading spinner (throttled)
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier =
                            Modifier
                                .size(40.dp)
                                .align(Alignment.Center),
                    )
                }

                // Controls overlay
                if (video.isGifPresentation) {
                    // GIF presentation overlay: center play/pause indicator when paused, GIF badge + ALT badge bottom-right
                    if (!isPlaying) {
                        Box(
                            modifier =
                                Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.5f))
                                    .align(Alignment.Center),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play GIF",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp),
                    ) {
                        GifBadge()
                        if (!video.alt.isNullOrBlank()) {
                            AltBadge(text = video.alt)
                        }
                    }
                } else {
                    // Standard video overlay:
                    // Play/Pause pill + time pill (bottom-left)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.6f),
                            modifier =
                                Modifier
                                    .size(32.dp)
                                    .clickable {
                                        if (player.isPlaying) player.pause() else player.play()
                                    },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        if (remainingTimeMs > 0L) {
                            val totalSeconds = remainingTimeMs / 1000
                            val minutes = totalSeconds / 60
                            val seconds = totalSeconds % 60
                            val timeStr = String.format(java.util.Locale.US, "-%d:%02d", minutes, seconds)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.Black.copy(alpha = 0.6f),
                                modifier = Modifier.padding(horizontal = 2.dp),
                            ) {
                                Text(
                                    text = timeStr,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }

                    // Open this video in the vertical video feed (top-start).
                    if (videoFeedLauncher != null) {
                        IconButton(
                            onClick = { videoFeedLauncher.openAt(postUri) },
                            modifier = Modifier.align(Alignment.TopStart),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.6f),
                                modifier = Modifier.size(32.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.VideoLibrary,
                                        contentDescription = "Open in video feed",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Mute/unmute pill (bottom-right)
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.6f),
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(32.dp)
                                .clickable {
                                    coordinator.setMuted(!muted)
                                },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeMute else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (muted) "Unmute" else "Mute",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    // ALT badge (top-right)
                    if (!video.alt.isNullOrBlank()) {
                        AltBadge(
                            text = video.alt,
                            modifier =
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp),
                        )
                    }
                }
            }
        }
    }

    if (showFullscreen) {
        VideoFullscreenDialog(
            playerKey = key,
            mediaUri = video.playlist,
            alt = video.alt,
            coordinator = coordinator,
            onDismiss = { showFullscreen = false },
        )
    }
}

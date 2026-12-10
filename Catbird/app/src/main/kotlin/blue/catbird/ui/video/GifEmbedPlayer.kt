package blue.catbird.ui.video

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.components.GifBadge
import blue.catbird.util.embed.EmbedPlayerParams
import coil3.compose.AsyncImage
import kotlin.math.max

@Composable
fun GifEmbedPlayer(
    params: EmbedPlayerParams,
    thumb: String?,
    altText: String?,
    a11yLabel: String,
    modifier: Modifier = Modifier,
    coordinator: FeedPlaybackCoordinator = LocalFeedPlaybackCoordinator.current,
) {
    val context = LocalContext.current
    // Window container (not whole-screen) height, so split-screen visibility is measured correctly.
    val windowHeightPx =
        LocalWindowInfo.current.containerSize.height
            .toFloat()

    val autoplayEnabled by coordinator.autoplayEnabled.collectAsStateWithLifecycle()

    val rawRatio = params.dimensions?.let { (w, h) -> w.toFloat() / h.toFloat() } ?: 1f
    val clampedRatio = rawRatio.coerceAtLeast(0.5f)

    var isVisible by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var hasFirstFrame by remember { mutableStateOf(false) }

    val player =
        remember(params.playerUri) {
            ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
                setMediaItem(MediaItem.fromUri(params.playerUri))
                prepare()
            }
        }

    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onRenderedFirstFrame() {
                    hasFirstFrame = true
                    isBuffering = false
                }
            }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    DisposableEffect(autoplayEnabled, isVisible) {
        player.playWhenReady = autoplayEnabled && isVisible
        onDispose { }
    }

    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .aspectRatio(clampedRatio)
                .clip(shape)
                .background(Color.Black)
                .semantics {
                    this.contentDescription = a11yLabel
                    this.stateDescription = if (isPlaying) "Playing" else "Paused"
                }.onGloballyPositioned { coords ->
                    val bounds = coords.boundsInWindow()
                    val viewTop = bounds.top
                    val viewBottom = bounds.bottom
                    val viewHeight = bounds.height
                    if (viewHeight > 0f && windowHeightPx > 0f) {
                        val visibleTop = viewTop.coerceIn(0f, windowHeightPx)
                        val visibleBottom = viewBottom.coerceIn(0f, windowHeightPx)
                        val visibleHeight = max(0f, visibleBottom - visibleTop)
                        val visibleFraction = (visibleHeight / viewHeight).coerceIn(0f, 1f)
                        isVisible = visibleFraction > 0.2f
                        player.playWhenReady = autoplayEnabled && isVisible
                    }
                }.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    if (player.isPlaying) player.pause() else player.play()
                },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    this.player = player
                    layoutParams =
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Poster image until first frame
        if (!hasFirstFrame && !thumb.isNullOrBlank()) {
            AsyncImage(
                model = thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Buffer spinner
        if (isBuffering && !hasFirstFrame) {
            CircularProgressIndicator(
                color = Color.White,
                modifier =
                    Modifier
                        .size(36.dp)
                        .align(Alignment.Center),
            )
        }

        // Paused state scrim and play button
        if (!isPlaying) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f)),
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
        }

        // GIF badge and Alt badge bottom-right
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
        ) {
            GifBadge()
            if (!altText.isNullOrBlank()) {
                AltBadge(text = altText)
            }
        }
    }
}

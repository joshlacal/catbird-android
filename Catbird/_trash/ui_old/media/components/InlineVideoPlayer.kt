package blue.catbird.ui.media.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage

@Composable
fun InlineVideoPlayer(
  videoUrl: String,
  thumbnailUrl: String?,
  onExpandToFullscreen: () -> Unit,
  modifier: Modifier = Modifier,
  aspectRatio: Float = 16f / 9f,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  var isStarted by remember { mutableStateOf(false) }
  var isPlaying by remember { mutableStateOf(false) }
  var isBuffering by remember { mutableStateOf(false) }

  val exoPlayer = remember {
    ExoPlayer.Builder(context).build().apply {
      volume = 0f // auto-mute
      repeatMode = Player.REPEAT_MODE_ALL
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_PAUSE) exoPlayer.pause()
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      exoPlayer.release()
    }
  }

  DisposableEffect(exoPlayer) {
    val listener = object : Player.Listener {
      override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
      override fun onPlaybackStateChanged(state: Int) {
        isBuffering = state == Player.STATE_BUFFERING
      }
    }
    exoPlayer.addListener(listener)
    onDispose { exoPlayer.removeListener(listener) }
  }

  Box(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(max = 300.dp)
      .clip(RoundedCornerShape(12.dp))
      .clickable {
        if (!isStarted) {
          exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(videoUrl)))
          exoPlayer.prepare()
          exoPlayer.playWhenReady = true
          isStarted = true
        } else {
          onExpandToFullscreen()
        }
      },
  ) {
    if (!isStarted) {
      // Thumbnail preview
      if (thumbnailUrl != null) {
        AsyncImage(
          model = thumbnailUrl,
          contentDescription = "Video thumbnail",
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio),
        )
      } else {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        )
      }

      // Play button overlay
      Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.6f),
        modifier = Modifier
          .size(56.dp)
          .align(Alignment.Center),
      ) {
        Icon(
          imageVector = Icons.Default.PlayArrow,
          contentDescription = "Play video",
          tint = Color.White,
          modifier = Modifier
            .padding(12.dp)
            .size(32.dp),
        )
      }
    } else {
      // Video player
      AndroidView(
        factory = { ctx ->
          PlayerView(ctx).apply {
            player = exoPlayer
            useController = false
          }
        },
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(aspectRatio),
      )

      // Buffering indicator
      if (isBuffering) {
        CircularProgressIndicator(
          color = Color.White,
          modifier = Modifier
            .size(32.dp)
            .align(Alignment.Center),
        )
      }

      // Tap to pause/play
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(aspectRatio)
          .clickable {
            if (isPlaying) exoPlayer.pause() else exoPlayer.play()
          },
      )

      // Muted badge
      Surface(
        shape = RoundedCornerShape(4.dp),
        color = Color.Black.copy(alpha = 0.6f),
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.VolumeOff,
          contentDescription = "Muted",
          tint = Color.White,
          modifier = Modifier
            .padding(4.dp)
            .size(16.dp),
        )
      }
    }
  }
}

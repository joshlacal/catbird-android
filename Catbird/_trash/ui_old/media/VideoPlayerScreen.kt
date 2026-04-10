package blue.catbird.ui.media

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun VideoPlayerScreen(
  videoUrl: String,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  autoPlay: Boolean = true,
  startMuted: Boolean = false,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val exoPlayer = remember {
    ExoPlayer.Builder(context).build().apply {
      val uri = Uri.parse(videoUrl)
      val mediaItem = MediaItem.fromUri(uri)

      if (videoUrl.contains(".m3u8", ignoreCase = true)) {
        val hlsSource = HlsMediaSource.Factory(
          androidx.media3.datasource.DefaultDataSource.Factory(context)
        ).createMediaSource(mediaItem)
        setMediaSource(hlsSource)
      } else {
        setMediaItem(mediaItem)
      }

      prepare()
      playWhenReady = autoPlay
      if (startMuted) volume = 0f
    }
  }

  var isPlaying by remember { mutableStateOf(autoPlay) }
  var isMuted by remember { mutableStateOf(startMuted) }
  var isBuffering by remember { mutableStateOf(true) }
  var showControls by remember { mutableStateOf(true) }
  var currentPosition by remember { mutableLongStateOf(0L) }
  var duration by remember { mutableLongStateOf(0L) }
  var volume by remember { mutableFloatStateOf(if (startMuted) 0f else 1f) }

  // Player listener
  DisposableEffect(exoPlayer) {
    val listener = object : Player.Listener {
      override fun onIsPlayingChanged(playing: Boolean) {
        isPlaying = playing
      }

      override fun onPlaybackStateChanged(playbackState: Int) {
        isBuffering = playbackState == Player.STATE_BUFFERING
        if (playbackState == Player.STATE_READY) {
          duration = exoPlayer.duration.coerceAtLeast(0L)
        }
      }
    }
    exoPlayer.addListener(listener)
    onDispose { exoPlayer.removeListener(listener) }
  }

  // Position tracker
  LaunchedEffect(isPlaying) {
    while (isPlaying) {
      currentPosition = exoPlayer.currentPosition.coerceAtLeast(0L)
      delay(500)
    }
  }

  // Auto-hide controls
  LaunchedEffect(showControls) {
    if (showControls && isPlaying) {
      delay(3000)
      showControls = false
    }
  }

  // Lifecycle awareness
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_PAUSE -> exoPlayer.pause()
        Lifecycle.Event.ON_RESUME -> {
          if (isPlaying) exoPlayer.play()
        }
        else -> {}
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      exoPlayer.release()
    }
  }

  BackHandler { onDismiss() }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(Color.Black)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
      ) {
        showControls = !showControls
      },
  ) {
    // Video surface
    AndroidView(
      factory = { ctx ->
        PlayerView(ctx).apply {
          player = exoPlayer
          useController = false
        }
      },
      modifier = Modifier.fillMaxSize(),
    )

    // Loading indicator
    if (isBuffering) {
      CircularProgressIndicator(
        color = Color.White,
        modifier = Modifier
          .size(48.dp)
          .align(Alignment.Center),
      )
    }

    // Controls overlay
    AnimatedVisibility(
      visible = showControls,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.fillMaxSize(),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(Color.Black.copy(alpha = 0.3f)),
      ) {
        // Top bar
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .align(Alignment.TopStart),
        ) {
          IconButton(
            onClick = onDismiss,
            colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = "Close",
            )
          }
        }

        // Center play/pause
        IconButton(
          onClick = {
            if (isPlaying) exoPlayer.pause() else exoPlayer.play()
          },
          colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
          modifier = Modifier
            .size(64.dp)
            .align(Alignment.Center),
        ) {
          Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            modifier = Modifier.size(48.dp),
          )
        }

        // Bottom controls
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
          // Seek bar
          Slider(
            value = if (duration > 0) currentPosition.toFloat() / duration.toFloat() else 0f,
            onValueChange = { fraction ->
              val seekPosition = (fraction * duration).toLong()
              exoPlayer.seekTo(seekPosition)
              currentPosition = seekPosition
            },
            colors = SliderDefaults.colors(
              thumbColor = Color.White,
              activeTrackColor = Color.White,
              inactiveTrackColor = Color.White.copy(alpha = 0.3f),
            ),
            modifier = Modifier.fillMaxWidth(),
          )

          Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
          ) {
            // Time display
            Text(
              text = "${formatDuration(currentPosition)} / ${formatDuration(duration)}",
              style = MaterialTheme.typography.labelSmall,
              color = Color.White,
            )

            // Volume toggle
            IconButton(
              onClick = {
                isMuted = !isMuted
                val newVolume = if (isMuted) 0f else 1f
                exoPlayer.volume = newVolume
                volume = newVolume
              },
              colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
            ) {
              Icon(
                imageVector = if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                contentDescription = if (isMuted) "Unmute" else "Mute",
              )
            }
          }
        }
      }
    }
  }
}

private fun formatDuration(millis: Long): String {
  val totalSeconds = millis / 1000
  val minutes = totalSeconds / 60
  val seconds = totalSeconds % 60
  return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

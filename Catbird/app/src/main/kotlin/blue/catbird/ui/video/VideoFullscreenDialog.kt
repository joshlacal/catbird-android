package blue.catbird.ui.video

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionOff
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import blue.catbird.R
import blue.catbird.ui.adaptive.ConfigureDialogWindowForEdgeToEdge
import blue.catbird.ui.adaptive.TabletopContainer
import blue.catbird.ui.adaptive.currentDevicePosture
import blue.catbird.ui.components.AltTextButton
import blue.catbird.ui.components.MediaOverlayIconButton
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.video.pip.LocalVideoPipManager
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun VideoFullscreenDialog(
    playerKey: String,
    mediaUri: String,
    alt: String?,
    coordinator: FeedPlaybackCoordinator,
    mimeType: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val videoPipManager = LocalVideoPipManager.current
    val player = coordinator.acquirePlayer(playerKey, mediaUri, mimeType)
    val posture = currentDevicePosture()
    val captionsEnabled by coordinator.captionsEnabled.collectAsStateWithLifecycle()
    var captionsAvailable by remember(player) { mutableStateOf(VideoCaptions.available(player.currentTracks)) }

    LaunchedEffect(Unit) {
        coordinator.setMuted(false)
        player.volume = 1f
        player.playWhenReady = true
    }

    DisposableEffect(player, coordinator) {
        val captionsListener =
            object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    captionsAvailable = VideoCaptions.available(tracks)
                }

                override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
                    if (VideoCaptions.available(player.currentTracks)) {
                        val textEnabled = C.TRACK_TYPE_TEXT !in parameters.disabledTrackTypes
                        if (textEnabled != coordinator.captionsEnabled.value) {
                            coordinator.setCaptionsEnabled(textEnabled)
                        }
                    }
                }
            }
        captionsAvailable = VideoCaptions.available(player.currentTracks)
        player.addListener(captionsListener)
        onDispose {
            player.removeListener(captionsListener)
        }
    }

    DisposableEffect(player) {
        videoPipManager?.registerPlayer(
            player = player,
            width = 16,
            height = 9,
        )

        if (activity != null) {
            val window = activity.window
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            // The feed coordinator owns this player; PiP keeps it registered while showing.
            videoPipManager?.detachOwner(player)
            if (activity != null) {
                val insetsController = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Dialog windows are not drawn in the PiP window; MainActivity renders the PiP surface,
    // so leave once PiP starts (also covers system auto-enter on Home).
    val pipState = videoPipManager?.state?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(pipState?.inPip) {
        if (pipState?.inPip == true) onDismiss()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        ConfigureDialogWindowForEdgeToEdge(hideSystemBars = true)

        BackHandler(enabled = true) {
            onDismiss()
        }

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .semantics {
                        this.contentDescription = alt ?: "Video"
                    },
        ) {
            TabletopContainer(
                posture = posture,
                topContent = {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    useController = !posture.isTabletop
                                    setShowSubtitleButton(!posture.isTabletop)
                                    this.player = player
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        VideoFullscreenOverlayChrome(
                            onDismiss = onDismiss,
                            showPipButton = videoPipManager?.isPipSupported == true,
                            onEnterPip = {
                                activity?.let {
                                    if (videoPipManager?.requestPipHandoff(it) == true) onDismiss()
                                }
                            },
                            alt = null,
                        )
                    }
                },
                bottomContent = {
                    TabletopVideoControls(
                        player = player,
                        alt = alt,
                        onClose = onDismiss,
                        onEnterPip = {
                            activity?.let {
                                if (videoPipManager?.requestPipHandoff(it) == true) onDismiss()
                            }
                        },
                        captionsAvailable = captionsAvailable,
                        captionsEnabled = captionsEnabled,
                        onToggleCaptions = { coordinator.setCaptionsEnabled(!captionsEnabled) },
                    )
                },
                standardContent = {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    useController = true
                                    setShowSubtitleButton(true)
                                    this.player = player
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        VideoFullscreenOverlayChrome(
                            onDismiss = onDismiss,
                            showPipButton = videoPipManager?.isPipSupported == true,
                            onEnterPip = {
                                activity?.let {
                                    if (videoPipManager?.requestPipHandoff(it) == true) onDismiss()
                                }
                            },
                            alt = alt,
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun VideoFullscreenOverlayChrome(
    onDismiss: () -> Unit,
    showPipButton: Boolean,
    onEnterPip: () -> Unit,
    alt: String?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        MediaOverlayIconButton(
            onClick = onDismiss,
            imageVector = Icons.Default.Close,
            contentDescription = "Close",
            modifier =
                Modifier
                    .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                    .padding(8.dp)
                    .align(Alignment.TopStart),
        )

        if (showPipButton) {
            MediaOverlayIconButton(
                onClick = onEnterPip,
                imageVector = Icons.Default.PictureInPictureAlt,
                contentDescription = "Picture in Picture",
                modifier =
                    Modifier
                        .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                        .padding(8.dp)
                        .align(Alignment.TopEnd),
            )
        }

        if (!alt.isNullOrBlank()) {
            AltTextButton(
                text = alt,
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets())
                        .padding(16.dp),
            )
        }
    }
}

@Composable
fun TabletopVideoControls(
    player: Player,
    alt: String?,
    onClose: () -> Unit,
    onEnterPip: () -> Unit,
    modifier: Modifier = Modifier,
    captionsAvailable: Boolean = false,
    captionsEnabled: Boolean = false,
    onToggleCaptions: () -> Unit = {},
) {
    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var currentPosMs by remember { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var durationMs by remember { mutableLongStateOf(player.duration.coerceAtLeast(0L)) }
    var isMuted by remember { mutableStateOf(player.volume == 0f) }

    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) {
                        durationMs = player.duration.coerceAtLeast(0L)
                    }
                }
            }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            currentPosMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
            delay(250)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets())
                    .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Header: Title / Alt description and window actions (PiP, Close)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.misc_now_playing),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (!alt.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = alt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(onClick = onEnterPip) {
                        Icon(
                            imageVector = Icons.Default.PictureInPictureAlt,
                            contentDescription = "Picture in Picture",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Middle: Ergonomic Scrubbing Timeline
            Column {
                val posSec = (currentPosMs / 1000).toInt()
                val durSec = (durationMs / 1000).toInt()
                val timeLabel =
                    String.format(
                        java.util.Locale.US,
                        "%d:%02d / %d:%02d",
                        posSec / 60,
                        posSec % 60,
                        durSec / 60,
                        durSec % 60,
                    )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(text = timeLabel, style = MaterialTheme.typography.labelSmall)
                }

                val progress = if (durationMs > 0L) (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                Slider(
                    value = progress,
                    onValueChange = { fraction ->
                        val targetMs = (fraction * durationMs).toLong()
                        player.seekTo(targetMs)
                        currentPosMs = targetMs
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Bottom: Desk Action Controls (Play/Pause, Skip, Mute, PiP)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { player.seekTo((player.currentPosition - 10000).coerceAtLeast(0L)) }) {
                    Icon(Icons.Default.FastRewind, contentDescription = "Rewind 10 seconds")
                }

                IconButton(
                    onClick = {
                        if (player.isPlaying) player.pause() else player.play()
                    },
                    modifier =
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(32.dp),
                    )
                }

                IconButton(onClick = { player.seekTo((player.currentPosition + 10000).coerceAtMost(player.duration)) }) {
                    Icon(Icons.Default.FastForward, contentDescription = "Fast forward 10 seconds")
                }

                IconButton(
                    onClick = {
                        isMuted = !isMuted
                        player.volume = if (isMuted) 0f else 1f
                    },
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeMute else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (isMuted) "Unmute" else "Mute",
                    )
                }

                if (captionsAvailable) {
                    IconButton(
                        onClick = onToggleCaptions,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (captionsEnabled) Icons.Filled.ClosedCaption else Icons.Filled.ClosedCaptionOff,
                            contentDescription = if (captionsEnabled) "Turn captions off" else "Turn captions on",
                            tint =
                                if (captionsEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                        )
                    }
                }
            }
        }
    }
}

package blue.catbird.ui.video

import android.app.Activity
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionOff
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.ui.PlayerView
import blue.catbird.R
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.adaptive.ConfigureDialogWindowForEdgeToEdge
import blue.catbird.ui.adaptive.TabletopContainer
import blue.catbird.ui.adaptive.currentDevicePosture
import blue.catbird.ui.components.AltTextButton
import blue.catbird.ui.components.MediaOverlayIconButton
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.lightbox.computeLightboxDismissTransform
import blue.catbird.ui.video.pip.LocalVideoPipManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal const val FULLSCREEN_CHROME_AUTO_HIDE_MS = 3_000L
private const val SEEK_SKIP_MS = 10_000L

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
    val density = LocalDensity.current
    val videoPipManager = LocalVideoPipManager.current
    val player = coordinator.acquirePlayer(playerKey, mediaUri, mimeType)
    val posture = currentDevicePosture()
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val dismissResetSpec = CatbirdMotion.spatialFast<Float>()
    val showControls = if (reduceMotion) EnterTransition.None else CatbirdMotionTransitions.fadeInFast()
    val hideControls = if (reduceMotion) ExitTransition.None else CatbirdMotionTransitions.fadeOutFast()

    val muted by coordinator.muted.collectAsStateWithLifecycle()
    val captionsEnabled by coordinator.captionsEnabled.collectAsStateWithLifecycle()
    var isPlaying by remember(player) { mutableStateOf(player.isPlaying) }
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    var chromeVisible by remember { mutableStateOf(true) }
    var chromeInteractionTick by remember { mutableIntStateOf(0) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableStateOf<Long?>(null) }
    var altDialogOpen by remember { mutableStateOf(false) }

    val predictiveBackProgress = remember { Animatable(0f) }
    var predictiveSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    val playbackPosition =
        rememberPlaybackPositionState(
            player = player,
            isActive = isPlaying,
            isScrubbing = isScrubbing,
        )

    LaunchedEffect(Unit) {
        coordinator.setMuted(false)
        player.volume = 1f
        player.playWhenReady = true
    }

    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onTracksChanged(newTracks: Tracks) {
                    tracks = newTracks
                }
            }
        tracks = player.currentTracks
        player.addListener(listener)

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
            player.removeListener(listener)
            // The feed coordinator owns this player; PiP keeps it registered while showing.
            videoPipManager?.detachOwner(player)
            if (activity != null) {
                val insetsController = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val captionsAvailable = VideoCaptions.available(tracks)
    val showCaptions = captionsEnabled && captionsAvailable

    // Unified 3-second auto-hide timer that resets on interaction and pauses while scrubbing or paused.
    val isInteractingWithOverlay = isScrubbing || altDialogOpen
    val shouldAutoHideChrome = chromeVisible && isPlaying && !isInteractingWithOverlay
    LaunchedEffect(shouldAutoHideChrome, chromeInteractionTick) {
        if (shouldAutoHideChrome) {
            delay(FULLSCREEN_CHROME_AUTO_HIDE_MS)
            chromeVisible = false
        }
    }

    // Dialog windows are not drawn in the PiP window; MainActivity renders the PiP surface,
    // so leave once PiP starts (also covers system auto-enter on Home).
    val pipState = videoPipManager?.state?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(pipState?.inPip) {
        if (pipState?.inPip == true) onDismiss()
    }

    fun registerInteraction() {
        chromeVisible = true
        chromeInteractionTick++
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

        PredictiveBackHandler(enabled = true) { progress ->
            try {
                progress.collect { backEvent ->
                    predictiveSwipeEdge = backEvent.swipeEdge
                    predictiveBackProgress.snapTo(backEvent.progress)
                }
                onDismiss()
            } catch (_: CancellationException) {
                if (reduceMotion) {
                    predictiveBackProgress.snapTo(0f)
                } else {
                    predictiveBackProgress.animateTo(0f, dismissResetSpec)
                }
            }
        }

        val dismissDistancePx = with(density) { 120.dp.toPx() }
        val dismissTransform =
            computeLightboxDismissTransform(
                predictiveBackProgress = predictiveBackProgress.value,
                swipeEdge = predictiveSwipeEdge,
                verticalDragOffsetPx = 0f,
                dismissDistancePx = dismissDistancePx,
                densityScale = density.density,
                reduceMotion = reduceMotion,
            )

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dismissTransform.scrimAlpha))
                    .semantics {
                        this.contentDescription = alt ?: "Video"
                    },
        ) {
            TabletopContainer(
                posture = posture,
                topContent = {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = dismissTransform.scale
                                    scaleY = dismissTransform.scale
                                    translationX = dismissTransform.translationXPx
                                    translationY = dismissTransform.translationYPx
                                    clip = dismissTransform.cornerRadiusDp > 0f
                                    shape = RoundedCornerShape(dismissTransform.cornerRadiusDp.dp)
                                },
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    useController = false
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
                            modifier = Modifier.graphicsLayer { alpha = dismissTransform.chromeAlpha },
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
                        captionsEnabled = showCaptions,
                        onToggleCaptions = { coordinator.setCaptionsEnabled(!captionsEnabled) },
                        muted = muted,
                        onToggleMute = {
                            val nextMuted = !muted
                            coordinator.setMuted(nextMuted)
                            player.volume = if (nextMuted) 0f else 1f
                        },
                    )
                },
                standardContent = {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = dismissTransform.scale
                                    scaleY = dismissTransform.scale
                                    translationX = dismissTransform.translationXPx
                                    translationY = dismissTransform.translationYPx
                                    clip = dismissTransform.cornerRadiusDp > 0f
                                    shape = RoundedCornerShape(dismissTransform.cornerRadiusDp.dp)
                                },
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    useController = false
                                    this.player = player
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        // Single tap toggles unified Compose chrome visibility.
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClickLabel = if (chromeVisible) "Hide controls" else "Show controls",
                                    ) {
                                        chromeVisible = !chromeVisible
                                        if (chromeVisible) {
                                            chromeInteractionTick++
                                        }
                                    },
                        )

                        AnimatedVisibility(
                            visible = chromeVisible,
                            enter = showControls,
                            exit = hideControls,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = dismissTransform.chromeAlpha },
                        ) {
                            VideoFullscreenOverlayChrome(
                                onDismiss = onDismiss,
                                showPipButton = videoPipManager?.isPipSupported == true,
                                onEnterPip = {
                                    activity?.let {
                                        if (videoPipManager?.requestPipHandoff(it) == true) onDismiss()
                                    }
                                },
                                alt = alt,
                                showTransportControls = true,
                                isPlaying = isPlaying,
                                positionMs = scrubPreviewMs ?: playbackPosition.positionMs,
                                durationMs = playbackPosition.durationMs,
                                muted = muted,
                                captionsAvailable = captionsAvailable,
                                showCaptions = showCaptions,
                                onTogglePlayPause = {
                                    registerInteraction()
                                    if (player.isPlaying) player.pause() else player.play()
                                },
                                onRewind = {
                                    registerInteraction()
                                    player.seekTo((player.currentPosition - SEEK_SKIP_MS).coerceAtLeast(0L))
                                },
                                onFastForward = {
                                    registerInteraction()
                                    val maxDur = player.duration.coerceAtLeast(0L)
                                    val target =
                                        if (maxDur > 0L) {
                                            (player.currentPosition + SEEK_SKIP_MS).coerceAtMost(maxDur)
                                        } else {
                                            player.currentPosition + SEEK_SKIP_MS
                                        }
                                    player.seekTo(target)
                                },
                                onToggleMute = {
                                    registerInteraction()
                                    val nextMuted = !muted
                                    coordinator.setMuted(nextMuted)
                                    player.volume = if (nextMuted) 0f else 1f
                                },
                                onToggleCaptions = {
                                    registerInteraction()
                                    coordinator.setCaptionsEnabled(!captionsEnabled)
                                },
                                onSeekFinished = { targetMs ->
                                    scrubPreviewMs = null
                                    player.seekTo(targetMs)
                                    registerInteraction()
                                },
                                onScrubPreview = { previewMs ->
                                    scrubPreviewMs = previewMs
                                },
                                onScrubbingChanged = { scrubbing ->
                                    isScrubbing = scrubbing
                                    if (!scrubbing) {
                                        scrubPreviewMs = null
                                        registerInteraction()
                                    }
                                },
                                onAltDialogVisibilityChanged = { open ->
                                    altDialogOpen = open
                                    if (!open) registerInteraction()
                                },
                            )
                        }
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
    showTransportControls: Boolean = false,
    isPlaying: Boolean = false,
    positionMs: Long = 0L,
    durationMs: Long = 0L,
    muted: Boolean = false,
    captionsAvailable: Boolean = false,
    showCaptions: Boolean = false,
    onTogglePlayPause: () -> Unit = {},
    onRewind: () -> Unit = {},
    onFastForward: () -> Unit = {},
    onToggleMute: () -> Unit = {},
    onToggleCaptions: () -> Unit = {},
    onSeekFinished: (Long) -> Unit = {},
    onScrubPreview: (Long) -> Unit = {},
    onScrubbingChanged: (Boolean) -> Unit = {},
    onAltDialogVisibilityChanged: (Boolean) -> Unit = {},
) {
    val topScrim =
        remember {
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color.Black.copy(alpha = 0.72f),
                        Color.Black.copy(alpha = 0.28f),
                        Color.Transparent,
                    ),
            )
        }
    val bottomScrim =
        remember {
            Brush.verticalGradient(
                colors =
                    listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.45f),
                        Color.Black.copy(alpha = 0.85f),
                    ),
            )
        }

    Box(modifier = modifier.fillMaxSize()) {
        // Top protective scrim & top bar: Close at top-start, ALT + PiP at top-end with 8 dp gutter.
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(topScrim)
                    .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        ) {
            MediaOverlayIconButton(
                onClick = onDismiss,
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!alt.isNullOrBlank()) {
                    AltTextButton(
                        text = alt,
                        compact = true,
                        onDialogVisibilityChanged = onAltDialogVisibilityChanged,
                    )
                }

                if (showPipButton) {
                    MediaOverlayIconButton(
                        onClick = onEnterPip,
                        imageVector = Icons.Default.PictureInPictureAlt,
                        contentDescription = "Picture in Picture",
                    )
                }
            }
        }

        if (showTransportControls) {
            // Center transport cluster: Rewind 10s, Play/Pause, Fast forward 10s
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.Center),
            ) {
                MediaOverlayIconButton(
                    onClick = onRewind,
                    imageVector = Icons.Default.Replay10,
                    contentDescription = "Rewind 10 seconds",
                    visualSize = 48.dp,
                    iconSize = 24.dp,
                )

                MediaOverlayIconButton(
                    onClick = onTogglePlayPause,
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    visualSize = 64.dp,
                    iconSize = 32.dp,
                )

                MediaOverlayIconButton(
                    onClick = onFastForward,
                    imageVector = Icons.Default.Forward10,
                    contentDescription = "Fast forward 10 seconds",
                    visualSize = 48.dp,
                    iconSize = 24.dp,
                )
            }

            // Bottom protective scrim & transport deck
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(bottomScrim)
                        .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets())
                        .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VideoTimecodeText(
                        text = formatVideoTime(positionMs),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VideoTimecodeText(
                            text = formatVideoTime(durationMs),
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium,
                        )

                        MediaOverlayIconButton(
                            onClick = onToggleMute,
                            imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (muted) "Unmute" else "Mute",
                        )

                        if (captionsAvailable) {
                            MediaOverlayIconButton(
                                onClick = onToggleCaptions,
                                imageVector = if (showCaptions) Icons.Filled.ClosedCaption else Icons.Filled.ClosedCaptionOff,
                                contentDescription = if (showCaptions) "Turn captions off" else "Turn captions on",
                                selected = showCaptions,
                            )
                        }
                    }
                }

                VideoScrubBar(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onSeekFinished = onSeekFinished,
                    onScrubPreview = onScrubPreview,
                    onScrubbingChanged = onScrubbingChanged,
                )
            }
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
    muted: Boolean? = null,
    onToggleMute: (() -> Unit)? = null,
) {
    var isPlaying by remember(player) { mutableStateOf(player.isPlaying) }
    var localMuted by remember(player) { mutableStateOf(player.volume == 0f) }
    val isMuted = muted ?: localMuted
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableStateOf<Long?>(null) }

    val playbackPosition =
        rememberPlaybackPositionState(
            player = player,
            isActive = isPlaying,
            isScrubbing = isScrubbing,
        )

    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
            }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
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
            // Header: Title / Alt description and window actions (PiP, Close) with 8 dp gutter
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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

            // Middle: Ergonomic Scrubbing Timeline with tabular numerals & deferred seek
            Column {
                val displayedPosMs = scrubPreviewMs ?: playbackPosition.positionMs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    VideoTimecodeText(
                        text = formatVideoTime(displayedPosMs),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    VideoTimecodeText(
                        text = formatVideoTime(playbackPosition.durationMs),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                VideoScrubBar(
                    positionMs = displayedPosMs,
                    durationMs = playbackPosition.durationMs,
                    onSeekFinished = { targetMs ->
                        scrubPreviewMs = null
                        player.seekTo(targetMs)
                    },
                    onScrubPreview = { previewMs ->
                        scrubPreviewMs = previewMs
                    },
                    onScrubbingChanged = { scrubbing ->
                        isScrubbing = scrubbing
                        if (!scrubbing) scrubPreviewMs = null
                    },
                    inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f),
                    thumbRingColor = MaterialTheme.colorScheme.surfaceContainer,
                )
            }

            // Bottom: Desk Action Controls (Play/Pause, Skip, Mute, Captions)
            TabletopDeskActionControls(
                isPlaying = isPlaying,
                isMuted = isMuted,
                captionsAvailable = captionsAvailable,
                captionsEnabled = captionsEnabled,
                onRewind = { player.seekTo((player.currentPosition - SEEK_SKIP_MS).coerceAtLeast(0L)) },
                onTogglePlayPause = { if (player.isPlaying) player.pause() else player.play() },
                onFastForward = {
                    val maxDur = player.duration.coerceAtLeast(0L)
                    val target =
                        if (maxDur > 0L) {
                            (player.currentPosition + SEEK_SKIP_MS).coerceAtMost(maxDur)
                        } else {
                            player.currentPosition + SEEK_SKIP_MS
                        }
                    player.seekTo(target)
                },
                onToggleMute = {
                    if (onToggleMute != null) {
                        onToggleMute()
                    } else {
                        localMuted = !localMuted
                        player.volume = if (localMuted) 0f else 1f
                    }
                },
                onToggleCaptions = onToggleCaptions,
            )
        }
    }
}

@Composable
private fun TabletopDeskActionControls(
    isPlaying: Boolean,
    isMuted: Boolean,
    captionsAvailable: Boolean,
    captionsEnabled: Boolean,
    onRewind: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onFastForward: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleCaptions: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onRewind) {
            Icon(Icons.Default.FastRewind, contentDescription = "Rewind 10 seconds")
        }

        IconButton(
            onClick = onTogglePlayPause,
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

        IconButton(onClick = onFastForward) {
            Icon(Icons.Default.FastForward, contentDescription = "Fast forward 10 seconds")
        }

        IconButton(onClick = onToggleMute) {
            Icon(
                imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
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

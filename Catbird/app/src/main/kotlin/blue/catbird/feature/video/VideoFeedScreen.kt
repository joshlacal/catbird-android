package blue.catbird.feature.video

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import blue.catbird.R
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalUiPreferences
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.LocalPostActionController
import blue.catbird.ui.components.rememberHapticFeedbackController
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.moderation.ModeratedPostContent
import kotlinx.coroutines.delay

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoFeedScreen(
    onBack: () -> Unit,
    onAuthorClick: (String) -> Unit,
    onPostClick: (String) -> Unit,
    onReplyClick: (String) -> Unit = {},
    onQuoteClick: (String) -> Unit = {},
    viewModel: VideoPagerViewModel = hiltViewModel<VideoFeedViewModel>(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    if (uiState.isLoading) {
        VideoFeedDarkFallbackSurface(onBack = onBack) {
            CircularProgressIndicator(color = Color.White)
        }
        return
    }

    val videoError = uiState.error
    if (videoError != null && uiState.items.isEmpty()) {
        VideoFeedDarkFallbackSurface(onBack = onBack) {
            CatbirdErrorState(
                error = videoError,
                onRetry = { viewModel.retry() },
                secondaryActions = {
                    OutlinedButton(onClick = onBack, shape = CircleShape, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.misc_go_back))
                    }
                },
            )
        }
        return
    }

    if (uiState.items.isEmpty()) {
        VideoFeedDarkFallbackSurface(onBack = onBack) {
            CatbirdEmptyState(
                title = "No videos found",
                message = "There are no videos in this feed right now.",
                actionLabel = "Go back",
                onAction = onBack,
                icon = Icons.Filled.VideocamOff,
                companionSlot = {
                    CatbirdBirdCompanion(
                        size = 64.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                    )
                },
            )
        }
        return
    }

    val postActionController = LocalPostActionController.current
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.interactionErrors.collect { error ->
            snackbarHostState.currentSnackbarData?.dismiss()
            val result =
                snackbarHostState.showSnackbar(
                    message = error.message,
                    actionLabel = "Retry",
                    duration = SnackbarDuration.Short,
                )
            if (result == SnackbarResult.ActionPerformed) {
                error.retry()
            }
        }
    }

    var controls by rememberSaveable(stateSaver = VideoFeedControlsSaver) {
        mutableStateOf(VideoFeedControlsState())
    }

    VideoFeedPager(
        uiState = uiState,
        onBack = onBack,
        onPageChanged = viewModel::onPageChanged,
        snackbarHostState = snackbarHostState,
    ) { item, isCurrentPage ->
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ModeratedPostContent(item.post.uri, item.post.moderationListUi) {
                val mediaUi = item.post.moderationMediaUi?.takeUnless { it == item.post.moderationListUi }
                ModeratedPostContent(item.post.uri, mediaUi) {
                    VideoFeedPageItem(
                        item = item,
                        isPlaying = isCurrentPage,
                        muted = controls.muted,
                        captionsEnabled = controls.captionsEnabled,
                        onToggleMute = { controls = controls.toggleMute() },
                        onToggleCaptions = { controls = controls.toggleCaptions() },
                        onAuthorClick = { onAuthorClick(item.post.author.did) },
                        onFollowClick = { viewModel.toggleFollow(item.post) },
                        onPostClick = { onPostClick(item.post.uri) },
                        onLikeClick = { viewModel.toggleLike(item.post) },
                        onRepostClick = { viewModel.toggleRepost(item.post) },
                        onQuoteClick = { onQuoteClick(item.post.uri) },
                        onReplyClick = { onReplyClick(item.post.uri) },
                        onBookmarkClick = { viewModel.toggleBookmark(item.post) },
                        onShareClick = { postActionController?.openShare(item.post) },
                        onMoreClick = {
                            postActionController?.openMenu(
                                post = item.post,
                                onShowMore = { viewModel.showMore(item.post) },
                                onShowLess = { viewModel.showLess(item.post) },
                            )
                        },
                    )
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VideoFeedPager(
    uiState: VideoFeedUiState,
    onBack: () -> Unit,
    onPageChanged: (Int) -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    page: @Composable (VideoFeedItem, Boolean) -> Unit,
) {
    val initialPage = uiState.currentIndex.coerceIn(0, uiState.items.lastIndex)
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { uiState.items.size })
    LaunchedEffect(pagerState) {
        // A restored numeric index may no longer refer to the URI resolved by the feed.
        if (pagerState.currentPage != initialPage) pagerState.scrollToPage(initialPage)
        snapshotFlow { pagerState.currentPage }.collect { onPageChanged(it) }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        VerticalPager(
            state = pagerState,
            key = { uiState.items[it].post.uri },
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            page(uiState.items[pageIndex], pagerState.currentPage == pageIndex)
        }

        // Top bar
        IconButton(
            onClick = onBack,
            modifier =
                Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                    .padding(start = 16.dp, top = 8.dp)
                    .size(48.dp)
                    .background(Color.Black, CircleShape),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = Color.White,
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = SCRUB_BAR_CLEARANCE + 8.dp),
        )
    }
}

@Composable
private fun VideoFeedDarkFallbackSurface(
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val accentColor = LocalAccentColor.current
    val uiPreferences = LocalUiPreferences.current
    val accessibilityPreferences = LocalAccessibilityPreferences.current
    CatbirdTheme(
        darkTheme = true,
        darkThemeMode = DarkThemeMode.TrueBlack,
        accentColor = accentColor,
        useEditorialTypography = uiPreferences.fontFamily == AppFontFamily.THEME,
        accessibilityPreferences = accessibilityPreferences,
        uiPreferences = uiPreferences,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                content()
            }
            IconButton(
                onClick = onBack,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                        .padding(start = 16.dp, top = 8.dp)
                        .size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoFeedPageItem(
    item: VideoFeedItem,
    isPlaying: Boolean,
    muted: Boolean,
    captionsEnabled: Boolean,
    onToggleMute: () -> Unit,
    onToggleCaptions: () -> Unit,
    onAuthorClick: () -> Unit,
    onFollowClick: () -> Unit,
    onPostClick: () -> Unit,
    onLikeClick: () -> Unit,
    onRepostClick: () -> Unit,
    onQuoteClick: () -> Unit,
    onReplyClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onShareClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val audioAttributes =
        remember {
            AudioAttributes
                .Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()
        }
    // Keyed on the stream: a recycled pager slot must not keep playing the previous video.
    val exoPlayer =
        remember(item.playlistUrl) {
            ExoPlayer
                .Builder(context)
                .setHandleAudioBecomingNoisy(true)
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    setMediaItem(MediaItem.fromUri(item.playlistUrl.toUri()))
                    prepare()
                }
        }
    var playback by remember(item.playlistUrl) { mutableStateOf(VideoFeedPlaybackState()) }

    LaunchedEffect(exoPlayer, isPlaying) {
        playback = playback.onPageActiveChanged(isPlaying)
    }

    LaunchedEffect(exoPlayer, muted) {
        // A silent clip must not interrupt audio from another app.
        exoPlayer.setAudioAttributes(audioAttributes, !muted)
        exoPlayer.volume = if (muted) 0f else 1f
    }

    LaunchedEffect(exoPlayer, playback.shouldPlay) {
        if (playback.shouldPlay) exoPlayer.play() else exoPlayer.pause()
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                        playback = playback.onLifecyclePaused()
                        exoPlayer.pause()
                    }
                    Lifecycle.Event.ON_RESUME -> playback = playback.onLifecycleResumed()
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    var tracks by remember(exoPlayer) { mutableStateOf(exoPlayer.currentTracks) }
    var positionMs by remember(exoPlayer) { mutableLongStateOf(0L) }
    var durationMs by remember(exoPlayer) { mutableLongStateOf(0L) }
    var scrubFraction by remember(exoPlayer) { mutableStateOf<Float?>(null) }

    DisposableEffect(exoPlayer) {
        val listener =
            object : Player.Listener {
                override fun onPlayWhenReadyChanged(
                    playWhenReady: Boolean,
                    reason: Int,
                ) {
                    val externalPause =
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
                            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
                    if (!playWhenReady && externalPause && playback.isActivePage) {
                        playback = playback.copy(userPaused = true)
                    }
                }

                override fun onTracksChanged(newTracks: Tracks) {
                    tracks = newTracks
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) durationMs = exoPlayer.duration.coerceAtLeast(0L)
                }
            }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    LaunchedEffect(exoPlayer, playback.shouldPlay) {
        while (playback.shouldPlay) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            delay(500)
        }
    }

    // Captions: the toggle exists only when the stream carries text tracks.
    val captionsAvailable = VideoFeedCaptions.available(tracks)
    val showCaptions = captionsEnabled && captionsAvailable
    LaunchedEffect(exoPlayer, showCaptions, tracks) {
        val override = if (showCaptions) VideoFeedCaptions.override(tracks) else null
        val builder =
            exoPlayer.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, override == null)
        override?.let { builder.setOverrideForType(it) }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    val videoDescription = item.altText?.takeIf { it.isNotBlank() } ?: "Video"

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    layoutParams =
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.player = null },
            update = { it.player = exoPlayer },
        )

        // Tap anywhere on the video to pause or resume.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = if (playback.userPaused) "Play" else "Pause",
                    ) { playback = playback.onTogglePlayPause() }
                    .semantics { contentDescription = videoDescription },
        )

        if (playback.showsPausedIndicator) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(40.dp),
                )
            }
        }

        VideoFeedTopRightControls(
            altText = item.altText,
            muted = muted,
            captionsAvailable = captionsAvailable,
            showCaptions = showCaptions,
            onToggleMute = onToggleMute,
            onToggleCaptions = onToggleCaptions,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(CatbirdWindowInsets.topOverlayInsets())
                    .padding(end = 16.dp, top = 8.dp),
        )

        // Overlay: Author info & text (bottom left)
        VideoFeedAuthorOverlay(
            item = item,
            onAuthorClick = onAuthorClick,
            onFollowClick = onFollowClick,
            onPostClick = onPostClick,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets())
                    .padding(start = 16.dp, end = 80.dp, bottom = SCRUB_BAR_CLEARANCE),
        )

        // Overlay: Actions (bottom right)
        VideoFeedActionRail(
            item = item,
            onLikeClick = onLikeClick,
            onRepostClick = onRepostClick,
            onQuoteClick = onQuoteClick,
            onReplyClick = onReplyClick,
            onBookmarkClick = onBookmarkClick,
            onShareClick = onShareClick,
            onMoreClick = onMoreClick,
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets())
                    .padding(top = 64.dp, end = 16.dp, bottom = SCRUB_BAR_CLEARANCE),
        )

        // Scrub bar with elapsed / total time (bottom). No animation, so reduce-motion is respected.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .windowInsetsPadding(CatbirdWindowInsets.bottomOverlayInsets())
                    .padding(horizontal = 16.dp),
        ) {
            Slider(
                value = scrubFraction ?: VideoFeedSeek.fractionForPosition(positionMs, durationMs),
                onValueChange = { scrubFraction = it },
                onValueChangeFinished = {
                    scrubFraction?.let { fraction ->
                        val target = VideoFeedSeek.positionForFraction(fraction, durationMs)
                        exoPlayer.seekTo(target)
                        positionMs = target
                    }
                    scrubFraction = null
                },
                enabled = durationMs > 0L,
                colors =
                    SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                    ),
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics { contentDescription = "Seek video" },
            )
            val shownPosition = scrubFraction?.let { VideoFeedSeek.positionForFraction(it, durationMs) } ?: positionMs
            Text(
                text = "${VideoFeedSeek.formatTime(shownPosition)} / ${VideoFeedSeek.formatTime(durationMs)}",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
internal fun VideoFeedTopRightControls(
    altText: String?,
    muted: Boolean,
    captionsAvailable: Boolean,
    showCaptions: Boolean,
    onToggleMute: () -> Unit,
    onToggleCaptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!altText.isNullOrBlank()) {
            AltBadge(text = altText)
        }

        if (captionsAvailable) {
            IconButton(onClick = onToggleCaptions, modifier = Modifier.size(48.dp)) {
                val pillBackground =
                    if (showCaptions) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Black.copy(alpha = 0.6f)
                    }
                val iconTint =
                    if (showCaptions) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        Color.White
                    }
                Box(
                    modifier =
                        Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(pillBackground)
                            .then(
                                if (showCaptions) {
                                    Modifier
                                } else {
                                    Modifier.border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(16.dp))
                                },
                            ).padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (showCaptions) Icons.Filled.ClosedCaption else Icons.Filled.ClosedCaptionOff,
                        contentDescription = if (showCaptions) "Turn captions off" else "Turn captions on",
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        IconButton(onClick = onToggleMute, modifier = Modifier.size(48.dp)) {
            Box(
                modifier =
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (muted) "Unmute" else "Mute",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
internal fun VideoFeedAuthorOverlay(
    item: VideoFeedItem,
    onAuthorClick: () -> Unit,
    onFollowClick: () -> Unit,
    onPostClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticController = rememberHapticFeedbackController()

    Column(
        modifier =
            modifier
                .background(Color.Black, MaterialTheme.shapes.medium)
                .padding(horizontal = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .clickable(onClick = onAuthorClick)
                        .minimumInteractiveComponentSize(),
            ) {
                AvatarImage(
                    avatarUrl = item.post.author.avatarUrl,
                    contentDescription = item.post.author.displayName,
                    size = 36.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = item.post.author.displayName ?: item.post.author.handle,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "@${item.post.author.handle}",
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (item.canFollowAuthor) {
                VideoFeedFollowButton(
                    isFollowing = item.isFollowingAuthor,
                    isPending = item.isFollowPending,
                    onClick = {
                        hapticController.performTap()
                        onFollowClick()
                    },
                )
            }
        }

        if (item.post.text.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.post.text,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(onClick = onPostClick).minimumInteractiveComponentSize(),
            )
        }
    }
}

@Composable
private fun VideoFeedFollowButton(
    isFollowing: Boolean,
    isPending: Boolean,
    onClick: () -> Unit,
) {
    val followLabel =
        if (isFollowing) {
            stringResource(R.string.common_following)
        } else {
            stringResource(R.string.common_follow)
        }
    val pillBackground =
        when {
            isFollowing && isPending -> Color.White.copy(alpha = 0.1f)
            isFollowing -> Color.White.copy(alpha = 0.16f)
            isPending -> Color.White.copy(alpha = 0.6f)
            else -> Color.White
        }
    val pillContentColor =
        when {
            isFollowing && isPending -> Color.White.copy(alpha = 0.6f)
            isFollowing -> Color.White
            isPending -> Color.Black.copy(alpha = 0.6f)
            else -> Color.Black
        }
    Box(
        modifier =
            Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .minimumInteractiveComponentSize()
                .clickable(
                    enabled = !isPending,
                    role = Role.Button,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(pillBackground)
                    .then(
                        if (isFollowing) {
                            Modifier.border(
                                width = 1.dp,
                                color = Color.White.copy(alpha = 0.45f),
                                shape = CircleShape,
                            )
                        } else {
                            Modifier
                        },
                    ).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = followLabel,
                color = pillContentColor,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun VideoFeedActionRail(
    item: VideoFeedItem,
    onLikeClick: () -> Unit,
    onRepostClick: () -> Unit,
    onQuoteClick: () -> Unit = {},
    onReplyClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onShareClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val feedback = rememberCatbirdFeedback()
    val hapticController = rememberHapticFeedbackController()

    Column(
        modifier =
            modifier
                .background(Color.Black, MaterialTheme.shapes.medium)
                .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Like
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(
                modifier = Modifier.size(48.dp),
                onClick = {
                    feedback.play(
                        if (item.post.isLiked) FeedbackMoment.UNLIKE else FeedbackMoment.LIKE,
                        view = view,
                    )
                    onLikeClick()
                },
            ) {
                Icon(
                    imageVector = if (item.post.isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Like",
                    tint = if (item.post.isLiked) MaterialTheme.colorScheme.error else Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
            Text(
                text = "${item.post.likeCount}",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        // Repost / Quote
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            var showRepostMenu by remember { mutableStateOf(false) }
            val isReposted = item.post.isReposted || item.post.repostUri != null
            Box {
                IconButton(
                    modifier = Modifier.size(48.dp),
                    onClick = {
                        hapticController.performTap()
                        showRepostMenu = true
                    },
                ) {
                    Icon(
                        imageVector = Icons.Default.Repeat,
                        contentDescription = "Repost",
                        tint = if (isReposted) MaterialTheme.colorScheme.primary else Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                if (showRepostMenu) {
                    DropdownMenu(
                        expanded = showRepostMenu,
                        onDismissRequest = { showRepostMenu = false },
                        shape = RoundedCornerShape(18.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = null,
                                    tint =
                                        if (isReposted) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            text = {
                                Text(
                                    if (isReposted) {
                                        stringResource(R.string.feed_undo_repost)
                                    } else {
                                        stringResource(R.string.feed_repost)
                                    },
                                )
                            },
                            onClick = {
                                showRepostMenu = false
                                feedback.play(
                                    if (isReposted) FeedbackMoment.UNREPOST else FeedbackMoment.REPOST,
                                    view = view,
                                )
                                onRepostClick()
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.FormatQuote,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            text = { Text(stringResource(R.string.feed_quote)) },
                            enabled = !item.post.viewerEmbeddingDisabled,
                            onClick = {
                                showRepostMenu = false
                                hapticController.performTap()
                                onQuoteClick()
                            },
                        )
                    }
                }
            }
            Text(
                text = "${item.post.repostCount}",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        // Reply
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(
                onClick = onReplyClick,
                enabled = !item.post.viewerReplyDisabled,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Chat,
                    contentDescription = "Reply",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
            Text(
                text = "${item.post.replyCount}",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        // Bookmark
        IconButton(
            modifier = Modifier.size(48.dp),
            onClick = {
                hapticController.performTap()
                onBookmarkClick()
            },
        ) {
            Icon(
                imageVector = if (item.post.isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                contentDescription = if (item.post.isBookmarked) "Remove bookmark" else "Bookmark",
                tint = if (item.post.isBookmarked) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.size(26.dp),
            )
        }

        // Share
        IconButton(
            modifier = Modifier.size(48.dp),
            onClick = {
                hapticController.performTap()
                onShareClick()
            },
        ) {
            Icon(
                imageVector = Icons.Outlined.Share,
                contentDescription = "Share",
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }

        // Overflow menu
        IconButton(
            modifier = Modifier.size(48.dp),
            onClick = {
                hapticController.performTap()
                onMoreClick()
            },
        ) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = "More options",
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

internal val SCRUB_BAR_CLEARANCE = 64.dp

private val VideoFeedControlsSaver =
    listSaver<VideoFeedControlsState, Boolean>(
        save = { listOf(it.muted, it.captionsEnabled) },
        restore = { VideoFeedControlsState(muted = it[0], captionsEnabled = it[1]) },
    )

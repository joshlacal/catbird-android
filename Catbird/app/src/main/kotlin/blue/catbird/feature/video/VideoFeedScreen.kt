package blue.catbird.feature.video

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import blue.catbird.ui.components.AltBadge
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.domain.model.FeedPost
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalUiPreferences
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoFeedScreen(
    onBack: () -> Unit,
    onAuthorClick: (String) -> Unit,
    onPostClick: (String) -> Unit,
    onReplyClick: (String) -> Unit = {},
    viewModel: VideoFeedViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    if (uiState.isLoading) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = Color.White)
        }
        return
    }

    if (uiState.error != null && uiState.items.isEmpty()) {
        VideoFeedDarkFallbackSurface(onBack = onBack) {
            CatbirdErrorState(
                title = uiState.errorTitle ?: "Couldn't load videos",
                message = uiState.error,
                onRetry = { viewModel.retry() },
                secondaryActions = {
                    OutlinedButton(onClick = onBack, shape = CircleShape) {
                        Text("Go back")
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

    val pagerState = rememberPagerState(
        initialPage = uiState.currentIndex.coerceIn(0, uiState.items.size - 1),
        pageCount = { uiState.items.size },
    )

    LaunchedEffect(pagerState.currentPage) {
        viewModel.onPageChanged(pagerState.currentPage)
    }

    var muted by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        VerticalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            val item = uiState.items[pageIndex]
            val isCurrentPage = pagerState.currentPage == pageIndex

            VideoFeedPageItem(
                item = item,
                isPlaying = isCurrentPage,
                muted = muted,
                onToggleMute = { muted = !muted },
                onAuthorClick = { onAuthorClick(item.post.author.did) },
                onPostClick = { onPostClick(item.post.uri) },
                onLikeClick = { viewModel.toggleLike(item.post) },
                onRepostClick = { viewModel.toggleRepost(item.post) },
                onReplyClick = { onReplyClick(item.post.uri) },
            )
        }

        // Top bar
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(start = 16.dp, top = 8.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = Color.White,
            )
        }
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
            modifier = Modifier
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
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(start = 16.dp, top = 8.dp),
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
    onToggleMute: () -> Unit,
    onAuthorClick: () -> Unit,
    onPostClick: () -> Unit,
    onLikeClick: () -> Unit,
    onRepostClick: () -> Unit,
    onReplyClick: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val feedback = rememberCatbirdFeedback()
    val lifecycleOwner = LocalLifecycleOwner.current
    // Keyed on the stream: a recycled pager slot must not keep playing the previous video.
    val exoPlayer = remember(item.playlistUrl) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            val mediaItem = MediaItem.fromUri(Uri.parse(item.playlistUrl))
            setMediaItem(mediaItem)
            prepare()
        }
    }
    var playback by remember(item.playlistUrl) { mutableStateOf(VideoFeedPlaybackState()) }

    LaunchedEffect(isPlaying) {
        playback = playback.onPageActiveChanged(isPlaying)
    }

    LaunchedEffect(exoPlayer, playback.shouldPlay) {
        if (playback.shouldPlay) exoPlayer.play() else exoPlayer.pause()
    }

    LaunchedEffect(exoPlayer, muted) {
        exoPlayer.volume = if (muted) 0f else 1f
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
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

    val videoDescription = item.altText?.takeIf { it.isNotBlank() } ?: "Video"

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Tap anywhere on the video to pause or resume.
        Box(
            modifier = Modifier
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
                modifier = Modifier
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

        if (!item.altText.isNullOrBlank()) {
            AltBadge(
                text = item.altText,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(end = 16.dp, top = 8.dp),
            )
        }

        // Overlay: Author info & text (bottom left)
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(start = 16.dp, end = 80.dp, bottom = 16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable(onClick = onAuthorClick),
            ) {
                AvatarImage(
                    avatarUrl = item.post.author.avatarUrl,
                    contentDescription = item.post.author.displayName,
                    size = 36.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = item.post.author.displayName ?: item.post.author.handle,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "@${item.post.author.handle}",
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (item.post.text.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = item.post.text,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onPostClick),
                )
            }
        }

        // Overlay: Actions (bottom right)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(end = 16.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Like
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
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

            // Repost
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = {
                        feedback.play(
                            if (item.post.isReposted) FeedbackMoment.UNREPOST else FeedbackMoment.REPOST,
                            view = view,
                        )
                        onRepostClick()
                    },
                ) {
                    Icon(
                        imageVector = Icons.Default.Repeat,
                        contentDescription = "Repost",
                        tint = if (item.post.isReposted) MaterialTheme.colorScheme.primary else Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    text = "${item.post.repostCount}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            // Reply
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = onReplyClick) {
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

            // Mute / unmute (shared across pages)
            IconButton(onClick = onToggleMute) {
                Icon(
                    imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (muted) "Unmute" else "Mute",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

package blue.catbird.feature.feeds

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.feed.toFeedSourceInfo
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.ShareSubject
import blue.catbird.feature.home.FeedPageViewModel
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.LocalPostActionController
import blue.catbird.ui.feed.FeedFeedbackSnackbarHost
import blue.catbird.ui.feed.FeedPageList
import blue.catbird.ui.feed.LoadLatestPill
import blue.catbird.ui.feed.interstitial.FeedInterstitialHost
import blue.catbird.util.ShareUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedDetailScreen(
    feedUri: String,
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onLikedByClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    onNewPost: () -> Unit = {},
    onNavigateToRoute: (String) -> Unit = {},
    viewModel: FeedDetailViewModel = hiltViewModel(),
    pageViewModel: FeedPageViewModel = hiltViewModel(key = feedUri),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pageState by pageViewModel.state.collectAsStateWithLifecycle()
    val hasNew by pageViewModel.hasNew.collectAsStateWithLifecycle()
    val feedbackEnabled by pageViewModel.feedbackEnabled.collectAsStateWithLifecycle()
    val listState = rememberSaveable(feedUri, saver = LazyListState.Saver) { LazyListState() }
    val context = LocalContext.current
    val postActionController = LocalPostActionController.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showMenu by rememberSaveable { mutableStateOf(false) }
    var showInfoDialog by rememberSaveable { mutableStateOf(false) }
    var reportingFeed by rememberSaveable { mutableStateOf(false) }
    var reportingPost by rememberSaveable { mutableStateOf<ReportSubject.Post?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    LaunchedEffect(pageViewModel) {
        pageViewModel.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Short,
            )
        }
    }

    LaunchedEffect(feedUri) {
        pageViewModel.initDescriptor(
            descriptor = FeedDescriptor.Feedgen(feedUri),
            sourceInfo = uiState.generator?.toFeedSourceInfo(),
        )
        pageViewModel.setPageFocused(true)
    }

    LaunchedEffect(uiState.generator) {
        uiState.generator?.let { generator ->
            pageViewModel.updateSourceInfo(generator.toFeedSourceInfo())
        }
    }

    val showPill by remember {
        derivedStateOf {
            hasNew || listState.firstVisibleItemIndex > 6
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = uiState.generator?.displayName ?: stringResource(R.string.feed_feed),
                        style = expressiveTopAppBarTitleStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                            shape = RoundedCornerShape(18.dp),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.feed_share_feed)) },
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    val shareUrl = viewModel.getShareUrl()
                                    if (shareUrl.isNotBlank()) {
                                        if (postActionController != null) {
                                            postActionController.openShare(
                                                ShareSubject.Feed(
                                                    shareUrl = shareUrl,
                                                    displayName = uiState.generator?.displayName,
                                                ),
                                            )
                                        } else {
                                            ShareUtils.shareText(context, shareUrl, "Share feed")
                                        }
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.feed_about_this_feed)) },
                                leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    showInfoDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.feed_report_feed)) },
                                onClick = {
                                    showMenu = false
                                    reportingFeed = true
                                },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { FeedFeedbackSnackbarHost(hostState = snackbarHostState) },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            Column(
                modifier = Modifier.adaptiveContentWidth(),
            ) {
                // Feed Generator Header
                uiState.generator?.let { gen ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(22.dp),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AvatarImage(
                                    avatarUrl = gen.avatar?.toString(),
                                    displayName = gen.displayName,
                                    contentDescription = gen.displayName,
                                    size = 56.dp,
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = gen.displayName,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = stringResource(R.string.feed_by, gen.creator.handle),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier =
                                            Modifier.clickable {
                                                onAuthorClick(gen.creator.did.toString())
                                            },
                                    )
                                }
                            }

                            gen.description?.let { desc ->
                                if (desc.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text =
                                            blue.catbird.ui.components
                                                .rememberHighlightedPostText(desc),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Like & Save & Pin Action Buttons
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    color =
                                        if (uiState.likeUri != null) {
                                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                    modifier = Modifier.clickable { onLikedByClick(feedUri) },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(end = 12.dp),
                                    ) {
                                        IconButton(
                                            onClick = { viewModel.toggleLike() },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                imageVector =
                                                    if (uiState.likeUri !=
                                                        null
                                                    ) {
                                                        Icons.Default.Favorite
                                                    } else {
                                                        Icons.Default.FavoriteBorder
                                                    },
                                                contentDescription = "Like feed",
                                                tint =
                                                    if (uiState.likeUri !=
                                                        null
                                                    ) {
                                                        MaterialTheme.colorScheme.error
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        Text(
                                            text = stringResource(R.string.feed_likes, uiState.likeCount),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { viewModel.toggleSaved() },
                                        enabled = !uiState.isMutationPending,
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                    ) {
                                        Icon(
                                            imageVector = if (uiState.isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            if (uiState.isSaved) {
                                                stringResource(
                                                    R.string.bookmarks_short_title,
                                                )
                                            } else {
                                                stringResource(R.string.common_save)
                                            },
                                        )
                                    }

                                    Button(
                                        onClick = { viewModel.togglePinned() },
                                        enabled = !uiState.isMutationPending,
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                    ) {
                                        Icon(
                                            imageVector = if (uiState.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            if (uiState.isPinned) {
                                                stringResource(
                                                    R.string.feed_pinned,
                                                )
                                            } else {
                                                stringResource(R.string.feed_pin)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Feed Posts List
                FeedPageList(
                    state = pageState,
                    descriptor = FeedDescriptor.Feedgen(feedUri),
                    listState = listState,
                    onRefresh = { pageViewModel.refresh() },
                    onLoadMore = { pageViewModel.loadMore() },
                    onRetryLoadMore = { pageViewModel.retryLoadMore() },
                    onPostClick = { onPostClick(it.uri) },
                    onAuthorClick = onAuthorClick,
                    onLikeClick = { pageViewModel.toggleLike(it) },
                    onRepostClick = { pageViewModel.toggleRepost(it) },
                    onBookmarkClick = { pageViewModel.toggleBookmark(it) },
                    onQuoteClick = { onQuotePost(it.uri) },
                    onReplyClick = { onReplyToPost(it.uri) },
                    onReportClick = { reportingPost = ReportSubject.Post(uri = it.uri, cid = it.cid) },
                    onQuotePostClick = onPostClick,
                    onRemoveFeedClick = { viewModel.removeFromSavedFeeds() },
                    onViewFullThread = { onPostClick(it) },
                    onShowLess = if (feedbackEnabled) pageViewModel::showLess else null,
                    onShowMore = if (feedbackEnabled) pageViewModel::showMore else null,
                    onItemVisible = { pageViewModel.onItemVisible(it) },
                    interstitial = { kind ->
                        FeedInterstitialHost(
                            kind = kind,
                            onNewPost = onNewPost,
                            onAuthorClick = onAuthorClick,
                            onNavigateToRoute = onNavigateToRoute,
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            LoadLatestPill(
                listState = listState,
                visible = showPill,
                hasNewPosts = hasNew,
                onClick = {
                    pageViewModel.onLoadLatest()
                },
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 16.dp),
            )
        }
    }

    if (showInfoDialog) {
        val gen = uiState.generator
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text(gen?.displayName ?: stringResource(R.string.feed_about_feed)) },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = gen?.description ?: stringResource(R.string.feed_no_description_provided),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    if (gen?.acceptsInteractions == true) {
                        Text(
                            text =
                                stringResource(R.string.feed_note_this_feed_accepts_user_feedback),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
        )
    }

    reportingPost?.let { subject ->
        ReportSheet(
            subject = subject,
            onDismiss = { reportingPost = null },
        )
    }

    if (reportingFeed && uiState.generator != null) {
        val gen = uiState.generator!!
        ReportSheet(
            subject = ReportSubject.Record(gen.uri.value, gen.cid.value),
            onDismiss = { reportingFeed = false },
        )
    }
}

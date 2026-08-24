package blue.catbird.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.feature.profile.AccountSheet
import blue.catbird.feature.profile.AccountSheetRow
import blue.catbird.navigation.Routes
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.components.ThreadSliceCard
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyToPost: (String) -> Unit,
    onQuotePost: (String) -> Unit,
    onOpenOwnProfile: (String) -> Unit = onAuthorClick,
    onOpenDeviceManagement: () -> Unit = {},
    onNavigateToRoute: (String) -> Unit = {},
    onDiscoverFeeds: () -> Unit = {},
    onNewPost: () -> Unit = {},
    scrollToTopSignal: Int = 0,
    viewModel: FeedViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // enterAlways (not exitUntilCollapsed): the PullToRefreshBox below sits
    // between the list and this behavior in the nested-scroll chain and
    // consumes the post-scroll deltas exitUntilCollapsed needs to re-expand,
    // leaving the bar permanently collapsed after the first scroll. enterAlways
    // re-expands in the pre-scroll phase, which runs before pull-to-refresh.
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showAccountSheet by remember { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }
    var reportingPost by remember { mutableStateOf<Pair<String, String>?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val isComposeFabExpanded by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 48
        }
    }

    // Surface action failures (like/repost) as a transient snackbar when the feed
    // already has content. The full-screen error path below handles the empty case.
    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null && uiState.posts.isNotEmpty()) {
            snackbarHostState.showSnackbar(
                message = error,
                duration = SnackbarDuration.Short,
            )
        }
    }

    // Home tab re-tap while already at the feed root: jump back to the top
    // and restore the app bar.
    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0) {
            scrollBehavior.state.heightOffset = 0f
            listState.animateScrollToItem(0)
        }
    }

    // Load more when near the end
    LaunchedEffect(listState) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            lastVisible >= total - 5
        }.collect { nearEnd ->
            if (nearEnd) viewModel.loadMore()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                FeedPickerDrawerContent(
                    savedFeeds = uiState.savedFeeds,
                    currentFeedUri = uiState.feedUri,
                    onFeedSelected = { feed ->
                        scope.launch { drawerState.close() }
                        if (feed == null) {
                            viewModel.loadFeed(null, "Following")
                        } else {
                            viewModel.loadFeed(feed.value, feed.displayName ?: feed.id)
                        }
                    },
                    onDiscoverFeeds = {
                        scope.launch { drawerState.close() }
                        onDiscoverFeeds()
                    },
                )
            }
        },
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                // Compact single-row app bar (matches iOS's compact feed header).
                // exitUntilCollapsed keeps the collapse-on-scroll behavior without
                // the LargeTopAppBar's ~1/3-screen expanded state.
                TopAppBar(
                    title = {
                        Text(
                            text = uiState.feedName,
                            style = expressiveTopAppBarTitleStyle(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.List,
                                contentDescription = "Open feeds",
                            )
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { showFilterMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.FilterList,
                                    contentDescription = "Filter feed",
                                )
                            }
                            DropdownMenu(
                                expanded = showFilterMenu,
                                onDismissRequest = { showFilterMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Hide replies") },
                                    onClick = {
                                        viewModel.setHideReplies(!uiState.filter.hideReplies)
                                    },
                                    trailingIcon = {
                                        Checkbox(
                                            checked = uiState.filter.hideReplies,
                                            onCheckedChange = { viewModel.setHideReplies(it) },
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Hide reposts") },
                                    onClick = {
                                        viewModel.setHideReposts(!uiState.filter.hideReposts)
                                    },
                                    trailingIcon = {
                                        Checkbox(
                                            checked = uiState.filter.hideReposts,
                                            onCheckedChange = { viewModel.setHideReposts(it) },
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Hide quote posts") },
                                    onClick = {
                                        viewModel.setHideQuotePosts(!uiState.filter.hideQuotePosts)
                                    },
                                    trailingIcon = {
                                        Checkbox(
                                            checked = uiState.filter.hideQuotePosts,
                                            onCheckedChange = { viewModel.setHideQuotePosts(it) },
                                        )
                                    },
                                )
                            }
                        }
                        AvatarImage(
                            avatarUrl = uiState.userAvatarUrl,
                            displayName = null,
                            contentDescription = "Open account menu",
                            size = 32.dp,
                            modifier = Modifier.padding(end = 16.dp),
                            onClick = { showAccountSheet = true },
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    scrollBehavior = scrollBehavior,
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = onNewPost,
                    expanded = isComposeFabExpanded,
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                        )
                    },
                    text = { Text("New post") },
                )
            },
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = uiState.isLoading,
                onRefresh = { viewModel.refresh() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (uiState.error != null && uiState.posts.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(uiState.error ?: "Error", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .wrapContentWidth(Alignment.CenterHorizontally)
                            .widthIn(max = 680.dp)
                    ) {
                        items(
                            uiState.posts,
                            key = { it.uri },
                            contentType = { it.embed?.javaClass?.simpleName ?: "text" },
                        ) { post ->
                            val cardData = remember(
                                post.uri,
                                post.likeCount,
                                post.repostCount,
                                post.replyCount,
                                post.embed,
                                post.cid,
                                post.likeUri,
                                post.repostUri,
                                post.isBookmarked,
                            ) {
                                PostCardData(
                                    authorName = post.author.displayName ?: post.author.handle,
                                    authorHandle = post.author.handle,
                                    authorAvatarUrl = post.author.avatarUrl,
                                    authorDid = post.author.did,
                                    text = post.text,
                                    likeCount = post.likeCount,
                                    repostCount = post.repostCount,
                                    replyCount = post.replyCount,
                                    timeAgo = post.indexedAt,
                                    postUri = post.uri,
                                    embed = post.embed,
                                    cid = post.cid,
                                    likeUri = post.likeUri,
                                    repostUri = post.repostUri,
                                    isBookmarked = post.isBookmarked,
                                )
                            }
                            // Stable lambdas — keyed by the identifiers the lambda closes over,
                            // so they survive recomposition unless the post identity changes.
                            // Like/repost dispatch by URI (not the FeedPost) so the ViewModel
                            // always reads live state; closing over the whole `post` here would
                            // let a memoized lambda act on a stale like/repost snapshot.
                            val handlePostClick = remember(post.uri) { { onPostClick(post.uri) } }
                            val handleAuthor = remember(post.author.did) { { onAuthorClick(post.author.did) } }
                            val handleLike = remember(post.uri) { { viewModel.toggleLike(post.uri) } }
                            val handleRepost = remember(post.uri) { { viewModel.toggleRepost(post.uri) } }
                            val handleReply = remember(post.uri) { { onReplyToPost(post.uri) } }
                            val handleQuote = remember(post.uri) { { onQuotePost(post.uri) } }
                            val handleBookmark = remember(post.uri) { { viewModel.toggleBookmark(post.uri) } }
                            val handleReport = remember(post.uri, post.cid) { { reportingPost = post.uri to post.cid } }
                            val handleMute = remember(post.author.did) { { viewModel.muteAuthor(post.author.did) } }
                            val handleBlock = remember(post.author.did) { { viewModel.blockAuthor(post.author.did) } }
                            ThreadSliceCard(
                                post = post,
                                cardData = cardData,
                                onPostClick = handlePostClick,
                                onAuthorClick = handleAuthor,
                                onLikeClick = handleLike,
                                onRepostClick = handleRepost,
                                onReplyClick = handleReply,
                                onQuoteClick = handleQuote,
                                onBookmarkClick = handleBookmark,
                                onReportClick = handleReport,
                                onMuteAuthorClick = handleMute,
                                onBlockAuthorClick = handleBlock,
                                isBookmarked = post.isBookmarked,
                                onContextPostClick = onPostClick,
                                onViewFullThread = onPostClick,
                                onQuotePostClick = onPostClick,
                            )
                        }

                        if (uiState.isLoadingMore) {
                            item(key = "loading_more", contentType = "loading") {
                                Box(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAccountSheet) {
        AccountSheet(
            onDismiss = { showAccountSheet = false },
            onViewProfile = { did ->
                showAccountSheet = false
                onOpenOwnProfile(did)
            },
            onLoggedOut = {
                // MainActivity observes authState — flipping to Unauthenticated
                // will rebuild the NavHost with Routes.LOGIN as start destination.
            },
            onRowSelected = { row ->
                when (row) {
                    AccountSheetRow.Settings -> onNavigateToRoute(Routes.SETTINGS)
                    AccountSheetRow.Account -> onNavigateToRoute(Routes.SETTINGS_ACCOUNT)
                    AccountSheetRow.PrivacySecurity -> {
                        // Temporary mapping to MODERATION until separate privacy screen exists
                        onNavigateToRoute(Routes.SETTINGS_MODERATION)
                    }
                    AccountSheetRow.Devices -> onNavigateToRoute(Routes.DEVICE_MANAGEMENT)
                    AccountSheetRow.Moderation -> onNavigateToRoute(Routes.SETTINGS_MODERATION)
                    AccountSheetRow.ContentMedia -> onNavigateToRoute(Routes.SETTINGS_CONTENT)
                    AccountSheetRow.Appearance -> onNavigateToRoute(Routes.SETTINGS_APPEARANCE)
                    AccountSheetRow.Notifications -> onNavigateToRoute(Routes.SETTINGS_NOTIFICATIONS)
                    AccountSheetRow.Help -> onNavigateToRoute(Routes.SETTINGS_ABOUT)
                    AccountSheetRow.About -> onNavigateToRoute(Routes.SETTINGS_ABOUT)
                    AccountSheetRow.Lists -> onNavigateToRoute(Routes.LISTS)
                    AccountSheetRow.Bookmarks -> onNavigateToRoute(Routes.BOOKMARKS)
                }
            },
        )
    }

    reportingPost?.let { (uri, cid) ->
        ReportSheet(
            subject = ReportSubject.Post(uri, cid),
            onDismiss = { reportingPost = null }
        )
    }
}

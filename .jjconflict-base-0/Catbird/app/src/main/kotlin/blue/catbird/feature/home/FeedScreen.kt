package blue.catbird.feature.home

import blue.catbird.ui.adaptive.adaptiveContainerWidth
import blue.catbird.ui.adaptive.adaptiveContentWidth
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.feature.profile.AccountSheet
import blue.catbird.navigation.Routes
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.feed.FeedPageList
import blue.catbird.ui.feed.LoadLatestPill
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    homeViewModel: HomeViewModel = hiltViewModel(),
) {
    val uiState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showAccountSheet by rememberSaveable { mutableStateOf(false) }
    var reportingPostSubject by rememberSaveable { mutableStateOf<ReportSubject.Post?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val pinnedFeeds = uiState.pinnedFeeds
    val pagerState = rememberPagerState(
        initialPage = uiState.selectedIndex.coerceIn(0, (pinnedFeeds.size - 1).coerceAtLeast(0)),
        pageCount = { pinnedFeeds.size },
    )

    LaunchedEffect(pagerState.currentPage) {
        homeViewModel.onPageSelected(pagerState.currentPage)
    }

    if (uiState.isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (uiState.noFeedsPinned) {
        NoFeedsPinnedState(
            onAddRecommendedFeeds = { homeViewModel.addRecommendedFeeds() },
            onManageFeeds = { onNavigateToRoute(Routes.SAVED_FEEDS_EDITOR) },
        )
        return
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                FeedPickerDrawerContent(
                    savedFeeds = pinnedFeeds.mapNotNull { it.savedFeed },
                    currentFeedUri = pinnedFeeds.getOrNull(pagerState.currentPage)?.uri,
                    onFeedSelected = { feed ->
                        scope.launch { drawerState.close() }
                        if (feed != null) {
                            val target = pinnedFeeds.indexOfFirst { it.uri == feed.value }
                            if (target >= 0) {
                                scope.launch { pagerState.animateScrollToPage(target) }
                            }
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
                Column(modifier = Modifier.displayCutoutPadding()) {
                    TopAppBar(
                        title = {
                            val selectedName = pinnedFeeds.getOrNull(pagerState.currentPage)?.displayName ?: "Home"
                            Text(
                                text = selectedName,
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
                        ),
                    )

                    if (pinnedFeeds.size > 1) {
                        ScrollableTabRow(
                            selectedTabIndex = pagerState.currentPage,
                            edgePadding = 16.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .adaptiveContainerWidth(),
                        ) {
                            pinnedFeeds.forEachIndexed { index, feed ->
                                val isSelected = pagerState.currentPage == index
                                Tab(
                                    selected = isSelected,
                                    onClick = {
                                        if (isSelected) {
                                            // Soft reset: already selected tab clicked
                                            // Handled by signal
                                        } else {
                                            scope.launch { pagerState.animateScrollToPage(index) }
                                        }
                                    },
                                    text = {
                                        Text(
                                            text = feed.displayName,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = onNewPost,
                    modifier = Modifier
                        .displayCutoutPadding()
                        .testTag("fab_compose"),
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                        )
                    },
                    text = { Text("New post") },
                )
            },
        ) { padding ->
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                key = { pageIndex -> pinnedFeeds.getOrNull(pageIndex)?.descriptor?.key ?: pageIndex },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) { pageIndex ->
                val feedInfo = pinnedFeeds.getOrNull(pageIndex) ?: return@HorizontalPager
                val isFollowing = feedInfo.descriptor is FeedDescriptor.Following
                val isIndex0 = pageIndex == 0

                FeedPageContainer(
                    feedInfo = feedInfo,
                    userDid = uiState.currentUserDid,
                    followingFallbackToDiscover = isFollowing && isIndex0,
                    isFocused = pagerState.currentPage == pageIndex,
                    scrollToTopSignal = if (pagerState.currentPage == pageIndex) scrollToTopSignal else 0,
                    onPostClick = { onPostClick(it.uri) },
                    onAuthorClick = onAuthorClick,
                    onReplyClick = { onReplyToPost(it.uri) },
                    onQuoteClick = { onQuotePost(it.uri) },
                    onViewFullThread = { onPostClick(it) },
                    onDiscoverClick = onDiscoverFeeds,
                    onNavigateToRoute = onNavigateToRoute,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                )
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
                showAccountSheet = false
            },
        )
    }

    reportingPostSubject?.let { subject ->
        ReportSheet(
            subject = subject,
            onDismiss = { reportingPostSubject = null },
        )
    }
}

@Composable
private fun FeedPageContainer(
    feedInfo: FeedSourceInfo,
    userDid: String,
    followingFallbackToDiscover: Boolean,
    isFocused: Boolean,
    scrollToTopSignal: Int,
    onPostClick: (FeedPost) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyClick: (FeedPost) -> Unit,
    onQuoteClick: (FeedPost) -> Unit,
    onViewFullThread: (String) -> Unit,
    onDiscoverClick: () -> Unit,
    onNavigateToRoute: (String) -> Unit,
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
    pageViewModel: FeedPageViewModel = hiltViewModel(key = feedInfo.descriptor.key),
) {
    val pageState by pageViewModel.state.collectAsStateWithLifecycle()
    val hasNew by pageViewModel.hasNew.collectAsStateWithLifecycle()
    val listState = rememberSaveable(feedInfo.descriptor.key, saver = LazyListState.Saver) { LazyListState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(feedInfo.descriptor.key) {
        pageViewModel.initDescriptor(
            descriptor = feedInfo.descriptor,
            sourceInfo = feedInfo,
            userDid = userDid,
            followingFallbackToDiscover = followingFallbackToDiscover,
        )
    }

    LaunchedEffect(isFocused) {
        pageViewModel.setPageFocused(isFocused)
    }

    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0) {
            listState.animateScrollToItem(0)
            pageViewModel.onLoadLatest()
        }
    }

    val showPill by remember {
        derivedStateOf {
            hasNew || listState.firstVisibleItemIndex > 6
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FeedPageList(
            state = pageState,
            descriptor = feedInfo.descriptor,
            listState = listState,
            onRefresh = { pageViewModel.refresh() },
            onLoadMore = { pageViewModel.loadMore() },
            onRetryLoadMore = { pageViewModel.retryLoadMore() },
            onPostClick = onPostClick,
            onAuthorClick = onAuthorClick,
            onLikeClick = { pageViewModel.toggleLike(it) },
            onRepostClick = { pageViewModel.toggleRepost(it) },
            onQuoteClick = onQuoteClick,
            onReplyClick = onReplyClick,
            onViewFullThread = onViewFullThread,
            onShowLess = { pageViewModel.showLess(it) },
            onShowMore = { pageViewModel.showMore(it) },
            onDiscoverClick = onDiscoverClick,
            onRemoveFeedClick = { pageViewModel.removeFeed(it) },
            onItemVisible = { pageViewModel.onItemVisible(it) },
            contentPadding = contentPadding,
            modifier = Modifier.adaptiveContentWidth(),
        )

        LoadLatestPill(
            visible = showPill,
            hasNewPosts = hasNew,
            onClick = {
                scope.launch {
                    listState.animateScrollToItem(0)
                }
                pageViewModel.onLoadLatest()
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp),
        )
    }
}

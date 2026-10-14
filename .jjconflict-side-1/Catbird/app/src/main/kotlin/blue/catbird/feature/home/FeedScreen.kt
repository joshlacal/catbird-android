package blue.catbird.feature.home

import blue.catbird.ui.adaptive.adaptiveContainerWidth
import blue.catbird.ui.adaptive.adaptiveContentWidth
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import blue.catbird.ui.LocalFeedDrawerState
import blue.catbird.ui.LocalHomeViewModel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import blue.catbird.feature.profile.AccountSheetRow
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
    homeViewModel: HomeViewModel = LocalHomeViewModel.current ?: hiltViewModel(),
) {
    val uiState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val drawerState = LocalFeedDrawerState.current
    val scope = rememberCoroutineScope()
    var showAccountSheet by rememberSaveable { mutableStateOf(false) }
    var reportingPostSubject by rememberSaveable { mutableStateOf<ReportSubject.Post?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    var isFabExpanded by remember { mutableStateOf(true) }
    var localScrollToTopSignal by rememberSaveable { mutableIntStateOf(0) }

    val pinnedFeeds = uiState.pinnedFeeds
    val pagerState = rememberPagerState(
        initialPage = uiState.selectedIndex.coerceIn(0, (pinnedFeeds.size - 1).coerceAtLeast(0)),
        pageCount = { pinnedFeeds.size },
    )

    LaunchedEffect(pagerState.currentPage) {
        homeViewModel.onPageSelected(pagerState.currentPage)
        isFabExpanded = true
    }

    LaunchedEffect(uiState.selectedIndex) {
        if (uiState.selectedIndex in 0 until pinnedFeeds.size && pagerState.currentPage != uiState.selectedIndex) {
            pagerState.animateScrollToPage(uiState.selectedIndex)
        }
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

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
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
                        IconButton(onClick = { scope.launch { drawerState?.open() } }) {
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
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                )

                if (pinnedFeeds.size > 1) {
                    ExpressiveFeedSwitcherBar(
                        feeds = pinnedFeeds,
                        selectedIndex = pagerState.currentPage,
                        onSelectFeed = { index ->
                            if (pagerState.currentPage == index) {
                                localScrollToTopSignal++
                            } else {
                                scope.launch { pagerState.animateScrollToPage(index) }
                            }
                        },
                    )
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewPost,
                expanded = isFabExpanded,
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .displayCutoutPadding()
                    .testTag("fab_compose"),
                icon = {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "New post",
                    )
                },
                text = {
                    Text(
                        text = "New post",
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
            )
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
            key = { pageIndex -> pinnedFeeds.getOrNull(pageIndex)?.descriptor?.key ?: pageIndex },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) { pageIndex ->
            val feedInfo = pinnedFeeds.getOrNull(pageIndex) ?: return@HorizontalPager
            val isFollowing = feedInfo.descriptor is FeedDescriptor.Following
            val isIndex0 = pageIndex == 0
            val isCurrentPage = pagerState.currentPage == pageIndex

            FeedPageContainer(
                feedInfo = feedInfo,
                userDid = uiState.currentUserDid,
                followingFallbackToDiscover = isFollowing && isIndex0,
                isFocused = isCurrentPage,
                scrollToTopSignal = if (isCurrentPage) scrollToTopSignal + localScrollToTopSignal else 0,
                onFabExpandedChange = { expanded ->
                    if (isCurrentPage) {
                        isFabExpanded = expanded
                    }
                },
                onPostClick = { onPostClick(it.uri) },
                onAuthorClick = onAuthorClick,
                onReplyClick = { onReplyToPost(it.uri) },
                onQuoteClick = { onQuotePost(it.uri) },
                onReportPost = { post ->
                    reportingPostSubject = ReportSubject.Post(uri = post.uri, cid = post.cid)
                },
                onQuotePostClick = onPostClick,
                onViewFullThread = { onPostClick(it) },
                onDiscoverClick = onDiscoverFeeds,
                onNavigateToRoute = onNavigateToRoute,
                contentPadding = PaddingValues(0.dp),
            )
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
            onRowSelected = { row ->
                showAccountSheet = false
                when (row) {
                    AccountSheetRow.Settings -> onNavigateToRoute(Routes.SETTINGS)
                    AccountSheetRow.Account -> onNavigateToRoute(Routes.SETTINGS_ACCOUNT)
                    AccountSheetRow.PrivacySecurity -> onNavigateToRoute(Routes.SETTINGS_PRIVACY)
                    AccountSheetRow.Devices -> onOpenDeviceManagement()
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

    reportingPostSubject?.let { subject ->
        ReportSheet(
            subject = subject,
            onDismiss = { reportingPostSubject = null },
        )
    }
}

@Composable
private fun ExpressiveFeedSwitcherBar(
    feeds: List<FeedSourceInfo>,
    selectedIndex: Int,
    onSelectFeed: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    LaunchedEffect(selectedIndex) {
        if (selectedIndex in feeds.indices) {
            rowState.animateScrollToItem(selectedIndex)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            LazyRow(
                state = rowState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveContainerWidth(),
            ) {
                itemsIndexed(
                    items = feeds,
                    key = { index, feed -> "${feed.descriptor.key}_$index" },
                ) { index, feed ->
                    val isSelected = selectedIndex == index
                    val containerColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        animationSpec = spring(stiffness = 600f),
                        label = "feed_pill_bg",
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = spring(stiffness = 600f),
                        label = "feed_pill_fg",
                    )

                    Surface(
                        onClick = { onSelectFeed(index) },
                        shape = CircleShape,
                        color = containerColor,
                        contentColor = contentColor,
                        border = if (isSelected) {
                            null
                        } else {
                            BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                start = if (!feed.avatarUrl.isNullOrBlank()) 8.dp else 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = 8.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!feed.avatarUrl.isNullOrBlank()) {
                                AvatarImage(
                                    avatarUrl = feed.avatarUrl,
                                    displayName = feed.displayName,
                                    size = 20.dp,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = feed.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
        }
    }
}

@Composable
private fun FeedPageContainer(
    feedInfo: FeedSourceInfo,
    userDid: String,
    followingFallbackToDiscover: Boolean,
    isFocused: Boolean,
    scrollToTopSignal: Int,
    onFabExpandedChange: (Boolean) -> Unit = {},
    onPostClick: (FeedPost) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyClick: (FeedPost) -> Unit,
    onQuoteClick: (FeedPost) -> Unit,
    onReportPost: (FeedPost) -> Unit = {},
    onQuotePostClick: (String) -> Unit = {},
    onViewFullThread: (String) -> Unit,
    onDiscoverClick: () -> Unit,
    onNavigateToRoute: (String) -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    pageViewModel: FeedPageViewModel = hiltViewModel(key = feedInfo.descriptor.key),
) {
    val pageState by pageViewModel.state.collectAsStateWithLifecycle()
    val hasNew by pageViewModel.hasNew.collectAsStateWithLifecycle()
    val listState = rememberSaveable(feedInfo.descriptor.key, saver = LazyListState.Saver) { LazyListState() }
    val scope = rememberCoroutineScope()

    val isFabExpanded by remember(listState) {
        var previousIndex = listState.firstVisibleItemIndex
        var previousScrollOffset = listState.firstVisibleItemScrollOffset
        derivedStateOf {
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 60) {
                previousIndex = listState.firstVisibleItemIndex
                previousScrollOffset = listState.firstVisibleItemScrollOffset
                true
            } else {
                val isScrollingUp = if (listState.firstVisibleItemIndex != previousIndex) {
                    listState.firstVisibleItemIndex < previousIndex
                } else {
                    listState.firstVisibleItemScrollOffset < previousScrollOffset
                }
                previousIndex = listState.firstVisibleItemIndex
                previousScrollOffset = listState.firstVisibleItemScrollOffset
                isScrollingUp
            }
        }
    }

    LaunchedEffect(isFabExpanded, isFocused) {
        if (isFocused) {
            onFabExpandedChange(isFabExpanded)
        }
    }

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
            onBookmarkClick = { pageViewModel.toggleBookmark(it) },
            onQuoteClick = onQuoteClick,
            onReplyClick = onReplyClick,
            onReportClick = onReportPost,
            onQuotePostClick = onQuotePostClick,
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

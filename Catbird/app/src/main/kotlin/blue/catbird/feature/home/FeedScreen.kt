package blue.catbird.feature.home

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.feature.profile.AccountSheet
import blue.catbird.feature.profile.AccountSheetRow
import blue.catbird.navigation.Routes
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.PostSpacing
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.LocalFeedDrawerState
import blue.catbird.ui.LocalHomeViewModel
import blue.catbird.ui.adaptive.adaptiveContainerWidth
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.delight.FeedRefreshOutcome
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.feed.FeedFeedbackSnackbarHost
import blue.catbird.ui.feed.FeedPageList
import blue.catbird.ui.feed.LoadLatestPill
import blue.catbird.ui.feed.interstitial.FeedInterstitialHost
import blue.catbird.ui.feed.scrollToLatest
import blue.catbird.ui.insets.CatbirdWindowInsets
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
    val scrollBehavior = rememberFeedScrollBehavior()
    var localScrollToTopSignal by rememberSaveable { mutableIntStateOf(0) }

    val pinnedFeeds = uiState.pinnedFeeds
    val pagerState =
        rememberPagerState(
            initialPage = uiState.selectedIndex.coerceIn(0, (pinnedFeeds.size - 1).coerceAtLeast(0)),
            pageCount = { pinnedFeeds.size },
        )

    LaunchedEffect(pagerState.currentPage) {
        homeViewModel.onPageSelected(pagerState.currentPage)
    }

    LaunchedEffect(uiState.selectedIndex) {
        if (uiState.selectedIndex in 0 until pinnedFeeds.size && pagerState.currentPage != uiState.selectedIndex) {
            pagerState.animateScrollToPage(uiState.selectedIndex)
        }
    }

    if (uiState.isLoading || uiState.pinnedFeedsError != null || uiState.noFeedsPinned) {
        when {
            uiState.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularWavyProgressIndicator()
                }
            }
            uiState.pinnedFeedsError != null -> {
                val error = uiState.pinnedFeedsError!!
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CatbirdErrorState(
                        title = error.title,
                        message = error.message,
                        onRetry = if (error.isRetryable) homeViewModel::retryPinnedFeeds else null,
                    )
                }
            }
            else -> {
                NoFeedsPinnedState(
                    onAddRecommendedFeeds = { homeViewModel.addRecommendedFeeds() },
                    onManageFeeds = { onNavigateToRoute(Routes.SAVED_FEEDS_EDITOR) },
                )
            }
        }
        return
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = { FeedFeedbackSnackbarHost(hostState = snackbarHostState) },
        topBar = {
            FeedHeader(
                feeds = pinnedFeeds,
                selectedIndex = pagerState.currentPage,
                avatarUrl = uiState.userAvatarUrl,
                onOpenFeeds = { scope.launch { drawerState?.open() } },
                onOpenAccount = { showAccountSheet = true },
                onSelectFeed = { index ->
                    if (pagerState.currentPage == index) {
                        localScrollToTopSignal++
                    } else {
                        scope.launch { pagerState.animateScrollToPage(index) }
                    }
                },
                onNewPost = onNewPost,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
            key = { pageIndex -> pinnedFeeds.getOrNull(pageIndex)?.descriptor?.key ?: pageIndex },
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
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
                scrollToTopSignal = scrollToTopSignal + localScrollToTopSignal,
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
                onNewPost = onNewPost,
                onNavigateToRoute = onNavigateToRoute,
                onMessage = { message ->
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = message,
                            duration = SnackbarDuration.Short,
                        )
                    }
                },
                contentPadding = PostSpacing.ComposeClearance,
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

// Keep every app bar action in the focus order for keyboard and touch exploration users.
// For touch scrolling, a short drag towards earlier posts restores the entire bar.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberFeedScrollBehavior(): TopAppBarScrollBehavior {
    val manager = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    var exploring by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { exploring = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return if (exploring || LocalInputModeManager.current.inputMode == InputMode.Keyboard) {
        TopAppBarDefaults.pinnedScrollBehavior()
    } else {
        TopAppBarDefaults.enterAlwaysScrollBehavior()
    }
}

@Composable
private fun FeedComposeAction(
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.home_new_post)
    val accent = LocalAccentColor.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val containerColor = CatbirdGradients.composeFabContainerColor(accentColor = accent, darkTheme = isDark)
    val contentColor = CatbirdGradients.composeFabContentColor(accentColor = accent, darkTheme = isDark)
    ExtendedFloatingActionButton(
        onClick = onClick,
        expanded = expanded,
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
        shape = CatbirdCornerShapes.pill,
        containerColor = containerColor,
        contentColor = contentColor,
        modifier =
            Modifier
                .padding(end = 8.dp)
                .border(
                    width = 1.dp,
                    brush = CatbirdGradients.brandGradient(accent),
                    shape = CatbirdCornerShapes.pill,
                ).testTag("fab_compose"),
        icon = {
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = label,
            )
        },
        text = {
            Text(
                text = label,
                modifier = Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelLarge,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedHeader(
    feeds: List<FeedSourceInfo>,
    selectedIndex: Int,
    avatarUrl: String?,
    onOpenFeeds: () -> Unit,
    onOpenAccount: () -> Unit,
    onSelectFeed: (Int) -> Unit,
    onNewPost: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val widthPx = LocalWindowInfo.current.containerSize.width
    val width = with(density) { widthPx.toDp() }
    // The switcher stays visible while the top bar scrolls away. Only a lone feed needs its name in the title.
    val hasSwitcher = feeds.size > 1
    Column(Modifier.fillMaxWidth().background(colors.primaryContainer)) {
        TopAppBar(
            modifier = Modifier.fillMaxWidth().adaptiveContainerWidth(),
            windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
            title = {
                val titleStyle = expressiveTopAppBarTitleStyle()
                Text(
                    text = feeds.singleOrNull()?.displayName ?: stringResource(R.string.nav_home),
                    style = titleStyle,
                    modifier = Modifier.padding(horizontal = 12.dp).testTag("feed_title"),
                    autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = titleStyle.fontSize),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                FilledTonalIconButton(
                    onClick = onOpenFeeds,
                    modifier = Modifier.padding(start = 8.dp).size(48.dp),
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 6.dp, bottomEnd = 16.dp),
                    colors =
                        IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                ) {
                    Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Open feeds")
                }
            },
            actions = {
                FeedComposeAction(
                    expanded = hasSwitcher && width >= 400.dp && density.fontScale <= 1.1f,
                    onClick = onNewPost,
                )
                IconButton(
                    onClick = onOpenAccount,
                    modifier = Modifier.padding(end = 8.dp).size(48.dp),
                ) {
                    if (avatarUrl.isNullOrBlank()) {
                        Icon(Icons.Outlined.AccountCircle, contentDescription = "Open account menu")
                    } else {
                        AvatarImage(avatarUrl = avatarUrl, size = 32.dp, contentDescription = "Open account menu")
                    }
                }
            },
            scrollBehavior = scrollBehavior,
            colors =
                TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.primaryContainer,
                    scrolledContainerColor = colors.primaryContainer,
                    titleContentColor = colors.onPrimaryContainer,
                    actionIconContentColor = colors.onPrimaryContainer,
                ),
        )
        if (hasSwitcher) {
            FeedSwitcher(feeds, selectedIndex, onSelectFeed)
        }
    }
}

@Composable
private fun FeedSwitcher(
    feeds: List<FeedSourceInfo>,
    selectedIndex: Int,
    onSelectFeed: (Int) -> Unit,
) {
    val rowState = rememberLazyListState()
    LaunchedEffect(selectedIndex, feeds.size) {
        if (selectedIndex !in feeds.indices) return@LaunchedEffect
        val layout = rowState.layoutInfo
        val item = layout.visibleItemsInfo.find { it.index == selectedIndex }
        if (item == null || item.offset < 0 || item.offset + item.size > layout.viewportEndOffset) {
            rowState.animateScrollToItem(selectedIndex)
        }
    }
    LazyRow(
        state = rowState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .adaptiveContainerWidth()
                .selectableGroup()
                .testTag("feed_switcher"),
    ) {
        itemsIndexed(feeds, key = { index, feed -> "${feed.descriptor.key}_$index" }) { index, feed ->
            val selected = index == selectedIndex
            val colors = MaterialTheme.colorScheme
            val background by animateColorAsState(
                if (selected) colors.primary else colors.surface,
                animationSpec = CatbirdMotion.effectsFast(),
                label = "feed selection",
            )
            val foreground by animateColorAsState(
                if (selected) colors.onPrimary else colors.onSurface,
                animationSpec = CatbirdMotion.effectsFast(),
                label = "feed label",
            )
            val leading = if (index == 0 || selected) 24.dp else 6.dp
            val trailing = if (index == feeds.lastIndex || selected) 24.dp else 6.dp
            val shape = RoundedCornerShape(topStart = leading, bottomStart = leading, topEnd = trailing, bottomEnd = trailing)
            Row(
                modifier =
                    Modifier
                        .clip(shape)
                        .background(background)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelectFeed(index) })
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp, max = 256.dp)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!feed.avatarUrl.isNullOrBlank()) {
                    AvatarImage(
                        avatarUrl = feed.avatarUrl,
                        displayName = feed.displayName,
                        size = 20.dp,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
                Text(
                    text = feed.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    color = foreground,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
    onPostClick: (FeedPost) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyClick: (FeedPost) -> Unit,
    onQuoteClick: (FeedPost) -> Unit,
    onReportPost: (FeedPost) -> Unit = {},
    onQuotePostClick: (String) -> Unit = {},
    onViewFullThread: (String) -> Unit,
    onDiscoverClick: () -> Unit,
    onNewPost: () -> Unit,
    onNavigateToRoute: (String) -> Unit,
    onMessage: (String) -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp),
    pageViewModel: FeedPageViewModel = hiltViewModel(key = "$userDid:${feedInfo.descriptor.key}"),
) {
    val pageState by pageViewModel.state.collectAsStateWithLifecycle()
    val hasNew by pageViewModel.hasNew.collectAsStateWithLifecycle()
    val feedbackEnabled by pageViewModel.feedbackEnabled.collectAsStateWithLifecycle()
    val listState = rememberSaveable(feedInfo.descriptor.key, saver = LazyListState.Saver) { LazyListState() }

    LaunchedEffect(pageViewModel) {
        pageViewModel.messages.collect { message ->
            onMessage(message)
        }
    }

    LaunchedEffect(pageViewModel, feedInfo) {
        pageViewModel.initDescriptor(
            descriptor = feedInfo.descriptor,
            sourceInfo = feedInfo,
            userDid = userDid,
            followingFallbackToDiscover = followingFallbackToDiscover,
        )
    }

    DisposableEffect(isFocused, pageViewModel) {
        pageViewModel.setPageFocused(isFocused)
        onDispose { pageViewModel.setPageFocused(false) }
    }

    OnFeedRetap(feedInfo.descriptor.key, scrollToTopSignal, isFocused, listState, pageViewModel::onLoadLatest)

    val view = LocalView.current
    val feedback = rememberCatbirdFeedback()
    var pendingUserRefreshBeforeIds by remember(feedInfo.descriptor.key) { mutableStateOf<List<String>?>(null) }
    var sawUserRefreshStarted by remember(feedInfo.descriptor.key) { mutableStateOf(false) }

    LaunchedEffect(pageState.isRefreshing, pageState.error, pageState.rows) {
        val beforeIds = pendingUserRefreshBeforeIds ?: return@LaunchedEffect
        if (pageState.isRefreshing) {
            sawUserRefreshStarted = true
        } else if (sawUserRefreshStarted) {
            pendingUserRefreshBeforeIds = null
            sawUserRefreshStarted = false
            if (pageState.error == null) {
                val afterIds = pageState.rows.map { it.key }
                if (FeedRefreshOutcome.broughtNewPosts(before = beforeIds, after = afterIds)) {
                    feedback.play(FeedbackMoment.FEED_REFRESHED, view = view)
                }
            }
        }
    }

    val startUserRefresh: () -> Unit = {
        pendingUserRefreshBeforeIds = pageState.rows.map { it.key }
        sawUserRefreshStarted = false
        pageViewModel.refresh()
    }

    val showPill by remember(pageState.isLoading, pageState.isRefreshing, hasNew) {
        derivedStateOf {
            !pageState.isLoading &&
                !pageState.isRefreshing &&
                (hasNew || listState.firstVisibleItemIndex > 6)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        FeedPageList(
            state = pageState,
            descriptor = feedInfo.descriptor,
            listState = listState,
            onRefresh = startUserRefresh,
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
            onShowLess = if (feedbackEnabled) pageViewModel::showLess else null,
            onShowMore = if (feedbackEnabled) pageViewModel::showMore else null,
            onDiscoverClick = onDiscoverClick,
            onRemoveFeedClick = { pageViewModel.removeFeed(it) },
            onItemVisible = { pageViewModel.onItemVisible(it) },
            interstitial = { kind ->
                FeedInterstitialHost(
                    kind = kind,
                    onNewPost = onNewPost,
                    onAuthorClick = onAuthorClick,
                    onNavigateToRoute = onNavigateToRoute,
                )
            },
            onRevealFilter = pageViewModel::revealFilter,
            contentPadding = contentPadding,
            modifier = Modifier.adaptiveContentWidth(),
        )

        LoadLatestPill(
            listState = listState,
            visible = showPill,
            hasNewPosts = hasNew,
            onClick = {
                if (hasNew) {
                    pendingUserRefreshBeforeIds = pageState.rows.map { it.key }
                    sawUserRefreshStarted = false
                    pageViewModel.onLoadLatest()
                }
            },
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp),
        )
    }
}

@Composable
private fun OnFeedRetap(
    feedKey: String,
    signal: Int,
    focused: Boolean,
    list: LazyListState,
    loadLatest: () -> Unit,
) {
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    // Ignore the signal already present when a cached page is first composed.
    var observed by remember(feedKey) { mutableIntStateOf(signal) }
    LaunchedEffect(signal) {
        if (observed != signal) {
            observed = signal
            if (focused) {
                list.scrollToLatest(reduceMotion)
                loadLatest()
            }
        }
    }
}

package blue.catbird.feature.notifications

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationType
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.SectionTabs
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import blue.catbird.ui.feed.scrollToLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    onNotificationClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFeedClick: (String) -> Unit = {},
    onActivityClick: (List<String>) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onComposeClick: () -> Unit = {},
    onReplyToPost: (String) -> Unit = onNotificationClick,
    onQuotePost: (String) -> Unit = onNotificationClick,
    selectedPostUri: String? = null,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    NotificationsContent(
        uiState = uiState,
        onScrolledDown = viewModel::setScrolledDown,
        onLoadMore = viewModel::loadMore,
        onTogglePriority = viewModel::togglePriorityFilter,
        onSelectTab = viewModel::selectTab,
        onLoadLatest = viewModel::onLoadLatest,
        onRefresh = viewModel::refresh,
        onSettingsClick = onSettingsClick,
        onComposeClick = onComposeClick,
    ) { item ->
        NotificationFeedRow(
            item = item,
            onPostClick = onNotificationClick,
            onAuthorClick = onAuthorClick,
            onFeedClick = onFeedClick,
            onActivityClick = onActivityClick,
            onReplyClick = onReplyToPost,
            onQuoteClick = onQuotePost,
            onLikeToggle = { viewModel.toggleLike(it) },
            onRepostToggle = { viewModel.toggleRepost(it) },
            onBookmarkToggle = { viewModel.toggleBookmark(it) },
            isSelected = selectedPostUri != null && item.targetPostUri() == selectedPostUri,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationsContent(
    uiState: NotificationsUiState,
    onScrolledDown: (Boolean) -> Unit,
    onLoadMore: () -> Unit,
    onTogglePriority: () -> Unit,
    onSelectTab: (NotificationFilter) -> Unit,
    onLoadLatest: () -> Unit,
    onRefresh: () -> Unit,
    onSettingsClick: () -> Unit,
    onComposeClick: () -> Unit,
    renderItem: @Composable (NotificationItem) -> Unit,
) {
    val visibleItems =
        remember(uiState.items) {
            uiState.items.filter { item ->
                when (item.type) {
                    NotificationType.UNKNOWN -> false
                    NotificationType.REPLY,
                    NotificationType.MENTION,
                    NotificationType.QUOTE,
                    -> item.subjectPost != null
                    else -> true
                }
            }
        }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val allListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val mentionsListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val listState = if (uiState.filter == NotificationFilter.ALL) allListState else mentionsListState
    val snackbarHostState = remember { SnackbarHostState() }
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val coroutineScope = rememberCoroutineScope()

    val isScrolledDown by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 2 || listState.firstVisibleItemScrollOffset > 300 }
    }

    LaunchedEffect(isScrolledDown) {
        onScrolledDown(isScrolledDown)
    }

    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null && uiState.items.isNotEmpty()) {
            snackbarHostState.showSnackbar(
                message = error,
                duration = SnackbarDuration.Short,
            )
        }
    }

    // Infinite scroll
    LaunchedEffect(listState) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            total > 0 && last >= total - 4
        }.distinctUntilChanged()
            .collect { isNearBottom ->
                if (isNearBottom) {
                    onLoadMore()
                }
            }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column(
                modifier =
                    Modifier
                        .displayCutoutPadding()
                        .background(MaterialTheme.colorScheme.surface),
            ) {
                TopAppBar(
                    title = {
                        val titleStyle = expressiveTopAppBarTitleStyle()
                        Text(
                            stringResource(R.string.settings_row_notifications),
                            style = titleStyle,
                            autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = titleStyle.fontSize),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        if (uiState.isLoading && uiState.items.isNotEmpty()) {
                            CircularProgressIndicator(
                                modifier =
                                    Modifier
                                        .padding(end = 12.dp)
                                        .size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        IconButton(onClick = onTogglePriority, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = if (uiState.isPriorityOnly) Icons.Filled.Person else Icons.Filled.FilterList,
                                contentDescription =
                                    if (uiState.isPriorityOnly) {
                                        "Priority filter active (followed only)"
                                    } else {
                                        "Filter by followed users only"
                                    },
                                tint =
                                    if (uiState.isPriorityOnly) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(onClick = onSettingsClick, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = "Notification settings",
                            )
                        }
                    },
                    scrollBehavior = scrollBehavior,
                )

                val unreadTabs =
                    buildSet {
                        if (uiState.hasUnread) add(NotificationFilter.ALL)
                        if (uiState.hasUnreadMentions) add(NotificationFilter.MENTIONS)
                    }
                SectionTabs(
                    tabs = NotificationFilter.entries,
                    selected = uiState.filter,
                    label = { if (it == NotificationFilter.ALL) "All" else "Mentions" },
                    onSelect = { tab ->
                        if (tab == uiState.filter) {
                            coroutineScope.launch {
                                listState.scrollToLatest(reduceMotion)
                                onLoadLatest()
                            }
                        } else {
                            onSelectTab(tab)
                        }
                    },
                    unreadTabs = unreadTabs,
                    trailing =
                        if (uiState.isPriorityOnly) {
                            {
                                InputChip(
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    selected = true,
                                    onClick = onTogglePriority,
                                    label = { Text(stringResource(R.string.misc_following_only)) },
                                    trailingIcon = {
                                        Icon(Icons.Default.Close, contentDescription = "Remove filter", modifier = Modifier.size(16.dp))
                                    },
                                )
                            }
                        } else {
                            null
                        },
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onComposeClick,
                modifier = Modifier.displayCutoutPadding(),
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(Icons.Filled.Edit, contentDescription = "Compose")
            }
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            PullToRefreshBox(
                isRefreshing = uiState.isLoading,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    uiState.isLoading && uiState.items.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }

                    uiState.error != null && uiState.items.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Card(
                                shape = RoundedCornerShape(24.dp),
                                colors =
                                    CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    ),
                                modifier =
                                    Modifier
                                        .padding(horizontal = 24.dp)
                                        .fillMaxWidth(),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                ) {
                                    Text(
                                        text = uiState.error ?: stringResource(R.string.misc_failed_to_load_notifications),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    Spacer(modifier = Modifier.height(14.dp))
                                    Button(
                                        onClick = onRefresh,
                                        shape = CircleShape,
                                    ) {
                                        Text(stringResource(R.string.common_retry))
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 80.dp),
                        ) {
                            // Mentions warning header
                            if (uiState.filter == NotificationFilter.MENTIONS && uiState.mentionsListDisabled) {
                                item(key = "mentions_disabled_warning") {
                                    Card(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(16.dp),
                                        shape = RoundedCornerShape(20.dp),
                                        colors =
                                            CardDefaults.cardColors(
                                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                            ),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Info,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(24.dp),
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(R.string.misc_mentions_disabled),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                )
                                                Text(
                                                    text = stringResource(R.string.misc_reply_quote_and_mention_notifications_are),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                )
                                                TextButton(
                                                    onClick = onSettingsClick,
                                                    modifier = Modifier.align(Alignment.End),
                                                ) {
                                                    Text(stringResource(R.string.settings_title))
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (visibleItems.isEmpty()) {
                                item(key = "empty_state") {
                                    NotificationEmptyState(uiState, onLoadMore)
                                }
                            } else {
                                items(
                                    items = visibleItems,
                                    key = { it.key },
                                    contentType = { item ->
                                        when (item.type) {
                                            NotificationType.REPLY,
                                            NotificationType.MENTION,
                                            NotificationType.QUOTE,
                                            -> "post_notification"
                                            NotificationType.UNKNOWN -> "unknown_notification"
                                            else -> "aggregated_notification"
                                        }
                                    },
                                ) { item ->
                                    renderItem(item)
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    )
                                }

                                if (uiState.isLoadingMore) {
                                    item(key = "loading_more", contentType = "loading_more") {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(16.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // "New notifications" / "Back to top" floating pill
            val hasNewNotifications =
                when (uiState.filter) {
                    NotificationFilter.ALL -> uiState.hasUnread
                    NotificationFilter.MENTIONS -> uiState.hasUnreadMentions
                }
            val showPill = !uiState.isLoading && (isScrolledDown || hasNewNotifications)
            AnimatedVisibility(
                visible = showPill,
                enter = CatbirdMotionTransitions.floatingPillEnter(withScale = false),
                exit = CatbirdMotionTransitions.floatingPillExit(withScale = false),
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp),
            ) {
                val pillBg =
                    if (hasNewNotifications) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                val pillFg =
                    if (hasNewNotifications) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                Box(
                    modifier =
                        Modifier
                            .shadow(elevation = 6.dp, shape = CircleShape)
                            .clip(CircleShape)
                            .background(pillBg)
                            .clickable {
                                coroutineScope.launch {
                                    listState.scrollToLatest(reduceMotion)
                                    if (hasNewNotifications) {
                                        onLoadLatest()
                                    }
                                }
                            }.heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.ArrowUpward,
                            contentDescription = null,
                            tint = pillFg,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text =
                                if (hasNewNotifications) {
                                    stringResource(
                                        R.string.misc_new_notifications,
                                    )
                                } else {
                                    stringResource(R.string.misc_back_to_top)
                                },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = pillFg,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationEmptyState(
    state: NotificationsUiState,
    onLoadMore: () -> Unit,
) {
    val mentions = state.filter == NotificationFilter.MENTIONS
    val title =
        when {
            state.isLoadingMore -> R.string.notifications_empty_loading
            state.hasMore -> R.string.notifications_empty_filtered
            mentions -> R.string.notifications_empty_mentions
            else -> R.string.notifications_empty_all
        }
    val canLoad = state.hasMore && !state.isLoadingMore
    CatbirdEmptyState(
        title = stringResource(title),
        message = notificationEmptyHint(state),
        actionLabel = if (canLoad) stringResource(R.string.notifications_empty_older) else null,
        onAction = if (canLoad) onLoadMore else null,
        textDirection = TextDirection.Content,
        // Prioritize the paging action over artwork when older activity may exist.
        companionSlot =
            if (state.hasMore || state.isLoadingMore) {
                null
            } else {
                {
                    CatbirdBirdCompanion(
                        size = 64.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.NEUTRAL,
                    )
                }
            },
    )
}

@Composable
private fun notificationEmptyHint(state: NotificationsUiState): String? =
    when {
        state.isLoadingMore || state.hasMore -> null
        state.filter == NotificationFilter.MENTIONS && state.mentionsListDisabled -> null
        state.isPriorityOnly -> stringResource(R.string.notifications_empty_following)
        state.filter == NotificationFilter.MENTIONS -> stringResource(R.string.notifications_empty_mentions_hint)
        else -> stringResource(R.string.notifications_empty_all_hint)
    }

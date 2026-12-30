package blue.catbird.feature.bookmarks

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.FeedPost
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.adaptive.adaptiveContentWidth
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit = {},
    onAuthorClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    viewModel: BookmarksViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BookmarksContent(
        uiState = uiState,
        onBack = onBack,
        onPostClick = onPostClick,
        onAuthorClick = onAuthorClick,
        onReplyToPost = onReplyToPost,
        onQuotePost = onQuotePost,
        refresh = viewModel::refresh,
        loadMore = viewModel::loadMore,
        removeBookmark = viewModel::removeBookmark,
        consumeRemoval = viewModel::consumeRemoval,
        undoRemove = viewModel::undoRemove,
        toggleLike = viewModel::toggleLike,
        toggleRepost = viewModel::toggleRepost,
        clearError = viewModel::clearError,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookmarksContent(
    uiState: BookmarksUiState,
    onBack: () -> Unit = {},
    onPostClick: (String) -> Unit = {},
    onAuthorClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    refresh: () -> Unit = {},
    loadMore: () -> Unit = {},
    removeBookmark: (FeedPost) -> Unit = {},
    consumeRemoval: () -> Unit = {},
    undoRemove: (FeedPost) -> Unit = {},
    toggleLike: (FeedPost) -> Unit = {},
    toggleRepost: (FeedPost) -> Unit = {},
    clearError: () -> Unit = {},
) {
    val snackbarHostState = rememberBookmarkMessages(uiState, consumeRemoval, undoRemove, clearError)
    val scope = rememberCoroutineScope()

    // Keep the original reading position separate from the filtered list, including across Back.
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    val term = query.orEmpty().trim()
    val posts =
        remember(uiState.posts, uiState.searchFields, term) {
            uiState.posts.matchingBookmarks(term, uiState.searchFields)
        }
    val visibleList = rememberBookmarkList(uiState, term, query == null, loadMore)
    BackHandler(enabled = query != null) { query = null }

    Scaffold(
        topBar = {
            BookmarksHeader(
                query = query,
                count = uiState.posts.size,
                hasMore = uiState.hasMore,
                onQuery = { query = it },
                onBack = onBack,
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    modifier = Modifier.padding(12.dp),
                    action = {
                        data.visuals.actionLabel?.let { label ->
                            TextButton(onClick = data::performAction, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(label, color = MaterialTheme.colorScheme.inversePrimary)
                            }
                        }
                    },
                ) { Text(data.visuals.message) }
            }
        },
    ) { padding ->
        CatbirdPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            isInitialLoading = uiState.isLoading && posts.isEmpty(),
            onRefresh = refresh,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
        ) {
            LazyColumn(
                state = visibleList,
                verticalArrangement = if (posts.isEmpty()) Arrangement.Center else Arrangement.Top,
                modifier = Modifier.adaptiveContentWidth().testTag("bookmarks_list"),
            ) {
                if (uiState.loadFailure == BookmarkLoadFailure.Refresh && uiState.posts.isNotEmpty()) {
                    item(key = "refresh") {
                        PageAction(refresh, R.string.bookmarks_refresh_failure)
                    }
                }
                if (posts.isEmpty()) {
                    item(key = "status") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            BookmarksStatus(uiState, refresh, loadMore)
                        }
                    }
                }
                items(
                    items = posts,
                    key = { it.uri },
                ) { post ->
                    val handlePostClick = remember(post.uri) { { onPostClick(post.uri) } }
                    val handleAuthorClick = remember(post.author.did) { { onAuthorClick(post.author.did) } }

                    // Restoring a settled swipe after Undo could remove the same post again.
                    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
                    val dismissState =
                        remember {
                            SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold)
                        }

                    SwipeToDismissBox(
                        state = dismissState,
                        onDismiss = { value ->
                            if (value == SwipeToDismissBoxValue.EndToStart) {
                                removeBookmark(post)
                                // A synchronous rejection may never remove this row from composition.
                                scope.launch { dismissState.snapTo(SwipeToDismissBoxValue.Settled) }
                            }
                        },
                        enableDismissFromStartToEnd = false,
                        enableDismissFromEndToStart = true,
                        backgroundContent = {
                            val color =
                                when (dismissState.dismissDirection) {
                                    SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                                    else -> Color.Transparent
                                }
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .background(color)
                                        .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        },
                    ) {
                        PostCard(
                            post = post,
                            onPostClick = handlePostClick,
                            onAuthorClick = handleAuthorClick,
                            onRepostClick = { toggleRepost(post) },
                            onLikeClick = { toggleLike(post) },
                            onBookmark = { removeBookmark(post) },
                            onReplyClick = { onReplyToPost(post.uri) },
                            onQuoteClick = { onQuotePost(post.uri) },
                            onQuotePostClick = onPostClick,
                            modifier = Modifier.background(MaterialTheme.colorScheme.background),
                        )
                    }
                }

                if (posts.isNotEmpty()) {
                    item(key = "more") {
                        BookmarkPageFooter(uiState, query != null, loadMore)
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarksStatus(
    state: BookmarksUiState,
    refresh: () -> Unit,
    loadMore: () -> Unit,
) {
    when {
        state.isLoading || state.isLoadingMore -> CircularWavyProgressIndicator()
        state.isRefreshing -> Unit
        state.loadFailure == BookmarkLoadFailure.More -> PageAction(loadMore, R.string.bookmarks_more_failure)
        state.posts.isEmpty() && state.loadFailure == BookmarkLoadFailure.Refresh -> {
            val loadError = state.loadError
            if (loadError != null) {
                CatbirdErrorState(
                    error = loadError,
                    onRetry = refresh,
                    retryLabel = stringResource(R.string.bookmarks_retry),
                )
            } else {
                CatbirdErrorState(
                    title = stringResource(R.string.bookmarks_failure),
                    onRetry = refresh,
                    retryLabel = stringResource(R.string.bookmarks_retry),
                )
            }
        }
        state.posts.isEmpty() && !state.hasMore ->
            CatbirdEmptyState(
                title = stringResource(R.string.bookmarks_empty),
                message = stringResource(R.string.bookmarks_hint),
                companionSlot = {
                    CatbirdBirdCompanion(size = 64.dp, role = BirdRole.COMPANION, mood = BirdMood.NEUTRAL)
                },
            )
        state.posts.isEmpty() -> PageAction(loadMore)
        else ->
            CatbirdEmptyState(
                title = stringResource(R.string.bookmarks_no_match),
                actionLabel = if (state.hasMore) stringResource(R.string.bookmarks_more) else null,
                onAction = loadMore,
            )
    }
}

@Composable
private fun PageAction(
    onClick: () -> Unit,
    error: Int? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (error != null) {
            Text(
                text = stringResource(error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        Button(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (error == null) R.string.bookmarks_more else R.string.bookmarks_retry))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookmarksHeader(
    query: String?,
    count: Int,
    hasMore: Boolean,
    onQuery: (String?) -> Unit,
    onBack: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var focusOnOpen by remember { mutableStateOf(false) }
    if (query != null) {
        val focusManager = LocalFocusManager.current
        LaunchedEffect(Unit) {
            if (focusOnOpen) focus.requestFocus()
            focusOnOpen = false
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).padding(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { onQuery(null) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.bookmarks_close))
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQuery,
                        modifier = Modifier.weight(1f).focusRequester(focus).testTag("bookmarks_query"),
                        singleLine = true,
                        label = { Text(stringResource(R.string.bookmarks_query)) },
                        shape = MaterialTheme.shapes.extraLarge,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    )
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQuery("") }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, stringResource(R.string.bookmarks_clear))
                        }
                    }
                }
                Text(
                    stringResource(R.string.bookmarks_scope),
                    modifier = Modifier.padding(start = 56.dp, top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        TopAppBar(
            title = {
                val style = expressiveTopAppBarTitleStyle()
                val title = stringResource(R.string.bookmarks_title)
                val shortTitle = stringResource(R.string.bookmarks_short_title)
                val badge = if (hasMore) "$count+" else count.toString()
                val badgeStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                val measurer = rememberTextMeasurer()
                BoxWithConstraints {
                    val density = LocalDensity.current
                    val gap = 10.dp
                    val inset = 10.dp
                    val badgeWidth = remember(measurer, badge, badgeStyle) { measurer.measure(badge, badgeStyle).size.width }
                    val shortWidth = remember(measurer, shortTitle, style) { measurer.measure(shortTitle, style).size.width }
                    val titleWidth = remember(measurer, title, style) { measurer.measure(title, style).size.width }
                    val remaining = constraints.maxWidth - with(density) { (gap + inset * 2).roundToPx() } - badgeWidth
                    val showCount = count > 0 && shortWidth <= remaining
                    val available = if (showCount) remaining else constraints.maxWidth
                    val short = titleWidth > available
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Text(
                            text = if (short) shortTitle else title,
                            style = style,
                            maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = style.fontSize),
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (showCount) {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                Text(
                                    text = badge,
                                    maxLines = 1,
                                    style = badgeStyle,
                                    modifier = Modifier.padding(horizontal = inset, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.bookmarks_back))
                }
            },
            actions = {
                if (count > 0) {
                    IconButton(onClick = {
                        focusOnOpen = true
                        onQuery("")
                    }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Search, stringResource(R.string.bookmarks_search))
                    }
                }
            },
        )
    }
}

@Composable
private fun rememberBookmarkMessages(
    uiState: BookmarksUiState,
    consumeRemoval: () -> Unit,
    undoRemove: (FeedPost) -> Unit,
    clearError: () -> Unit,
): SnackbarHostState {
    val snackbarHostState = remember { SnackbarHostState() }
    val activity = LocalActivity.current
    val latestState by rememberUpdatedState(uiState)
    val latestConsume by rememberUpdatedState(consumeRemoval)
    val latestClear by rememberUpdatedState(clearError)
    DisposableEffect(activity) {
        onDispose {
            // A navigation round-trip must not repeat transient prompts. Allow a rotation
            // to reconstruct the currently visible message from the retained view model.
            if (activity?.isChangingConfigurations != true) {
                if (latestState.recentlyRemoved != null) latestConsume()
                if (latestState.error != null) latestClear()
            }
        }
    }

    val updateFailure = stringResource(R.string.bookmarks_action_failure)
    val removedLabel = stringResource(R.string.bookmarks_removed)
    val undoLabel = stringResource(R.string.bookmarks_undo)
    LaunchedEffect(uiState.error) {
        val currentError = uiState.error
        if (currentError != null) {
            snackbarHostState.showSnackbar(
                message = currentError.message.ifBlank { updateFailure },
                duration = SnackbarDuration.Short,
            )
            clearError()
        }
    }

    LaunchedEffect(uiState.recentlyRemoved) {
        val removed = uiState.recentlyRemoved ?: return@LaunchedEffect
        val result =
            snackbarHostState.showSnackbar(
                message = removedLabel,
                actionLabel = undoLabel,
                duration = SnackbarDuration.Long,
            )
        consumeRemoval()
        if (result == SnackbarResult.ActionPerformed) undoRemove(removed)
    }

    return snackbarHostState
}

@Composable
private fun rememberBookmarkList(
    uiState: BookmarksUiState,
    term: String,
    autoPage: Boolean,
    loadMore: () -> Unit,
): LazyListState {
    val listState = rememberLazyListState()
    val visibleList = if (term.isEmpty()) listState else key(term) { rememberLazyListState() }
    LaunchedEffect(uiState.loadFailure) {
        if (uiState.loadFailure == BookmarkLoadFailure.Refresh && visibleList.firstVisibleItemIndex <= 1) {
            // Pull-to-refresh inserts a recovery row before the previously anchored first post.
            visibleList.scrollToItem(0)
        }
    }
    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val last =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            total > 0 && last >= total - 5
        }
    }
    val canAppend = uiState.hasMore && uiState.loadFailure == null && uiState.posts.isNotEmpty()
    LaunchedEffect(shouldLoadMore, uiState.cursor, autoPage, canAppend) {
        // Search only loaded posts. Fetch further pages only when someone asks.
        if (autoPage && shouldLoadMore && canAppend) {
            loadMore()
        }
    }

    return visibleList
}

@Composable
private fun BookmarkPageFooter(
    uiState: BookmarksUiState,
    searching: Boolean,
    loadMore: () -> Unit,
) {
    when {
        uiState.isLoadingMore ->
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularWavyProgressIndicator()
            }
        uiState.loadFailure == BookmarkLoadFailure.More -> PageAction(loadMore, R.string.bookmarks_more_failure)
        uiState.hasMore && !uiState.isRefreshing && (searching || uiState.loadFailure != null) ->
            PageAction(loadMore)
        else -> Unit
    }
}

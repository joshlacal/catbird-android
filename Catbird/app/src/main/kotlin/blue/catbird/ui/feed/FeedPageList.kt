package blue.catbird.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.feed.FeedPageState
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedError
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.InterstitialKind
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.theme.PostSpacing
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.RepostHeader
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedPageList(
    state: FeedPageState,
    descriptor: FeedDescriptor,
    listState: LazyListState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onPostClick: (FeedPost) -> Unit,
    onAuthorClick: (String) -> Unit,
    onLikeClick: (FeedPost) -> Unit,
    onRepostClick: (FeedPost) -> Unit,
    onBookmarkClick: (FeedPost) -> Unit = {},
    onQuoteClick: (FeedPost) -> Unit = {},
    onReplyClick: (FeedPost) -> Unit = {},
    onReportClick: (FeedPost) -> Unit = {},
    onQuotePostClick: (String) -> Unit = {},
    onViewFullThread: (String) -> Unit = {},
    onShowLess: ((postUri: String, feedContext: String?, reqId: String?) -> Unit)? = null,
    onShowMore: ((postUri: String, feedContext: String?, reqId: String?) -> Unit)? = null,
    onDiscoverClick: () -> Unit = {},
    onRemoveFeedClick: (String) -> Unit = {},
    onItemVisible: (FeedRow) -> Unit = {},
    interstitial: @Composable (InterstitialKind) -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(bottom = 88.dp),
    modifier: Modifier = Modifier,
    onRevealFilter: (FeedRow.CollapsedByFilter) -> Unit = {},
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val currentOnItemVisible by rememberUpdatedState(onItemVisible)
    val currentState by rememberUpdatedState(state)
    val rowsByKey = remember(state.rows) { state.rows.associateBy { it.key } }
    val currentRowsByKey by rememberUpdatedState(rowsByKey)
    val seenRowKeys = remember(descriptor) { mutableSetOf<String>() }

    LaunchedEffect(state.isRefreshing) {
        if (state.isRefreshing) {
            seenRowKeys.clear()
        }
    }

    // 1. Pagination trigger: boolean threshold with zero scroll-frame overhead
    LaunchedEffect(listState) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            total > 0 && last >= total - 4
        }.distinctUntilChanged().collect { isNearBottom ->
            if (isNearBottom && currentState.hasMore && !currentState.isLoadingMore && !currentState.loadMoreError) {
                currentOnLoadMore()
            }
        }
    }

    // 2. Visible items detector: reports newly visible items once with O(1) lookup
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }
        }.distinctUntilChanged().collect { visibleKeys ->
            for (key in visibleKeys) {
                val row = currentRowsByKey[key]
                if (row != null && seenRowKeys.add(key)) {
                    currentOnItemVisible(row)
                }
            }
        }
    }

    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            state.isLoading && state.rows.isEmpty() -> {
                FeedCardSkeleton(
                    count = 5,
                    contentPadding = contentPadding,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            state.error != null && state.rows.isEmpty() -> {
                FeedErrorDisplay(
                    error = state.error,
                    onRetry = onRefresh,
                    onRemoveFeed = onRemoveFeedClick,
                    onAuthorClick = onAuthorClick,
                )
            }

            state.isEmpty -> {
                FeedEmptyDisplay(
                    descriptor = descriptor,
                    onDiscoverClick = onDiscoverClick,
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = contentPadding,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .testTag("feed_list"),
                ) {
                    items(
                        items = state.rows,
                        key = { it.key },
                        contentType = ::feedRowContentType,
                    ) { row ->
                        when (row) {
                            is FeedRow.Slice -> {
                                FeedSliceRowItem(
                                    row = row,
                                    onPostClick = onPostClick,
                                    onAuthorClick = onAuthorClick,
                                    onLikeClick = onLikeClick,
                                    onRepostClick = onRepostClick,
                                    onBookmarkClick = onBookmarkClick,
                                    onQuoteClick = onQuoteClick,
                                    onReplyClick = onReplyClick,
                                    onReportClick = onReportClick,
                                    onQuotePostClick = onQuotePostClick,
                                    onShowLess = onShowLess,
                                    onShowMore = onShowMore,
                                )
                            }

                            is FeedRow.CollapsedByFilter -> {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    Text(
                                        stringResource(R.string.feed_collapsed_by_smart_filters),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(row.rule.kindLabel, style = MaterialTheme.typography.bodyMedium)
                                    TextButton(
                                        onClick = { onRevealFilter(row) },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text(stringResource(R.string.feed_show_post)) }
                                }
                                HorizontalDivider()
                            }

                            FeedRow.AllFiltered -> {
                                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                    Text(
                                        stringResource(R.string.feed_smart_filters_hid_these_posts),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    if (state.hasMore && !state.isLoadingMore && !state.loadMoreError) {
                                        TextButton(
                                            onClick = onLoadMore,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text(stringResource(R.string.feed_load_older_posts)) }
                                    }
                                }
                            }

                            is FeedRow.ViewFullThread -> {
                                Surface(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable(role = Role.Button) { onViewFullThread(row.uri) }
                                            .minimumInteractiveComponentSize(),
                                    color = MaterialTheme.colorScheme.surface,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 68.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.feed_view_full_thread),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                            }

                            is FeedRow.FallbackMarker -> {
                                DiscoverFallbackHeader(onDiscoverClick = onDiscoverClick)
                            }

                            is FeedRow.ShowLessFollowup -> {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.VisibilityOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = stringResource(R.string.feed_we_ll_show_fewer_posts_like),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                            }

                            is FeedRow.LoadMoreError -> {
                                Surface(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable(role = Role.Button) { onRetryLoadMore() }
                                            .minimumInteractiveComponentSize(),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                ) {
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(16.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.feed_failed_to_load_more_posts_tap),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }

                            is FeedRow.ShutdownNotice -> {
                                Card(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = stringResource(R.string.feed_this_feed_has_been_shut_down),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                    }
                                }
                            }

                            is FeedRow.InterstitialSlot -> {
                                interstitial(row.kind)
                            }
                        }
                    }

                    if (state.isLoadingMore) {
                        item(key = "footer-loading-more", contentType = "footer_loading") {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        }
                    }

                    if (state.endOfFeed && descriptor is FeedDescriptor.Following) {
                        item(key = "footer-end-of-following", contentType = "footer_end_of_following") {
                            FollowingEndOfFeed(onDiscoverClick = onDiscoverClick)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DiscoverFallbackHeader(
    onDiscoverClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.feed_you_re_all_caught_up),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.feed_here_s_what_s_trending_on),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onDiscoverClick) {
                Text(stringResource(R.string.feed_explore_more_feeds))
            }
        }
    }
}

@Composable
fun FollowingEndOfFeed(
    onDiscoverClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.feed_you_ve_reached_the_end_of),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.feed_follow_more_accounts_or_explore_community),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onDiscoverClick) {
            Text(stringResource(R.string.feed_discover_feeds))
        }
    }
}

@Composable
private fun FeedEmptyDisplay(
    descriptor: FeedDescriptor,
    onDiscoverClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text =
                    if (descriptor is FeedDescriptor.Following) {
                        stringResource(
                            R.string.feed_your_timeline_is_quiet,
                        )
                    } else {
                        stringResource(R.string.feed_this_feed_is_empty)
                    },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text =
                    if (descriptor is FeedDescriptor.Following) {
                        stringResource(R.string.feed_follow_interesting_people_and_feeds_to)
                    } else {
                        stringResource(R.string.feed_no_posts_have_been_published_to)
                    },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (descriptor is FeedDescriptor.Following) {
                Spacer(modifier = Modifier.height(24.dp))
                Button(onClick = onDiscoverClick) {
                    Text(stringResource(R.string.feed_discover_feeds_people))
                }
            }
        }
    }
}

@Composable
private fun FeedErrorDisplay(
    error: FeedError,
    onRetry: () -> Unit,
    onRemoveFeed: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.feed_could_not_load_feed),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = error.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRetry) {
                    Text(stringResource(R.string.common_retry))
                }

                if (error is FeedError.FeedgenDown) {
                    OutlinedButton(onClick = { onAuthorClick(error.ownerDid) }) {
                        Text(stringResource(R.string.feed_view_author))
                    }
                }
            }

            if (error is FeedError.FeedgenDown) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = { onRemoveFeed(error.feedUri) }) {
                    Text(stringResource(R.string.feed_remove_feed), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private fun feedRowContentType(row: FeedRow): String =
    when (row) {
        is FeedRow.CollapsedByFilter -> "smart_filter_disclosure"
        FeedRow.AllFiltered -> "all_filtered"
        is FeedRow.Slice -> "feed_slice"
        is FeedRow.ViewFullThread -> "view_full_thread"
        is FeedRow.FallbackMarker -> "fallback_marker"
        is FeedRow.ShowLessFollowup -> "show_less_followup"
        is FeedRow.LoadMoreError -> "load_more_error"
        is FeedRow.ShutdownNotice -> "shutdown_notice"
        is FeedRow.InterstitialSlot -> "interstitial_${row.kind.name}"
    }

@Composable
private fun FeedSliceRowItem(
    row: FeedRow.Slice,
    onPostClick: (FeedPost) -> Unit,
    onAuthorClick: (String) -> Unit,
    onLikeClick: (FeedPost) -> Unit,
    onRepostClick: (FeedPost) -> Unit,
    onBookmarkClick: (FeedPost) -> Unit,
    onQuoteClick: (FeedPost) -> Unit,
    onReplyClick: (FeedPost) -> Unit,
    onReportClick: (FeedPost) -> Unit,
    onQuotePostClick: (String) -> Unit,
    onShowLess: ((postUri: String, feedContext: String?, reqId: String?) -> Unit)?,
    onShowMore: ((postUri: String, feedContext: String?, reqId: String?) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val itemPost = row.slice.items.getOrNull(row.indexInSlice) ?: row.slice.post
    val isTop = row.indexInSlice == 0
    val isBottom = row.indexInSlice == row.slice.items.size - 1
    val isConnected = row.slice.items.size > 1

    val postClick = remember(itemPost, onPostClick) { { onPostClick(itemPost) } }
    val authorClick = remember(itemPost.author.did, onAuthorClick) { { onAuthorClick(itemPost.author.did) } }
    val likeClick = remember(itemPost, onLikeClick) { { onLikeClick(itemPost) } }
    val repostClick = remember(itemPost, onRepostClick) { { onRepostClick(itemPost) } }
    val bookmarkClick = remember(itemPost, onBookmarkClick) { { onBookmarkClick(itemPost) } }
    val quoteClick = remember(itemPost, onQuoteClick) { { onQuoteClick(itemPost) } }
    val replyClick = remember(itemPost, onReplyClick) { { onReplyClick(itemPost) } }
    val reportClick = remember(itemPost, onReportClick) { { onReportClick(itemPost) } }
    val feedContext = itemPost.feedContext ?: row.slice.feedContext
    val reqId = itemPost.reqId ?: row.slice.reqId
    val showLessClick = rememberFeedFeedbackClick(itemPost.uri, feedContext, reqId, onShowLess)
    val showMoreClick = rememberFeedFeedbackClick(itemPost.uri, feedContext, reqId, onShowMore)

    val repost = if (isTop) (row.slice.reason as? FeedReason.Repost) ?: (itemPost.reason as? FeedReason.Repost) else null
    val parent = itemPost.reply?.parentAuthor?.takeIf { row.showReplyTo }
    Column(modifier = modifier) {
        repost?.let { reason ->
            RepostHeader(reason, onClick = { onAuthorClick(reason.by.did) })
        }
        if (parent != null) {
            Text(
                text = stringResource(R.string.feed_replying_to, parent.handle),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                    Modifier.padding(
                        start = PostSpacing.TextStart,
                        end = PostSpacing.Margin,
                        top = if (repost == null) PostSpacing.Top else PostSpacing.ContextGap,
                    ),
            )
        }

        PostCard(
            post = itemPost,
            precomputedCardData = row.cardData,
            onPostClick = postClick,
            onAuthorClick = authorClick,
            onLikeClick = likeClick,
            onRepostClick = repostClick,
            onBookmark = bookmarkClick,
            onQuoteClick = quoteClick,
            onReplyClick = replyClick,
            onReport = reportClick,
            onQuotePostClick = onQuotePostClick,
            onShowLess = showLessClick,
            onShowMore = showMoreClick,
            threadConnectorAbove = !isTop && isConnected,
            showDivider = false,
            hasContext = repost != null || parent != null,
        )

        if (!isBottom && isConnected) {
            // Thread connector indicator between items
            Box(
                modifier =
                    Modifier
                        .padding(start = PostSpacing.ConnectorStart)
                        .width(PostSpacing.ConnectorWidth)
                        .height(8.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
            )
        } else {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                thickness = PostSpacing.Divider,
            )
        }
    }
}

@Composable
private fun rememberFeedFeedbackClick(
    postUri: String,
    feedContext: String?,
    reqId: String?,
    callback: ((postUri: String, feedContext: String?, reqId: String?) -> Unit)?,
): (() -> Unit)? =
    remember(postUri, feedContext, reqId, callback) {
        callback?.let { handler -> { handler(postUri, feedContext, reqId) } }
    }

@Composable
fun FeedFeedbackSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    thumbUpMessage: String = "We'll show more posts like this.",
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
    ) { data ->
        Snackbar(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            shape = RoundedCornerShape(12.dp),
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (data.visuals.message == thumbUpMessage) {
                    Icon(
                        imageVector = Icons.Outlined.ThumbUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.inversePrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = data.visuals.message,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

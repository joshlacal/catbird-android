package blue.catbird.ui.feed

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompassCalibration
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.minimumInteractiveComponentSize
import blue.catbird.data.feed.FeedPageState
import blue.catbird.domain.feed.FeedDescriptor
import androidx.compose.foundation.layout.PaddingValues
import blue.catbird.domain.feed.FeedError
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.InterstitialKind
import blue.catbird.domain.model.FeedPost
import blue.catbird.ui.components.PostCard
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
    onQuoteClick: (FeedPost) -> Unit = {},
    onReplyClick: (FeedPost) -> Unit = {},
    onViewFullThread: (String) -> Unit = {},
    onShowLess: (String) -> Unit = {},
    onShowMore: (String) -> Unit = {},
    onDiscoverClick: () -> Unit = {},
    onRemoveFeedClick: (String) -> Unit = {},
    onItemVisible: (FeedRow) -> Unit = {},
    interstitial: @Composable (InterstitialKind) -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(listState, state.rows) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val isNearBottom = total > 0 && last >= total - 4
            val visibleKeys = listState.layoutInfo.visibleItemsInfo.map { it.key }
            Pair(isNearBottom, visibleKeys)
        }.distinctUntilChanged().collect { (isNearBottom, visibleKeys) ->
            if (isNearBottom && state.hasMore && !state.isLoadingMore && !state.loadMoreError) {
                onLoadMore()
            }
            // Report visible rows
            val keySet = visibleKeys.toSet()
            state.rows.filter { it.key in keySet }.forEach { row ->
                onItemVisible(row)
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
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("feed_list"),
                ) {
                    items(
                        items = state.rows,
                        key = { it.key },
                    ) { row ->
                        when (row) {
                            is FeedRow.Slice -> {
                                val itemPost = row.slice.items.getOrNull(row.indexInSlice) ?: row.slice.post
                                val isTop = row.indexInSlice == 0
                                val isBottom = row.indexInSlice == row.slice.items.size - 1
                                val isConnected = row.slice.items.size > 1

                                Column {
                                    if (row.showReplyTo && itemPost.reply?.parentAuthor != null) {
                                        Text(
                                            text = "Replying to @${itemPost.reply.parentAuthor.handle}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(start = 68.dp, top = 6.dp, bottom = 2.dp),
                                        )
                                    }

                                    PostCard(
                                        post = itemPost,
                                        onPostClick = { onPostClick(itemPost) },
                                        onAuthorClick = { onAuthorClick(itemPost.author.did) },
                                        onLikeClick = { onLikeClick(itemPost) },
                                        onRepostClick = { onRepostClick(itemPost) },
                                        onQuoteClick = { onQuoteClick(itemPost) },
                                        onReplyClick = { onReplyClick(itemPost) },
                                        onShowLess = { onShowLess(itemPost.uri) },
                                        onShowMore = { onShowMore(itemPost.uri) },
                                    )

                                    if (!isBottom && isConnected) {
                                        // Thread connector indicator between items
                                        Box(
                                            modifier = Modifier
                                                .padding(start = 36.dp)
                                                .width(2.dp)
                                                .height(8.dp)
                                                .background(MaterialTheme.colorScheme.outlineVariant),
                                        )
                                    } else {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                                    }
                                }
                            }

                            is FeedRow.ViewFullThread -> {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .semantics { role = Role.Button }
                                        .clickable { onViewFullThread(row.uri) },
                                    color = MaterialTheme.colorScheme.surface,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 68.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "⋯ View full thread",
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
                                            text = "We'll show fewer posts like this.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                            }

                            is FeedRow.LoadMoreError -> {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .semantics { role = Role.Button }
                                        .clickable { onRetryLoadMore() },
                                    color = MaterialTheme.colorScheme.errorContainer,
                                ) {
                                    Row(
                                        modifier = Modifier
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
                                            text = "Failed to load more posts. Tap to retry.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }

                            is FeedRow.ShutdownNotice -> {
                                Card(
                                    modifier = Modifier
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
                                            text = "This feed has been shut down by its author.",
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
                        item(key = "footer-loading-more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        }
                    }

                    if (state.endOfFeed && descriptor is FeedDescriptor.Following) {
                        item(key = "footer-end-of-following") {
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
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "You're all caught up!",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Here's what's trending on Discover right now.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onDiscoverClick) {
                Text("Explore more feeds")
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
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "You've reached the end of your feed",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Follow more accounts or explore community feeds to see more posts.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onDiscoverClick) {
            Text("Discover feeds")
        }
    }
}

@Composable
private fun FeedEmptyDisplay(
    descriptor: FeedDescriptor,
    onDiscoverClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = if (descriptor is FeedDescriptor.Following) "Your timeline is quiet" else "This feed is empty",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (descriptor is FeedDescriptor.Following) {
                    "Follow interesting people and feeds to see posts here."
                } else {
                    "No posts have been published to this feed yet."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (descriptor is FeedDescriptor.Following) {
                Spacer(modifier = Modifier.height(24.dp))
                Button(onClick = onDiscoverClick) {
                    Text("Discover feeds & people")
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
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "Could not load feed",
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
                    Text("Retry")
                }

                if (error is FeedError.FeedgenDown) {
                    OutlinedButton(onClick = { onAuthorClick(error.ownerDid) }) {
                        Text("View author")
                    }
                }
            }

            if (error is FeedError.FeedgenDown) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = { onRemoveFeed(error.feedUri) }) {
                    Text("Remove feed", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

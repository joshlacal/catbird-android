package blue.catbird.feature.search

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.StarterPackCard
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.first

@Composable
private fun SearchPageEffect(
    listState: LazyListState,
    page: TabPage<*>,
    onLoadMore: () -> Unit,
) {
    val loadMore by rememberUpdatedState(onLoadMore)
    val ready = page.hasMore && !page.isLoading && !page.isLoadingMore && page.error == null
    LaunchedEffect(listState, page.cursor, ready) {
        if (!ready || page.cursor == null) return@LaunchedEffect
        // Moderation can filter out a whole page while the service still has more results.
        if (page.items.isNotEmpty()) {
            snapshotFlow {
                val layout = listState.layoutInfo
                val last = layout.visibleItemsInfo.lastOrNull()
                last != null && last.index >= layout.totalItemsCount - 4
            }.first { it }
        }
        loadMore()
    }
}

private fun LazyListScope.searchPageFooter(
    page: TabPage<*>,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
) {
    if (page.isLoadingMore || page.error != null) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (page.isLoadingMore) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                } else {
                    Text(
                        text = page.error.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(onClick = if (page.failedCursor != null) onLoadMore else onRefresh) {
                        Text("Retry")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostResultsList(
    page: TabPage<FeedPost>,
    query: String,
    hasFilters: Boolean,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    isRefreshing: Boolean,
    onLikePost: (FeedPost) -> Unit = {},
    onRepostPost: (FeedPost) -> Unit = {},
    onBookmarkPost: (FeedPost) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    notice: String? = null,
) {
    SearchPageEffect(listState, page, onLoadMore)

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            page.isLoading && page.items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            page.error != null && page.items.isEmpty() -> {
                SearchErrorState(error = page.error, onRetry = if (page.failedCursor != null) onLoadMore else onRefresh)
            }
            page.items.isEmpty() && page.isFetched && !page.hasMore -> {
                SearchEmptyState(query = query, hasFilters = hasFilters)
            }
            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(vertical = 4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (notice != null) {
                        item(key = "search-results-notice") {
                            Text(
                                text = notice,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                        .semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    // On refresh the same first post may match both searches. Keeping its old
                    // scroll anchor would put a newly inserted notice above the viewport.
                    items(page.items, key = { if (notice == null) it.uri else "with-notice:${it.uri}" }) { post ->
                        PostCard(
                            post = post,
                            onPostClick = { onPostClick(post.uri) },
                            onAuthorClick = { onAuthorClick(post.author.did) },
                            onLike = { onLikePost(post) },
                            onRepost = { onRepostPost(post) },
                            onBookmark = { onBookmarkPost(post) },
                            onReply = { onReplyToPost(post.uri) },
                            onQuote = { onQuotePost(post.uri) },
                            onQuotePostClick = onPostClick,
                        )
                    }

                    searchPageFooter(page, onLoadMore, onRefresh)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleResultsList(
    page: TabPage<ProfileView>,
    query: String,
    onAuthorClick: (String) -> Unit,
    onFollowClick: (ProfileView) -> Unit = {},
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    SearchPageEffect(listState, page, onLoadMore)

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            page.isLoading && page.items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            page.error != null && page.items.isEmpty() -> {
                SearchErrorState(error = page.error, onRetry = if (page.failedCursor != null) onLoadMore else onRefresh)
            }
            page.items.isEmpty() && page.isFetched && !page.hasMore -> {
                SearchEmptyState(query = query, hasFilters = false)
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(page.items, key = { it.did }) { profile ->
                        PersonRowItem(
                            profile = profile,
                            onClick = { onAuthorClick(profile.did) },
                            onFollowClick = { onFollowClick(profile) },
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }

                    searchPageFooter(page, onLoadMore, onRefresh)
                }
            }
        }
    }
}

@Composable
private fun PersonRowItem(
    profile: ProfileView,
    onClick: () -> Unit,
    onFollowClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.displayName ?: profile.handle,
            contentDescription = profile.displayName ?: profile.handle,
            size = 48.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.displayName ?: profile.handle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "@${profile.handle}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!profile.description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = profile.description,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (profile.isFollowing) {
            FilledTonalButton(
                onClick = onFollowClick,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text("Following")
            }
        } else {
            Button(
                onClick = onFollowClick,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text("Follow")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedResultsList(
    page: TabPage<FeedGenerator>,
    query: String,
    onFeedClick: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    SearchPageEffect(listState, page, onLoadMore)

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            page.isLoading && page.items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            page.error != null && page.items.isEmpty() -> {
                SearchErrorState(error = page.error, onRetry = if (page.failedCursor != null) onLoadMore else onRefresh)
            }
            page.items.isEmpty() && page.isFetched && !page.hasMore -> {
                SearchEmptyState(query = query, hasFilters = false)
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(page.items, key = { it.uri }) { feed ->
                        FeedRowItem(
                            feed = feed,
                            onClick = { onFeedClick(feed.uri) },
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }

                    searchPageFooter(page, onLoadMore, onRefresh)
                }
            }
        }
    }
}

@Composable
fun FeedRowItem(
    feed: FeedGenerator,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (!feed.avatarUrl.isNullOrBlank()) {
            AsyncImage(
                model = feed.avatarUrl,
                contentDescription = feed.displayName,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp)),
            )
        } else {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = feed.displayName.take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = feed.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "by @${feed.creator.handle}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Favorite,
                            contentDescription = null,
                            tint = LocalCatbirdSemanticColors.current.like,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "${feed.likeCount}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (!feed.description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = feed.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarterPackResultsList(
    page: TabPage<StarterPackItem>,
    query: String,
    onStarterPackClick: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    SearchPageEffect(listState, page, onLoadMore)

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            page.isLoading && page.items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            page.error != null && page.items.isEmpty() -> {
                SearchErrorState(error = page.error, onRetry = if (page.failedCursor != null) onLoadMore else onRefresh)
            }
            page.items.isEmpty() && page.isFetched && !page.hasMore -> {
                SearchEmptyState(query = query, hasFilters = false)
            }
            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(page.items, key = { it.uri }) { pack ->
                        StarterPackCard(
                            pack = pack,
                            onClick = { onStarterPackClick(pack.uri) },
                        )
                    }

                    searchPageFooter(page, onLoadMore, onRefresh)
                }
            }
        }
    }
}

@Composable
fun SearchEmptyState(
    query: String,
    hasFilters: Boolean,
    modifier: Modifier = Modifier,
) {
    CatbirdEmptyState(
        title =
            if (hasFilters) {
                "No results found for “$query” with advanced search filters applied."
            } else if (query.isNotBlank()) {
                "No results found for “$query”."
            } else {
                "No results found."
            },
        message = "Try a different search term or remove some filters.",
        modifier = modifier.fillMaxSize(),
    )
}

@Composable
fun SearchErrorState(
    error: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CatbirdErrorState(
        title = "An error occurred while searching.",
        message = error,
        onRetry = onRetry,
        retryLabel = "Retry",
        modifier = modifier.fillMaxSize(),
    )
}

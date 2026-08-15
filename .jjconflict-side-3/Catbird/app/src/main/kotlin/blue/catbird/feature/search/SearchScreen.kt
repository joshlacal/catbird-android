package blue.catbird.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import blue.catbird.theme.accentTextColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFeedClick: (String) -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var searchActive by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val hasContent = when (uiState.selectedTab) {
        SearchTab.TOP, SearchTab.POSTS -> uiState.posts.isNotEmpty()
        SearchTab.PEOPLE -> uiState.people.isNotEmpty()
        SearchTab.FEEDS -> uiState.feeds.isNotEmpty()
    }

    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null && hasContent) {
            snackbarHostState.showSnackbar(
                message = error,
                duration = SnackbarDuration.Short,
            )
        }
    }

    // Infinite scroll
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { lastIndex ->
                if (lastIndex != null && lastIndex >= listState.layoutInfo.totalItemsCount - 3) {
                    viewModel.loadMore()
                }
            }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
        // M3 SearchBar — pill when inactive, full-width when expanded
        SearchBar(
            inputField = {
                SearchBarDefaults.InputField(
                    query = uiState.query,
                    onQueryChange = viewModel::updateQuery,
                    onSearch = { searchActive = false },
                    expanded = searchActive,
                    onExpandedChange = { searchActive = it },
                    placeholder = { Text("Search Bluesky") },
                    leadingIcon = {
                        if (searchActive) {
                            IconButton(onClick = {
                                searchActive = false
                                viewModel.updateQuery("")
                            }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        } else {
                            Icon(Icons.Default.Search, contentDescription = null)
                        }
                    },
                )
            },
            expanded = searchActive,
            onExpandedChange = { searchActive = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (searchActive) 0.dp else 16.dp),
        ) {
            // Suggestions inside the expanded search overlay (typeahead)
            if (uiState.query.length < 2) {
                // Show trending as quick-tap items inside search overlay
                uiState.trendingTopics.take(5).forEach { trend ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.searchTrend(trend.topic)
                                searchActive = false
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Default.TrendingUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                trend.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                            )
                            Text(
                                "${formatPostCount(trend.postCount)} posts",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Discovery content when no query
        if (uiState.query.length < 2) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                // Trending section
                if (uiState.trendingTopics.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "Trending",
                            icon = Icons.Default.TrendingUp,
                        )
                    }
                    items(
                        uiState.trendingTopics,
                        key = { it.topic },
                        contentType = { "trend" },
                    ) { trend ->
                        TrendingRow(
                            trend = trend,
                            onClick = { viewModel.searchTrend(trend.topic) },
                        )
                    }
                }

                // Suggested follows
                if (uiState.suggestions.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "Suggested Follows",
                            icon = Icons.Default.People,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(
                                uiState.suggestions.take(10),
                                key = { it.did },
                                contentType = { "suggestion" },
                            ) { profile ->
                                SuggestionCard(
                                    profile = profile,
                                    onClick = { onAuthorClick(profile.did) },
                                )
                            }
                        }
                    }
                }

                // Suggested feeds
                if (uiState.suggestedFeeds.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "Discover Feeds",
                            icon = Icons.Default.RssFeed,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(
                        uiState.suggestedFeeds,
                        key = { it.uri },
                        contentType = { "feed" },
                    ) { feed ->
                        FeedRow(feed = feed, onClick = { onFeedClick(feed.uri) })
                    }
                }
            }
            return
        }

        // Tabs for search results
        val tabs = SearchTab.entries
        val selectedIndex = tabs.indexOf(uiState.selectedTab)
        TabRow(selectedTabIndex = selectedIndex) {
            tabs.forEach { tab ->
                Tab(
                    selected = tab == uiState.selectedTab,
                    onClick = { viewModel.selectTab(tab) },
                    text = {
                        Text(
                            when (tab) {
                                SearchTab.TOP -> "Top"
                                SearchTab.POSTS -> "Posts"
                                SearchTab.PEOPLE -> "People"
                                SearchTab.FEEDS -> "Feeds"
                            },
                        )
                    },
                )
            }
        }

        // Results
        if (uiState.isSearching) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (uiState.error != null && !hasContent) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = uiState.error ?: "Something went wrong",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = { viewModel.updateQuery(uiState.query) }) {
                    Text("Retry")
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
                when (uiState.selectedTab) {
                    SearchTab.TOP, SearchTab.POSTS -> {
                        items(
                            uiState.posts,
                            key = { it.uri },
                            contentType = { "post" },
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
                                )
                            }
                            val handlePostClick = remember(post.uri) { { onPostClick(post.uri) } }
                            val handleAuthorClick = remember(post.author.did) { { onAuthorClick(post.author.did) } }
                            PostCard(
                                post = cardData,
                                onPostClick = handlePostClick,
                                onAuthorClick = handleAuthorClick,
                            )
                        }
                    }
                    SearchTab.PEOPLE -> {
                        items(
                            uiState.people,
                            key = { it.did },
                            contentType = { "profile" },
                        ) { profile ->
                            PersonRow(
                                profile = profile,
                                onClick = { onAuthorClick(profile.did) },
                            )
                        }
                    }
                    SearchTab.FEEDS -> {
                        items(
                            uiState.feeds,
                            key = { it.uri },
                            contentType = { "feed" },
                        ) { feed ->
                            FeedRow(feed = feed, onClick = { onFeedClick(feed.uri) })
                        }
                    }
                }

                if (uiState.isLoadingMore) {
                    item {
                        Box(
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
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
        )
    }
}

// ── Discovery composables ───────────────────────────────────────────────

/// Compact section header modeled on iOS DiscoveryView: accent-tinted leading
/// icon + titleMedium title, 16dp horizontal padding.
@Composable
private fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun TrendingRow(
    trend: TrendingTopic,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Icons.Default.TrendingUp,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                trend.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${formatPostCount(trend.postCount)} posts",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                trend.category?.let { cat ->
                    Text(
                        cat,
                        style = MaterialTheme.typography.labelMedium,
                        color = accentTextColor(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(
    profile: ProfileView,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .width(140.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AvatarImage(
                avatarUrl = profile.avatarUrl,
                displayName = profile.displayName ?: profile.handle,
                size = 56.dp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                profile.displayName ?: profile.handle,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "@${profile.handle}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ── Result row composables ──────────────────────────────────────────────

@Composable
private fun PersonRow(
    profile: ProfileView,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.displayName ?: profile.handle,
            size = 48.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                profile.displayName ?: profile.handle,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
            Text(
                "@${profile.handle}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            profile.description?.let { bio ->
                Text(
                    bio,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun FeedRow(
    feed: FeedGenerator,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = feed.avatarUrl,
            displayName = feed.displayName,
            size = 48.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                feed.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
            feed.description?.let { desc ->
                Text(
                    desc,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                "by @${feed.creator.handle}  ·  ${formatPostCount(feed.likeCount)} likes",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ── Helpers ─────────────────────────────────────────────────────────────

private fun formatPostCount(count: Int): String = when {
    count >= 1_000_000 -> "${count / 1_000_000}.${(count % 1_000_000) / 100_000}M"
    count >= 1_000 -> "${count / 1_000}.${(count % 1_000) / 100}K"
    else -> count.toString()
}

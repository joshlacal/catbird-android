package blue.catbird.feature.feeds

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.titleMediumEmphasizedStyle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdInlineErrorBanner
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedDiscoveryScreen(
    onBack: () -> Unit,
    onFeedClick: (String) -> Unit = {},
    onEditFeedsClick: () -> Unit = {},
    onOpenCommunities: () -> Unit,
    viewModel: FeedDiscoveryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(listState) {
        snapshotFlow {
            val totalItems = listState.layoutInfo.totalItemsCount
            val lastVisible =
                listState.layoutInfo.visibleItemsInfo
                    .lastOrNull()
                    ?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 3
        }.collect { shouldLoadMore ->
            if (shouldLoadMore && !uiState.isLoadingMore && uiState.cursor != null) {
                viewModel.loadMorePopular()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.feed_feeds),
                        style = expressiveTopAppBarTitleStyle(),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onEditFeedsClick) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit saved feeds")
                    }
                },
            )
        },
    ) { padding ->
        CatbirdPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            isInitialLoading = uiState.isLoading && uiState.popularFeeds.isEmpty(),
            onRefresh = { viewModel.loadPopularFeeds(isRefresh = true) },
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
                // Search bar
                item(key = "search-bar") {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = { viewModel.onSearchQueryChanged(it) },
                        placeholder = { Text(stringResource(R.string.feed_search_feeds)) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotBlank()) {
                                IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                                    Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        shape = CircleShape,
                        colors =
                            OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent,
                            ),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                if (uiState.searchQuery.isNotBlank()) {
                    // Search results state
                    val searchError = uiState.searchError
                    if (uiState.isSearching) {
                        item(key = "search-loading") {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (searchError != null) {
                        item(key = "search-error") {
                            CatbirdErrorState(
                                error = searchError,
                                onRetry = { viewModel.retrySearch() },
                            )
                        }
                    } else if (uiState.searchResults.isEmpty()) {
                        item(key = "search-empty") {
                            CatbirdEmptyState(
                                title = "No feeds found",
                                message = "No results found for \"${uiState.searchQuery}\". Try a different search term.",
                                icon = Icons.Default.Search,
                            )
                        }
                    } else {
                        items(
                            items = uiState.searchResults,
                            key = { "search-${it.uri.value}" },
                        ) { generator ->
                            FeedGeneratorRow(
                                generator = generator,
                                onClick = { onFeedClick(generator.uri.value) },
                                onSaveClick = { viewModel.pinOrSaveFeed(generator.uri.value) },
                            )
                        }
                    }
                } else {
                    item(key = "browse-communities") {
                        OutlinedButton(
                            onClick = onOpenCommunities,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.communities_browse)) }
                    }
                    // "My Feeds" section
                    if (uiState.myFeeds.isNotEmpty()) {
                        item(key = "header-my-feeds") {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.feed_my_feeds),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                TextButton(onClick = onEditFeedsClick) {
                                    Text(stringResource(R.string.common_edit))
                                }
                            }
                        }

                        item(key = "my-feeds-row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(bottom = 16.dp),
                            ) {
                                items(
                                    items = uiState.myFeeds,
                                    key = { "my-feed-${it.savedFeed?.id ?: it.uri}" },
                                ) { feed ->
                                    MyFeedChip(
                                        feed = feed,
                                        onClick = {
                                            if (feed.uri.isNotBlank()) {
                                                onFeedClick(feed.uri)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // "Discover New Feeds" section
                    item(key = "header-discover") {
                        Text(
                            text = stringResource(R.string.feed_discover_new_feeds),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        )
                    }

                    val popularError = uiState.error
                    if (popularError != null && uiState.popularFeeds.isEmpty()) {
                        item(key = "popular-error") {
                            CatbirdErrorState(
                                error = popularError,
                                onRetry = { viewModel.loadPopularFeeds() },
                            )
                        }
                    } else {
                        if (popularError != null) {
                            item(key = "popular-error-banner") {
                                CatbirdInlineErrorBanner(
                                    error = popularError,
                                    onRetry = { viewModel.loadPopularFeeds() },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                )
                            }
                        }

                        if (uiState.isLoading && uiState.popularFeeds.isEmpty()) {
                            item(key = "popular-loading") {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(32.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator()
                                }
                            }
                        } else if (!uiState.isLoading && !uiState.isRefreshing && uiState.popularFeeds.isEmpty()) {
                            item(key = "popular-empty") {
                                CatbirdEmptyState(
                                    title = "No feeds available",
                                    message = "Pull to refresh or search above to find custom feeds.",
                                    actionLabel = "Refresh",
                                    onAction = { viewModel.loadPopularFeeds() },
                                    companionSlot = {
                                        CatbirdBirdCompanion(
                                            size = 64.dp,
                                            role = BirdRole.COMPANION,
                                            mood = BirdMood.CURIOUS,
                                        )
                                    },
                                )
                            }
                        } else {
                            items(
                                items = uiState.popularFeeds,
                                key = { "popular-${it.uri.value}" },
                            ) { generator ->
                                FeedGeneratorRow(
                                    generator = generator,
                                    onClick = { onFeedClick(generator.uri.value) },
                                    onSaveClick = { viewModel.pinOrSaveFeed(generator.uri.value) },
                                )
                            }
                        }
                    }

                    if (uiState.isLoadingMore) {
                        item(key = "loading-more") {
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

@Composable
private fun MyFeedChip(
    feed: FeedSourceInfo,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier =
            Modifier
                .clip(CircleShape)
                .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarImage(
                avatarUrl = feed.avatarUrl,
                displayName = feed.displayName,
                contentDescription = feed.displayName,
                size = 24.dp,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = feed.displayName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun FeedGeneratorRow(
    generator: AppBskyFeedDefsGeneratorView,
    onClick: () -> Unit,
    onSaveClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 5.dp)
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            AvatarImage(
                avatarUrl = generator.avatar?.toString(),
                displayName = generator.displayName,
                contentDescription = generator.displayName,
                size = 48.dp,
            )

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = generator.displayName,
                            style = titleMediumEmphasizedStyle(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.feed_by, generator.creator.handle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Surface(
                        onClick = onSaveClick,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Save feed",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                generator.description?.let { desc ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.feed_likes, generator.likeCount ?: 0),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

package blue.catbird.feature.search.explore

import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.domain.model.TrendingTopic
import blue.catbird.feature.search.FeedRowItem
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.StarterPackCard
import blue.catbird.ui.components.StarterPackCardSkeleton
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreContent(
    uiState: ExploreUiState,
    onRefresh: () -> Unit,
    onTopicClick: (TrendingTopic) -> Unit,
    onHideTrending: () -> Unit,
    onSearchFeedsClick: () -> Unit,
    onFeedClick: (String) -> Unit,
    onExpandFeeds: () -> Unit,
    onSearchUsersClick: () -> Unit,
    onSelectInterest: (String?) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFollowClick: (ProfileView) -> Unit,
    onStarterPackClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 32.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            // 1. Trending Topics Module
            if (!uiState.trendingHidden) {
                item {
                    TrendingTopicsModule(
                        state = uiState.trending,
                        onTopicClick = onTopicClick,
                        onHideTrending = onHideTrending,
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                }
            }

            // 2. Discover Feeds Module
            item {
                SuggestedFeedsModule(
                    state = uiState.suggestedFeeds,
                    expanded = uiState.feedsExpanded,
                    onSearchFeedsClick = onSearchFeedsClick,
                    onFeedClick = onFeedClick,
                    onExpandFeeds = onExpandFeeds,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            }

            // 3. Suggested Accounts Module
            item {
                SuggestedAccountsModule(
                    state = uiState.suggestedUsers,
                    interests = uiState.interests,
                    selectedInterest = uiState.selectedInterest,
                    onSelectInterest = onSelectInterest,
                    onSearchUsersClick = onSearchUsersClick,
                    onAuthorClick = onAuthorClick,
                    onFollowClick = onFollowClick,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            }

            // 4. Starter Packs Module
            item {
                SuggestedStarterPacksModule(
                    state = uiState.starterPacks,
                    onStarterPackClick = onStarterPackClick,
                )
            }
        }
    }
}

@Composable
private fun TrendingTopicsModule(
    state: ModuleState<List<TrendingTopic>>,
    onTopicClick: (TrendingTopic) -> Unit,
    onHideTrending: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showHideDialog by remember { mutableStateOf(false) }

    if (showHideDialog) {
        AlertDialog(
            onDismissRequest = { showHideDialog = false },
            title = { Text("Hide trending topics?") },
            text = { Text("You can enable trending topics again anytime in Settings.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showHideDialog = false
                        onHideTrending()
                    },
                ) {
                    Text("Hide")
                }
            },
            dismissButton = {
                TextButton(onClick = { showHideDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Trending on Bluesky",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Trending options")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Hide trending topics") },
                        onClick = {
                            menuExpanded = false
                            showHideDialog = true
                        },
                    )
                }
            }
        }

        when (state) {
            is ModuleState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
            is ModuleState.Error -> {
                ExploreErrorCard(
                    message = state.message,
                    detail = state.detail,
                )
            }
            is ModuleState.Loaded -> {
                val trends = state.value
                if (trends.isEmpty()) {
                    Text(
                        text = "No trending topics right now.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                } else {
                    trends.forEachIndexed { index, topic ->
                        TrendingRow(
                            rank = index + 1,
                            topic = topic,
                            onClick = { onTopicClick(topic) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrendingRow(
    rank: Int,
    topic: TrendingTopic,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$rank",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(28.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = topic.displayName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!topic.description.isNullOrBlank()) {
                Text(
                    text = topic.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                if (topic.actorAvatarUrls.isNotEmpty()) {
                    Box {
                        topic.actorAvatarUrls.take(3).forEachIndexed { i, avatarUrl ->
                            AsyncImage(
                                model = avatarUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .offset(x = (i * 12).dp)
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.surface,
                                        shape = CircleShape,
                                    ),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width((topic.actorAvatarUrls.take(3).size * 12).dp))
                }
                Text(
                    text = "${topic.postCount} posts",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SuggestedFeedsModule(
    state: ModuleState<List<FeedGenerator>>,
    expanded: Boolean,
    onSearchFeedsClick: () -> Unit,
    onFeedClick: (String) -> Unit,
    onExpandFeeds: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Discover Feeds",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            IconButton(onClick = onSearchFeedsClick) {
                Icon(Icons.Default.Search, contentDescription = "Search feeds")
            }
        }

        when (state) {
            is ModuleState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
            is ModuleState.Error -> {
                ExploreErrorCard(
                    message = state.message,
                    detail = state.detail,
                )
            }
            is ModuleState.Loaded -> {
                val feeds = state.value
                val visibleFeeds = if (expanded) feeds else feeds.take(6)

                visibleFeeds.forEach { feed ->
                    FeedRowItem(
                        feed = feed,
                        onClick = { onFeedClick(feed.uri) },
                    )
                    HorizontalDivider()
                }

                if (!expanded && feeds.size > 6) {
                    TextButton(
                        onClick = onExpandFeeds,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                    ) {
                        Text("Load more suggested feeds")
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestedAccountsModule(
    state: ModuleState<List<ProfileView>>,
    interests: List<String>,
    selectedInterest: String?,
    onSelectInterest: (String?) -> Unit,
    onSearchUsersClick: () -> Unit,
    onAuthorClick: (String) -> Unit,
    onFollowClick: (ProfileView) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Suggested Accounts",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            IconButton(onClick = onSearchUsersClick) {
                Icon(Icons.Default.Search, contentDescription = "Search users")
            }
        }

        // Interest tags row
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        ) {
            item {
                FilterChip(
                    selected = selectedInterest == null,
                    onClick = { onSelectInterest(null) },
                    label = { Text("For You") },
                )
            }
            items(interests) { interest ->
                FilterChip(
                    selected = selectedInterest == interest,
                    onClick = { onSelectInterest(interest) },
                    label = { Text(interest.replaceFirstChar { it.uppercase() }) },
                )
            }
        }

        when (state) {
            is ModuleState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
            is ModuleState.Error -> {
                ExploreErrorCard(
                    message = state.message,
                    detail = state.detail,
                )
            }
            is ModuleState.Loaded -> {
                val users = state.value
                if (users.isEmpty()) {
                    Text(
                        text = if (selectedInterest != null) "No results for \"$selectedInterest\"." else "No suggested accounts found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                } else {
                    users.forEach { user ->
                        ExploreUserRow(
                            profile = user,
                            onClick = { onAuthorClick(user.did) },
                            onFollowClick = { onFollowClick(user) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreUserRow(
    profile: ProfileView,
    onClick: () -> Unit,
    onFollowClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            contentDescription = profile.displayName ?: profile.handle,
            size = 44.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.displayName ?: profile.handle,
                style = MaterialTheme.typography.titleSmall,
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
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (profile.isFollowing) {
            OutlinedButton(onClick = onFollowClick) {
                Text("Following")
            }
        } else {
            Button(onClick = onFollowClick) {
                Text("Follow")
            }
        }
    }
}

@Composable
private fun SuggestedStarterPacksModule(
    state: ModuleState<List<StarterPackItem>>,
    onStarterPackClick: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = "Suggested Starter Packs",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(vertical = 8.dp),
        )

        when (state) {
            is ModuleState.Loading -> {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(3) {
                        StarterPackCardSkeleton()
                    }
                }
            }
            is ModuleState.Error -> {
                // Section removed on error / empty per spec §1.9
            }
            is ModuleState.Loaded -> {
                val packs = state.value
                if (packs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        packs.forEach { pack ->
                            StarterPackCard(
                                pack = pack,
                                onClick = { onStarterPackClick(pack.uri) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreErrorCard(
    message: String,
    detail: String?,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (!detail.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                )
            }
        }
    }
}

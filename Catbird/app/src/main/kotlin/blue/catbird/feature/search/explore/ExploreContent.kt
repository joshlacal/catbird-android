package blue.catbird.feature.search.explore

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.domain.model.TrendingTopic
import blue.catbird.domain.search.SavedSearch
import blue.catbird.feature.search.FeedRowItem
import blue.catbird.feature.search.SavedSearchesSection
import blue.catbird.feature.video.VideoFeedUiState
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.accentTextColor
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.StarterPackCard
import blue.catbird.ui.components.StarterPackCardSkeleton
import coil3.compose.AsyncImage
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreContent(
    videos: VideoFeedUiState?,
    onVideoClick: (String?) -> Unit,
    onRetryVideos: () -> Unit,
    uiState: ExploreUiState,
    savedSearches: List<SavedSearch>,
    onSavedSearchClick: (SavedSearch) -> Unit,
    onSavedSearchRemove: (SavedSearch) -> Unit,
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
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (savedSearches.isNotEmpty()) {
                item(key = "saved-searches") {
                    SavedSearchesSection(savedSearches, onSavedSearchClick, onSavedSearchRemove)
                }
            }
            // 1. Trending Topics Module
            if (!uiState.trendingHidden) {
                item {
                    TrendingTopicsModule(
                        state = uiState.trending,
                        onTopicClick = onTopicClick,
                        onHideTrending = onHideTrending,
                    )
                }
            }

            if (videos != null) {
                item(key = "trending-videos") {
                    TrendingVideos(videos, onVideoClick, onRetryVideos)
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
            title = { Text(stringResource(R.string.search_hide_trending_topics)) },
            text = { Text(stringResource(R.string.search_you_can_enable_trending_topics_again)) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        showHideDialog = false
                        onHideTrending()
                    },
                ) {
                    Text(stringResource(R.string.search_hide))
                }
            },
            dismissButton = {
                TextButton(onClick = { showHideDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.search_trending_on_bluesky),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Trending options")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = RoundedCornerShape(18.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.search_hide_trending_topics_2)) },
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
                    modifier =
                        Modifier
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
                        text = stringResource(R.string.search_no_trending_topics_right_now),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                } else {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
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
}

@Composable
private fun TrendingRow(
    rank: Int,
    topic: TrendingTopic,
    onClick: () -> Unit,
) {
    val isHot = topic.status?.equals("hot", ignoreCase = true) == true || rank <= 2
    val displayLocale = LocalConfiguration.current.locales[0]
    val categoryLabel =
        topic.category
            ?.replace("-", " ")
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(displayLocale) else it.toString() }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Expressive rank badge
            Box(
                modifier =
                    Modifier
                        .padding(top = 2.dp)
                        .size(30.dp)
                        .background(
                            color =
                                if (rank <= 3) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                            shape = RoundedCornerShape(10.dp),
                        ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "$rank",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color =
                        if (rank <= 3) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                // Category + HOT pill header row
                if (!categoryLabel.isNullOrBlank() || isHot) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 3.dp),
                    ) {
                        if (!categoryLabel.isNullOrBlank()) {
                            Text(
                                text = categoryLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = accentTextColor(),
                            )
                        }
                        if (isHot) {
                            val hotBadgeColor = LocalCatbirdSemanticColors.current.hotBadge
                            Surface(
                                shape = CircleShape,
                                color = hotBadgeColor.copy(alpha = 0.14f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.LocalFireDepartment,
                                        contentDescription = null,
                                        tint = hotBadgeColor,
                                        modifier = Modifier.size(11.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.search_hot),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = hotBadgeColor,
                                    )
                                }
                            }
                        }
                    }
                }

                Text(
                    text = topic.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!topic.description.isNullOrBlank()) {
                    Text(
                        text = topic.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    if (topic.actorAvatarUrls.isNotEmpty()) {
                        Box {
                            topic.actorAvatarUrls.take(3).forEachIndexed { i, avatarUrl ->
                                AsyncImage(
                                    model = avatarUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier =
                                        Modifier
                                            .offset(x = (i * 12).dp)
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .border(
                                                width = 1.5.dp,
                                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                shape = CircleShape,
                                            ),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(((topic.actorAvatarUrls.take(3).size - 1) * 12 + 4).dp))
                    }
                    if (topic.postCount > 0) {
                        Text(
                            text = stringResource(R.string.search_posts, formatTrendPostCount(topic.postCount)),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Icon(
                imageVector = Icons.Default.NorthEast,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier =
                    Modifier
                        .padding(top = 4.dp)
                        .size(16.dp),
            )
        }
    }
}

private fun formatTrendPostCount(count: Int): String =
    when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0).replace(".0M", "M")
        count >= 10_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0).replace(".0K", "K")
        count >= 1_000 -> String.format(Locale.US, "%,d", count)
        else -> count.toString()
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
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.search_discover_feeds),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            FilledTonalIconButton(
                onClick = onSearchFeedsClick,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = "Search feeds",
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        when (state) {
            is ModuleState.Loading -> {
                Box(
                    modifier =
                        Modifier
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

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column {
                        visibleFeeds.forEachIndexed { index, feed ->
                            FeedRowItem(
                                feed = feed,
                                onClick = { onFeedClick(feed.uri) },
                            )
                            if (index < visibleFeeds.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                )
                            }
                        }
                    }
                }

                if (!expanded && feeds.size > 6) {
                    FilledTonalButton(
                        onClick = onExpandFeeds,
                        shape = CircleShape,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.search_load_more_suggested_feeds))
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
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.search_suggested_accounts),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            FilledTonalIconButton(
                onClick = onSearchUsersClick,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = "Search users",
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Expressive tonal interest pills row
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        ) {
            item {
                InterestPill(
                    label = "For You",
                    selected = selectedInterest == null,
                    onClick = { onSelectInterest(null) },
                )
            }
            items(interests) { interest ->
                InterestPill(
                    label = interest.replaceFirstChar { it.uppercase() },
                    selected = selectedInterest == interest,
                    onClick = { onSelectInterest(interest) },
                )
            }
        }

        when (state) {
            is ModuleState.Loading -> {
                Box(
                    modifier =
                        Modifier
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
                        text =
                            if (selectedInterest !=
                                null
                            ) {
                                stringResource(R.string.search_no_results_for, selectedInterest)
                            } else {
                                stringResource(R.string.search_no_suggested_accounts_found)
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                    ) {
                        Column {
                            users.forEachIndexed { index, user ->
                                ExploreUserRow(
                                    profile = user,
                                    onClick = { onAuthorClick(user.did) },
                                    onFollowClick = { onFollowClick(user) },
                                )
                                if (index < users.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InterestPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bgColor by animateColorAsState(
        targetValue =
            if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "interest_pill_bg",
    )
    val contentColor by animateColorAsState(
        targetValue =
            if (selected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "interest_pill_fg",
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bgColor,
        contentColor = contentColor,
        modifier = Modifier.semantics { this.selected = selected },
    ) {
        Box(
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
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
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.displayName?.ifBlank { null } ?: profile.handle,
            contentDescription = profile.displayName ?: profile.handle,
            size = 44.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.displayName ?: profile.handle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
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
            FilledTonalButton(
                onClick = onFollowClick,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = CircleShape,
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
            ) {
                Text(stringResource(R.string.common_following), style = MaterialTheme.typography.labelLarge)
            }
        } else {
            Button(
                onClick = onFollowClick,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.common_follow), style = MaterialTheme.typography.labelLarge)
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
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
    ) {
        Text(
            text = stringResource(R.string.search_suggested_starter_packs),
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
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
            ),
        modifier =
            Modifier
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

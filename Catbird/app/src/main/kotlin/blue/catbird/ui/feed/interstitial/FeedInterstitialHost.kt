package blue.catbird.ui.feed.interstitial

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.feed.FeedConstants
import blue.catbird.domain.feed.InterstitialKind
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.TrendingTopic
import blue.catbird.navigation.Routes
import blue.catbird.ui.components.AvatarImage
import coil3.compose.AsyncImage

@Composable
fun FeedInterstitialHost(
    kind: InterstitialKind,
    onNewPost: () -> Unit,
    onAuthorClick: (String) -> Unit,
    onNavigateToRoute: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FeedInterstitialViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    when (kind) {
        InterstitialKind.PROGRESS_GUIDE -> {
            if (uiState.followProgress.isVisible) {
                FollowProgressCard(
                    state = uiState.followProgress,
                    onFindPeopleClick = { onNavigateToRoute(Routes.search(tab = "people")) },
                    onDismiss = viewModel::dismissProgressGuide,
                    modifier = modifier,
                )
            }
        }

        InterstitialKind.COMPOSER_PROMPT -> {
            ComposerPromptCard(
                onClick = onNewPost,
                modifier = modifier,
            )
        }

        InterstitialKind.TRENDING_TOPICS -> {
            if (!uiState.trendingTopicsDisabled) {
                LaunchedEffect(Unit) {
                    viewModel.ensureTrendsLoaded()
                }
                if (uiState.trends.isNotEmpty()) {
                    TrendingTopicsInterstitial(
                        topics = uiState.trends,
                        onTopicClick = { topic -> onNavigateToRoute(Routes.topic(topic.topic)) },
                        modifier = modifier,
                    )
                }
            }
        }

        InterstitialKind.SUGGESTED_FOLLOWS -> {
            LaunchedEffect(Unit) {
                viewModel.ensureSuggestedFollowsLoaded()
            }
            if (uiState.suggestedFollows.isNotEmpty()) {
                SuggestedFollowsInterstitial(
                    profiles = uiState.suggestedFollows,
                    followedDids = uiState.followedDids,
                    inFlightFollowDids = uiState.inFlightFollowDids,
                    onProfileClick = { profile -> onAuthorClick(profile.did) },
                    onToggleFollow = viewModel::toggleFollowSuggestedUser,
                    modifier = modifier,
                )
            }
        }

        InterstitialKind.TRENDING_VIDEOS -> {
            if (!uiState.trendingVideosDisabled) {
                LaunchedEffect(Unit) {
                    viewModel.ensureTrendingVideosLoaded()
                }
                if (uiState.trendingVideos.isNotEmpty()) {
                    TrendingVideosInterstitial(
                        videos = uiState.trendingVideos,
                        onOpenVideo = { startPostUri ->
                            onNavigateToRoute(
                                Routes.videoFeed(
                                    feedUri = FeedConstants.THE_VIDS_FEED_URI,
                                    startPostUri = startPostUri,
                                ),
                            )
                        },
                        modifier = modifier,
                    )
                }
            }
        }

        InterstitialKind.AGE_ASSURANCE -> Unit
    }
}

@Composable
private fun ComposerPromptCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClickLabel = "Create a new post", onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(32.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = stringResource(R.string.feed_interstitial_whats_on_your_mind),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TrendingTopicsInterstitial(
    topics: List<TrendingTopic>,
    onTopicClick: (TrendingTopic) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(R.string.composer_trending),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(topics, key = { it.link.ifBlank { it.topic } }) { topic ->
                SuggestionChip(
                    onClick = { onTopicClick(topic) },
                    label = {
                        Text(
                            text = topic.displayName.ifBlank { topic.topic },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    shape = CircleShape,
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }
}

@Composable
private fun SuggestedFollowsInterstitial(
    profiles: List<ProfileView>,
    followedDids: Set<String>,
    inFlightFollowDids: Set<String>,
    onProfileClick: (ProfileView) -> Unit,
    onToggleFollow: (ProfileView) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.feed_interstitial_suggested_for_you),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(profiles, key = { it.did }) { profile ->
                val isFollowing = profile.did in followedDids
                val isBusy = profile.did in inFlightFollowDids
                SuggestedFollowCard(
                    profile = profile,
                    isFollowing = isFollowing,
                    isBusy = isBusy,
                    onClick = { onProfileClick(profile) },
                    onToggleFollow = { onToggleFollow(profile) },
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }
}

@Composable
private fun SuggestedFollowCard(
    profile: ProfileView,
    isFollowing: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onToggleFollow: () -> Unit,
) {
    Card(
        modifier =
            Modifier
                .width(164.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AvatarImage(
                avatarUrl = profile.avatarUrl,
                contentDescription = profile.displayName ?: profile.handle,
                size = 48.dp,
            )
            Text(
                text = profile.displayName?.takeIf { it.isNotBlank() } ?: profile.handle,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "@${profile.handle}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            if (isFollowing) {
                OutlinedButton(
                    onClick = onToggleFollow,
                    enabled = !isBusy,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.common_following), maxLines = 1)
                }
            } else {
                Button(
                    onClick = onToggleFollow,
                    enabled = !isBusy,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.common_follow), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun TrendingVideosInterstitial(
    videos: List<InterstitialVideoPreview>,
    onOpenVideo: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = "Open trending videos") { onOpenVideo(null) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier =
                    Modifier
                        .size(28.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        .padding(4.dp),
            )
            Text(
                text = stringResource(R.string.search_trending_videos),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(videos, key = { it.postUri }) { video ->
                Column(
                    modifier =
                        Modifier
                            .width(124.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(role = Role.Button, onClickLabel = "Open video") {
                                onOpenVideo(video.postUri)
                            },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(164.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        AsyncImage(
                            model = video.thumbnailUrl,
                            contentDescription = video.altText,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Icon(
                            imageVector = if (video.covered) Icons.Filled.VisibilityOff else Icons.Filled.PlayArrow,
                            contentDescription = if (video.covered) "Content warning" else null,
                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier =
                                Modifier
                                    .size(36.dp)
                                    .background(MaterialTheme.colorScheme.inverseSurface, CircleShape)
                                    .padding(6.dp),
                        )
                    }
                    Text(
                        text = "@${video.authorHandle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }
}

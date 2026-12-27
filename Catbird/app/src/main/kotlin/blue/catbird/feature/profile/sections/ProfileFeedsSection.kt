package blue.catbird.feature.profile.sections

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.ui.components.CatbirdEmptyState

@Composable
fun ProfileFeedsSection(
    feeds: List<FeedGenerator>,
    isLoading: Boolean,
    isOwnProfile: Boolean,
    onFeedClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    ProfileCollectionSection(
        items = feeds,
        isLoading = isLoading,
        modifier = modifier,
        emptyState = { emptyModifier ->
            CatbirdEmptyState(
                title = if (isOwnProfile) "You have no feeds." else "This user has no feeds.",
                icon = Icons.Default.RssFeed,
                modifier = emptyModifier,
            )
        },
    ) { feed ->
        ProfileCollectionCard(
            title = feed.displayName,
            subtitle = "Feed by @${feed.creator.handle}",
            countLabel = "${feed.likeCount} likes",
            countIcon = Icons.Default.Favorite,
            fallbackIcon = Icons.Default.RssFeed,
            badgeContainerColor = MaterialTheme.colorScheme.primaryContainer,
            badgeIconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            avatarUrl = feed.avatarUrl,
            description = feed.description,
            onClick = { onFeedClick(feed.uri) },
        )
    }
}

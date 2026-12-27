package blue.catbird.feature.profile.sections

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import blue.catbird.domain.model.AppList
import blue.catbird.ui.components.CatbirdEmptyState

@Composable
fun ProfileListsSection(
    lists: List<AppList>,
    isLoading: Boolean,
    isOwnProfile: Boolean,
    onListClick: (String) -> Unit,
    onCreateListClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    ProfileCollectionSection(
        items = lists,
        isLoading = isLoading,
        modifier = modifier,
        emptyState = { emptyModifier ->
            CatbirdEmptyState(
                title = if (isOwnProfile) "You have no lists." else "This user has no lists.",
                actionLabel = if (isOwnProfile && onCreateListClick != null) "Create a List" else null,
                onAction = onCreateListClick,
                icon = Icons.AutoMirrored.Filled.List,
                modifier = emptyModifier,
            )
        },
    ) { list ->
        ProfileCollectionCard(
            title = list.name,
            subtitle = "${list.purpose.displayName} by @${list.creator.handle}",
            countLabel = "${list.memberCount} ${if (list.memberCount == 1) "item" else "items"}",
            fallbackIcon = Icons.AutoMirrored.Filled.List,
            badgeContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            badgeIconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            avatarUrl = list.avatarUrl,
            description = list.description,
            onClick = { onListClick(list.uri) },
        )
    }
}

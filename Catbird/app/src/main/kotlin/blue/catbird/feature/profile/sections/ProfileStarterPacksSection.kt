package blue.catbird.feature.profile.sections

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import blue.catbird.domain.model.StarterPackView

@Composable
fun ProfileStarterPacksSection(
    starterPacks: List<StarterPackView>,
    isLoading: Boolean,
    isOwnProfile: Boolean,
    onStarterPackClick: (StarterPackView) -> Unit,
    onCreateStarterPackClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    ProfileCollectionSection(
        items = starterPacks,
        isLoading = isLoading,
        modifier = modifier,
        emptyState = { emptyModifier ->
            ProfileEmptyState(
                message = if (isOwnProfile) "Starter Packs let you share your favorite feeds and people with your friends." else "No Starter Packs yet.",
                actionLabel = if (isOwnProfile && onCreateStarterPackClick != null) "Create a starter pack" else null,
                onAction = onCreateStarterPackClick,
                modifier = emptyModifier,
            )
        },
    ) { pack ->
        // Starter packs have no avatar or description; the badge is always shown.
        ProfileCollectionCard(
            title = pack.name,
            subtitle = "Starter pack by @${pack.creatorHandle}",
            countLabel = "${pack.listItemCount} ${if (pack.listItemCount == 1) "person" else "people"}",
            fallbackIcon = Icons.Default.AutoAwesome,
            badgeContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
            badgeIconTint = MaterialTheme.colorScheme.onTertiaryContainer,
            onClick = { onStarterPackClick(pack) },
        )
    }
}

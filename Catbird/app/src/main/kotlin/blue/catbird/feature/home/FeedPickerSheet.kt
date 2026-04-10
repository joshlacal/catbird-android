package blue.catbird.feature.home

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.SavedFeed
import blue.catbird.ui.components.AvatarImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedPickerSheet(
    savedFeeds: List<SavedFeed>,
    currentFeedUri: String?,
    onFeedSelected: (SavedFeed?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    val pinned = savedFeeds.filter { it.pinned }
    val unpinned = savedFeeds.filter { !it.pinned }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Text(
            "Feeds",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // "Following" timeline (always first)
            item {
                FeedPickerItem(
                    name = "Following",
                    isSelected = currentFeedUri == null,
                    onClick = { onFeedSelected(null) },
                )
            }

            // Pinned feeds
            items(pinned, key = { it.id }) { feed ->
                FeedPickerItem(
                    name = feed.displayName ?: feed.id,
                    avatarUrl = feed.avatarUrl,
                    isSelected = feed.value == currentFeedUri,
                    onClick = { onFeedSelected(feed) },
                )
            }

            // Divider
            if (unpinned.isNotEmpty()) {
                item(span = { GridItemSpan(2) }) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                }
            }

            // Saved (unpinned) feeds
            items(unpinned, key = { it.id }) { feed ->
                FeedPickerItem(
                    name = feed.displayName ?: feed.id,
                    avatarUrl = feed.avatarUrl,
                    isSelected = feed.value == currentFeedUri,
                    onClick = { onFeedSelected(feed) },
                )
            }
        }
    }
}

@Composable
private fun FeedPickerItem(
    name: String,
    avatarUrl: String? = null,
    isSelected: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val borderMod = if (isSelected) {
        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
        Modifier
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(borderMod)
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AvatarImage(avatarUrl = avatarUrl, displayName = name, size = 32.dp)
        Column {
            Text(
                name,
                style = if (isSelected) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                maxLines = 1,
            )
        }
    }
}

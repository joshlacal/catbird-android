package blue.catbird.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.SavedFeed
import blue.catbird.ui.components.AvatarImage

@Composable
fun FeedPickerDrawerContent(
    savedFeeds: List<SavedFeed>,
    currentFeedUri: String?,
    onFeedSelected: (SavedFeed?) -> Unit,
    onDiscoverFeeds: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val pinned = savedFeeds.filter { it.pinned }
    val unpinned = savedFeeds.filter { !it.pinned }

    Column(modifier.fillMaxHeight()) {
        Text(
            text = "Feeds",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp),
        )

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                FeedDrawerItem(
                    name = "Following",
                    selected = currentFeedUri == null,
                    onClick = { onFeedSelected(null) },
                )
            }

            items(pinned, key = { it.id }) { feed ->
                FeedDrawerItem(
                    name = feed.displayName ?: feed.id,
                    avatarUrl = feed.avatarUrl,
                    selected = feed.value == currentFeedUri,
                    onClick = { onFeedSelected(feed) },
                )
            }

            if (unpinned.isNotEmpty()) {
                item {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            items(unpinned, key = { it.id }) { feed ->
                FeedDrawerItem(
                    name = feed.displayName ?: feed.id,
                    avatarUrl = feed.avatarUrl,
                    selected = feed.value == currentFeedUri,
                    onClick = { onFeedSelected(feed) },
                )
            }

            item {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                FeedDrawerItem(
                    name = "Discover more feeds",
                    selected = false,
                    onClick = onDiscoverFeeds,
                )
            }
        }
    }
}

@Composable
private fun FeedDrawerItem(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    avatarUrl: String? = null,
) {
    NavigationDrawerItem(
        label = { Text(name, maxLines = 1) },
        selected = selected,
        onClick = onClick,
        icon = { AvatarImage(avatarUrl = avatarUrl, displayName = name, size = 24.dp) },
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}

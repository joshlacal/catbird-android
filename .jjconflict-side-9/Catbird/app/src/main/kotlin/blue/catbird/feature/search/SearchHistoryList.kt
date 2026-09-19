package blue.catbird.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.search.SearchFilters
import blue.catbird.ui.components.AvatarImage

@Composable
fun SearchHistoryList(
    terms: List<Pair<String, SearchFilters>>,
    profiles: List<ProfileView>,
    onTermClick: (Pair<String, SearchFilters>) -> Unit,
    onTermRemove: (Pair<String, SearchFilters>) -> Unit,
    onProfileClick: (ProfileView) -> Unit,
    onProfileRemove: (ProfileView) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        if (profiles.isNotEmpty()) {
            item {
                Text(
                    text = "Recent profiles",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                ) {
                    items(profiles.take(10), key = { it.did }) { profile ->
                        RecentProfileItem(
                            profile = profile,
                            onClick = { onProfileClick(profile) },
                            onRemove = { onProfileRemove(profile) },
                        )
                    }
                }
                HorizontalDivider()
            }
        }

        if (terms.isNotEmpty()) {
            item {
                Text(
                    text = "Recent searches",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(terms.take(5), key = { "${it.first}:${it.second.hashCode()}" }) { term ->
                RecentTermRow(
                    term = term,
                    onClick = { onTermClick(term) },
                    onRemove = { onTermRemove(term) },
                )
            }
        }
    }
}

@Composable
private fun RecentProfileItem(
    profile: ProfileView,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(64.dp)
            .clickable { onClick() },
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            AvatarImage(
                avatarUrl = profile.avatarUrl,
                contentDescription = profile.displayName ?: profile.handle,
                size = 52.dp,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .offset(x = 4.dp, y = (-4).dp)
                    .size(20.dp)
                    .clickable { onRemove() },
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove ${profile.handle}",
                    modifier = Modifier
                        .padding(2.dp)
                        .size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = profile.displayName ?: profile.handle,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RecentTermRow(
    term: Pair<String, SearchFilters>,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val (query, filters) = term
    val filterCount = filters.activeCount

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.History,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = query.ifEmpty { "Search" },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (filterCount > 0) {
            Badge(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Text("+$filterCount filters", modifier = Modifier.padding(horizontal = 4.dp))
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(24.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Remove $query",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

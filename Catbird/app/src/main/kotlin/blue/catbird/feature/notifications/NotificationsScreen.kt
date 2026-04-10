package blue.catbird.feature.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.NotificationGroup
import blue.catbird.domain.model.NotificationReason
import blue.catbird.ui.components.AvatarImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    onNotificationClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()

    // Infinite scroll
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { lastIndex ->
                if (lastIndex != null && lastIndex >= listState.layoutInfo.totalItemsCount - 3) {
                    viewModel.loadMore()
                }
            }
    }

    Scaffold(
        topBar = {
            LargeTopAppBar(
                title = { Text("Notifications", style = MaterialTheme.typography.headlineLarge) },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = uiState.isLoading && uiState.groups.isNotEmpty(),
            onRefresh = viewModel::refresh,
            modifier = Modifier.padding(padding),
        ) {
            if (uiState.isLoading && uiState.groups.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (uiState.groups.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No notifications yet",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(uiState.groups, key = { "${it.reason}:${it.subjectUri}:${it.indexedAt}" }) { group ->
                        NotificationRow(
                            group = group,
                            onClick = {
                                group.subjectUri?.let { onNotificationClick(it) }
                            },
                            onAuthorClick = { did -> onAuthorClick(did) },
                        )
                    }

                    if (uiState.isLoadingMore) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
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
private fun NotificationRow(
    group: NotificationGroup,
    onClick: () -> Unit,
    onAuthorClick: (String) -> Unit,
) {
    val unreadBg = if (!group.isRead) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.1f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(unreadBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Show first author's avatar
        val firstAuthor = group.authors.firstOrNull()
        AvatarImage(
            avatarUrl = firstAuthor?.avatarUrl,
            displayName = firstAuthor?.displayName ?: firstAuthor?.handle ?: "",
            size = 40.dp,
            onClick = { firstAuthor?.did?.let(onAuthorClick) },
        )

        Column(modifier = Modifier.weight(1f)) {
            // Author names
            val authorText = buildAuthorText(group)
            Text(
                authorText,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
            )

            // Reason description
            Text(
                reasonText(group.reason),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Subject text preview
            group.subjectText?.let { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

private fun buildAuthorText(group: NotificationGroup): String {
    val authors = group.authors
    return when {
        authors.isEmpty() -> ""
        authors.size == 1 -> authors[0].displayName ?: "@${authors[0].handle}"
        authors.size == 2 -> {
            val a = authors[0].displayName ?: "@${authors[0].handle}"
            val b = authors[1].displayName ?: "@${authors[1].handle}"
            "$a and $b"
        }
        else -> {
            val first = authors[0].displayName ?: "@${authors[0].handle}"
            "$first and ${authors.size - 1} others"
        }
    }
}

private fun reasonText(reason: NotificationReason): String = when (reason) {
    NotificationReason.LIKE -> "liked your post"
    NotificationReason.REPOST -> "reposted your post"
    NotificationReason.FOLLOW -> "followed you"
    NotificationReason.MENTION -> "mentioned you"
    NotificationReason.REPLY -> "replied to your post"
    NotificationReason.QUOTE -> "quoted your post"
    NotificationReason.STARTERPACK_JOINED -> "joined your starter pack"
}

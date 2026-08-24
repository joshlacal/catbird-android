package blue.catbird.feature.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.NotificationGroup
import blue.catbird.domain.model.NotificationReason
import blue.catbird.ui.components.AvatarImage
import blue.catbird.theme.expressiveTopAppBarTitleStyle

private val LikeColor = Color(0xFFE5484D)
private val RepostColor = Color(0xFF46A758)
private val FollowColor = Color(0xFF3B82F6)
private val ReplyColor = Color(0xFFF76B15)
private val MentionColor = Color(0xFF8E4EC6)
private val QuoteColor = Color(0xFF0EA5E9)
private val StarterPackColor = Color(0xFFE5484D)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    onNotificationClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    viewModel: NotificationsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null && uiState.groups.isNotEmpty()) {
            snackbarHostState.showSnackbar(
                message = error,
                duration = SnackbarDuration.Short,
            )
        }
    }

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
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Notifications",
                        style = expressiveTopAppBarTitleStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = uiState.isLoading && uiState.groups.isNotEmpty(),
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (uiState.isLoading && uiState.groups.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (uiState.error != null && uiState.groups.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = uiState.error ?: "Something went wrong",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = viewModel::refresh) {
                        Text("Retry")
                    }
                }
            } else if (uiState.groups.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        Icons.Filled.Notifications,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                    Spacer(Modifier.height(12.dp))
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
                    itemsIndexed(
                        uiState.groups,
                        key = { _, group -> "${group.reason}:${group.subjectUri}:${group.indexedAt}" },
                        contentType = { _, group -> group.reason },
                    ) { index, group ->
                        NotificationRow(
                            group = group,
                            onClick = {
                                group.subjectUri?.let { onNotificationClick(it) }
                            },
                            onAuthorClick = { did -> onAuthorClick(did) },
                        )
                        if (index < uiState.groups.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            )
                        }
                    }

                    if (uiState.isLoadingMore) {
                        item(key = "loading_more", contentType = "loading") {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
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
    val relativeTime = remember(group.indexedAt) {
        formatRelativeTime(group.indexedAt)
    }
    val unreadPrefix = if (!group.isRead) "Unread: " else ""
    val preview = group.subjectText?.let { ": $it" } ?: ""
    val rowDescription = "$unreadPrefix${buildAuthorText(group)} ${reasonText(group.reason)}, $relativeTime$preview"

    val unreadBg = if (!group.isRead) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.1f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(unreadBg)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = rowDescription
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // Leading notification type icon in its own start column (iOS-style)
        val (icon, iconTint) = reasonIcon(group.reason)
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
                .padding(top = 8.dp)
                .size(20.dp),
        )

        Spacer(Modifier.width(12.dp))

        // Content column: avatars on top, text underneath, left-aligned with the avatars
        Column(modifier = Modifier.weight(1f)) {
            AvatarStack(
                authors = group.authors,
                onAuthorClick = onAuthorClick,
            )

            Spacer(Modifier.height(6.dp))

            // "Alice liked your post" or "Alice, Bob, and 3 others liked your post"
            val actionText = remember(group) {
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        append(buildAuthorText(group))
                    }
                    append(" ")
                    append(reasonText(group.reason))
                }
            }
            Text(
                actionText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Relative timestamp
            val relativeTime = remember(group.indexedAt) {
                formatRelativeTime(group.indexedAt)
            }
            Text(
                relativeTime,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )

            // Subject text preview
            group.subjectText?.let { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun AvatarStack(
    authors: List<blue.catbird.domain.model.NotificationAuthor>,
    onAuthorClick: (String) -> Unit,
) {
    val maxAvatars = 3
    val shown = authors.take(maxAvatars)

    if (shown.size == 1) {
        // Single avatar — no stacking needed
        val author = shown[0]
        AvatarImage(
            avatarUrl = author.avatarUrl,
            displayName = author.displayName ?: author.handle,
            size = 36.dp,
            onClick = { onAuthorClick(author.did) },
        )
    } else {
        // Overlapping avatars
        Box(
            modifier = Modifier
                .width((36 + (shown.size - 1) * 16).dp)
                .height(36.dp),
        ) {
            shown.forEachIndexed { index, author ->
                AvatarImage(
                    avatarUrl = author.avatarUrl,
                    displayName = author.displayName ?: author.handle,
                    size = 28.dp,
                    onClick = { onAuthorClick(author.did) },
                    modifier = Modifier.offset(x = (index * 16).dp),
                )
            }
        }
    }
}

private fun reasonIcon(reason: NotificationReason): Pair<ImageVector, Color> = when (reason) {
    NotificationReason.LIKE -> Icons.Filled.Favorite to LikeColor
    NotificationReason.REPOST -> Icons.Filled.Repeat to RepostColor
    NotificationReason.FOLLOW -> Icons.Filled.PersonAdd to FollowColor
    NotificationReason.REPLY -> Icons.Filled.Reply to ReplyColor
    NotificationReason.MENTION -> Icons.Filled.AlternateEmail to MentionColor
    NotificationReason.QUOTE -> Icons.Filled.FormatQuote to QuoteColor
    NotificationReason.STARTERPACK_JOINED -> Icons.Filled.Stars to StarterPackColor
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

private fun formatRelativeTime(isoTimestamp: String): String {
    return try {
        val instant = java.time.Instant.parse(isoTimestamp)
        val now = java.time.Instant.now()
        val seconds = java.time.Duration.between(instant, now).seconds
        when {
            seconds < 60 -> "now"
            seconds < 3600 -> "${seconds / 60}m"
            seconds < 86400 -> "${seconds / 3600}h"
            seconds < 604800 -> "${seconds / 86400}d"
            else -> {
                val date = instant.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                "${date.monthValue}/${date.dayOfMonth}"
            }
        }
    } catch (_: Exception) {
        ""
    }
}

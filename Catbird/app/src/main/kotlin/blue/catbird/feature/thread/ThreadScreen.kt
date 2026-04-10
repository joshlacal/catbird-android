package blue.catbird.feature.thread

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.ui.components.AvatarImage
import com.atproto.generated.AppBskyFeedDefsPostView
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    viewModel: ThreadViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()

    // Scroll to anchor post on load
    LaunchedEffect(uiState.anchorIndex, uiState.isLoading) {
        if (!uiState.isLoading && uiState.items.isNotEmpty()) {
            listState.scrollToItem(uiState.anchorIndex)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Thread") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        when {
            uiState.isLoading -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            uiState.error != null -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(
                        uiState.error!!,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) {
                    itemsIndexed(uiState.items, key = { _, item -> item.uri }) { index, item ->
                        val isAnchor = index == uiState.anchorIndex
                        val isAboveAnchor = index < uiState.anchorIndex
                        val nextIsConnected = index < uiState.items.lastIndex &&
                            uiState.items[index + 1].depth <= item.depth + 1 &&
                            index + 1 <= uiState.anchorIndex

                        if (item.post != null) {
                            ThreadPostItem(
                                post = item.post,
                                isAnchor = isAnchor,
                                showConnectingLine = isAboveAnchor && nextIsConnected,
                                depth = item.depth,
                                onPostClick = { onPostClick(item.uri) },
                                onAuthorClick = { onAuthorClick(item.post.author.did.toString()) },
                            )
                        } else {
                            // Blocked / not found
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                            ) {
                                Text(
                                    when {
                                        item.isBlocked -> "Blocked post"
                                        item.isNotFound -> "Post not found"
                                        else -> "Unavailable post"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (isAnchor) {
                            HorizontalDivider()
                        }
                    }

                    // "Show more replies" button
                    if (uiState.hasOtherReplies) {
                        item {
                            TextButton(
                                onClick = viewModel::loadOtherReplies,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text("Show more replies")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadPostItem(
    post: AppBskyFeedDefsPostView,
    isAnchor: Boolean,
    showConnectingLine: Boolean,
    depth: Int,
    onPostClick: () -> Unit,
    onAuthorClick: () -> Unit,
) {
    val text = post.record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""
    val authorName = post.author.displayName ?: post.author.handle.value
    val authorHandle = post.author.handle.value
    val avatarUrl = post.author.avatar?.toString()

    val startPadding = (depth.coerceAtMost(4) * 16).dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPostClick)
            .padding(start = 16.dp + startPadding, end = 16.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Avatar + connecting line
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AvatarImage(
                avatarUrl = avatarUrl,
                displayName = authorName,
                size = if (isAnchor) 48.dp else 40.dp,
                onClick = onAuthorClick,
            )
            if (showConnectingLine) {
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
            }
        }

        // Content
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    authorName,
                    style = if (isAnchor) MaterialTheme.typography.titleMedium
                    else MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                )
                Text(
                    "@$authorHandle",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            Text(
                text = text,
                style = if (isAnchor) MaterialTheme.typography.bodyLarge
                else MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )

            // Stats for anchor post
            if (isAnchor) {
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    post.replyCount?.let { count ->
                        Text(
                            "$count replies",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    post.repostCount?.let { count ->
                        Text(
                            "$count reposts",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    post.likeCount?.let { count ->
                        Text(
                            "$count likes",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Text(
                        "${post.replyCount ?: 0}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${post.repostCount ?: 0}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${post.likeCount ?: 0}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

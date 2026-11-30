package blue.catbird.feature.thread

import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.domain.model.toDisplayCount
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.data.repository.toFeedPost
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostQuotesScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit = {},
    onAuthorClick: (String) -> Unit = {},
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    viewModel: PostEngagementViewModel = hiltViewModel(),
) {
    val uiState by viewModel.quotes.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        viewModel.loadInitial(EngagementKind.QUOTES)
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val totalItems = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 5
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && !uiState.isLoadingMore && uiState.cursor != null) {
            viewModel.loadMore(EngagementKind.QUOTES)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Quotes", style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                uiState.isLoading && uiState.items.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                uiState.error != null && uiState.items.isEmpty() -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = uiState.error ?: "Failed to load quotes",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        FilledTonalButton(
                            onClick = { viewModel.refresh(EngagementKind.QUOTES) },
                            shape = CircleShape,
                            modifier = Modifier.padding(top = 12.dp),
                        ) {
                            Text("Retry")
                        }
                    }
                }
                uiState.items.isEmpty() -> {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                    ) {
                        Text(
                            text = "No quotes yet",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(uiState.items, key = { it.uri.value }) { postView ->
                            val domainPost = remember(postView) { postView.toFeedPost() }
                            val text = postView.record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: domainPost?.text ?: ""
                            val cardData = remember(postView, domainPost, text) {
                                PostCardData(
                                    authorName = postView.author.displayName ?: postView.author.handle.toString(),
                                    authorHandle = postView.author.handle.toString(),
                                    authorAvatarUrl = postView.author.avatar?.toString(),
                                    authorDid = postView.author.did.toString(),
                                    text = text,
                                    likeCount = postView.likeCount?.toDisplayCount() ?: 0,
                                    repostCount = (postView.repostCount?.toDisplayCount() ?: 0).adjustDisplayCount(postView.quoteCount?.toDisplayCount() ?: 0),
                                    replyCount = postView.replyCount?.toDisplayCount() ?: 0,
                                    timeAgo = postView.indexedAt.value,
                                    postUri = postView.uri.value,
                                    embed = domainPost?.embed,
                                    cid = postView.cid.value,
                                    likeUri = postView.viewer?.like?.value,
                                    repostUri = postView.viewer?.repost?.value,
                                    isBookmarked = postView.viewer?.bookmarked == true,
                                    viewerReplyDisabled = postView.viewer?.replyDisabled == true,
                                    viewerEmbeddingDisabled = postView.viewer?.embeddingDisabled == true,
                                )
                            }

                            PostCard(
                                post = cardData,
                                onPostClick = { onPostClick(postView.uri.value) },
                                onAuthorClick = { onAuthorClick(postView.author.did.toString()) },
                                onReplyClick = { onReplyToPost(postView.uri.value) },
                                onQuoteClick = { onQuotePost(postView.uri.value) },
                                onQuotePostClick = { onPostClick(it) },
                            )
                        }

                        if (uiState.isLoadingMore) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    horizontalArrangement = Arrangement.Center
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
}

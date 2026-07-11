package blue.catbird.feature.feeds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedDetailScreen(
    feedUri: String,
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onReplyToPost: (String) -> Unit = {},
    onQuotePost: (String) -> Unit = {},
    viewModel: FeedDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val listState = rememberLazyListState()

    // Infinite scroll pagination
    LaunchedEffect(listState) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            lastVisible >= total - 5
        }.collect { nearEnd ->
            if (nearEnd) viewModel.loadMore()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(uiState.generator?.displayName ?: "Feed Details") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                scrollBehavior = scrollBehavior
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = uiState.isLoading,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (uiState.error != null && uiState.posts.isEmpty() && uiState.generator == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = uiState.error ?: "Failed to load feed",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { viewModel.refresh() }) {
                            Text("Retry")
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Header card
                    uiState.generator?.let { gen ->
                        item(key = "header_card") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                )
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AvatarImage(
                                            avatarUrl = gen.avatar?.toString(),
                                            displayName = gen.displayName,
                                            size = 64.dp
                                        )
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Column {
                                            Text(
                                                text = gen.displayName,
                                                style = MaterialTheme.typography.titleLarge,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "by @${gen.creator.handle}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.clickable { onAuthorClick(gen.creator.did.toString()) }
                                            )
                                        }
                                    }
                                    if (!gen.description.isNullOrBlank()) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Text(
                                            text = gen.description ?: "",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Favorite,
                                            contentDescription = "Likes",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "${gen.likeCount ?: 0} likes",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Posts list
                    items(
                        items = uiState.posts,
                        key = { it.uri },
                        contentType = { it.embed?.javaClass?.simpleName ?: "text" }
                    ) { post ->
                        val cardData = remember(
                            post.uri,
                            post.likeCount,
                            post.repostCount,
                            post.replyCount,
                            post.embed,
                            post.cid,
                            post.likeUri,
                            post.repostUri
                        ) {
                            PostCardData(
                                authorName = post.author.displayName ?: post.author.handle,
                                authorHandle = post.author.handle,
                                authorAvatarUrl = post.author.avatarUrl,
                                authorDid = post.author.did,
                                text = post.text,
                                likeCount = post.likeCount,
                                repostCount = post.repostCount,
                                replyCount = post.replyCount,
                                timeAgo = post.indexedAt,
                                postUri = post.uri,
                                embed = post.embed,
                                cid = post.cid,
                                likeUri = post.likeUri,
                                repostUri = post.repostUri
                            )
                        }

                        val handlePostClick = remember(post.uri) { { onPostClick(post.uri) } }
                        val handleAuthor = remember(post.author.did) { { onAuthorClick(post.author.did) } }
                        // Dispatch by URI so the ViewModel reads live like/repost
                        // state rather than this memoized lambda's stale snapshot.
                        val handleLike = remember(post.uri) { { viewModel.toggleLike(post.uri) } }
                        val handleRepost = remember(post.uri) { { viewModel.toggleRepost(post.uri) } }
                        val handleReply = remember(post.uri) { { onReplyToPost(post.uri) } }
                        val handleQuote = remember(post.uri) { { onQuotePost(post.uri) } }

                        PostCard(
                            post = cardData,
                            onPostClick = handlePostClick,
                            onAuthorClick = handleAuthor,
                            onLikeClick = handleLike,
                            onRepostClick = handleRepost,
                            onReplyClick = handleReply,
                            onQuoteClick = handleQuote
                        )
                    }

                    // Loading more spinner
                    if (uiState.isLoadingMore) {
                        item(key = "loading_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}

package blue.catbird.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onBack: () -> Unit,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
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

    if (uiState.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    uiState.error?.let { error ->
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        return
    }

    val profile = uiState.profile ?: return

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
    ) {
        // Top bar item
        item {
            TopAppBar(
                title = { },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }

        // Banner + Avatar
        item {
            Box {
                // Banner
                if (profile.bannerUrl != null) {
                    AsyncImage(
                        model = profile.bannerUrl,
                        contentDescription = "Profile banner",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(3f),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(3f),
                    )
                }

                // Avatar overlapping banner
                AvatarImage(
                    avatarUrl = profile.avatarUrl,
                    displayName = profile.displayName ?: profile.handle,
                    size = 72.dp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = 16.dp, y = 36.dp),
                )
            }
            Spacer(Modifier.height(40.dp))
        }

        // Name + handle + follow button
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            profile.displayName ?: profile.handle,
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            profile.displayHandle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (!uiState.isOwnProfile) {
                        if (profile.isFollowing) {
                            OutlinedButton(onClick = viewModel::toggleFollow) {
                                Text("Following")
                            }
                        } else {
                            Button(onClick = viewModel::toggleFollow) {
                                Text("Follow")
                            }
                        }
                    }
                }

                // Bio
                profile.description?.let { bio ->
                    Text(
                        bio,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                // Stats
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    StatItem(count = profile.followersCount, label = "followers")
                    StatItem(count = profile.followsCount, label = "following")
                    StatItem(count = profile.postsCount, label = "posts")
                }
            }
        }

        // Tabs
        item {
            val tabs = ProfileTab.entries
            val selectedIndex = tabs.indexOf(uiState.selectedTab)
            ScrollableTabRow(
                selectedTabIndex = selectedIndex,
                modifier = Modifier.padding(top = 12.dp),
                edgePadding = 16.dp,
            ) {
                tabs.forEach { tab ->
                    Tab(
                        selected = tab == uiState.selectedTab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.label) },
                    )
                }
            }
        }

        // Posts
        items(uiState.posts, key = { it.uri }) { post ->
            PostCard(
                post = PostCardData(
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
                ),
                onPostClick = { onPostClick(post.uri) },
                onAuthorClick = { onAuthorClick(post.author.did) },
            )
        }

        // Loading more indicator
        if (uiState.isLoadingMore) {
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun StatItem(count: Int, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            formatCount(count),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatCount(count: Int): String = when {
    count >= 1_000_000 -> "${count / 1_000_000}M"
    count >= 1_000 -> "${count / 1_000}K"
    else -> count.toString()
}

package blue.catbird.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.util.DateTimeUtils
import blue.catbird.util.relativeTimestamp

@Composable
fun HashtagScreen(
  tag: String,
  onNavigateBack: () -> Unit,
  onNavigateToPostDetail: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  viewModel: HashtagViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val spacing = CatbirdTheme.spacing

  CatbirdScreenScaffold(
    title = "#$tag",
    onNavigateBack = onNavigateBack,
  ) {
    when {
      state.isLoading && state.posts.isEmpty() -> {
        LoadingView(message = "Loading #$tag…")
      }

      state.error != null && state.posts.isEmpty() -> {
        ErrorStateView(
          message = state.error ?: "Something went wrong",
          onRetry = viewModel::refresh,
        )
      }

      state.posts.isEmpty() && !state.isLoading -> {
        EmptyStateView(
          title = "No posts found",
          subtitle = "No posts with #$tag yet.",
          icon = Icons.Outlined.Tag,
        )
      }

      else -> {
        PullToRefreshContainer(
          isRefreshing = state.isRefreshing,
          onRefresh = viewModel::refresh,
        ) {
          val listState = rememberLazyListState()
          val shouldLoadMore by remember {
            derivedStateOf {
              val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
              lastVisible >= state.posts.size - 3
            }
          }

          LaunchedEffect(shouldLoadMore) {
            if (shouldLoadMore) viewModel.loadMore()
          }

          LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = spacing.large, vertical = spacing.medium),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
          ) {
            items(state.posts, key = { it.uri }) { post ->
              PostCard(
                displayName = post.author.displayName ?: post.author.handle,
                handle = "@${post.author.handle}",
                avatarUrl = post.author.avatarUrl,
                text = post.text,
                timestamp = DateTimeUtils.relativeTimestamp(post.indexedAt),
                replyCount = post.replyCount,
                repostCount = post.repostCount,
                likeCount = post.likeCount,
                isLiked = post.isLiked,
                isReposted = post.isReposted,
                onReply = {},
                onRepost = {},
                onLike = {},
                onShare = {},
                onPostClick = { onNavigateToPostDetail(post.uri) },
                onAuthorClick = { onNavigateToProfile(post.author.did) },
                showDivider = false,
              )
            }
            if (state.isLoadingMore) {
              item(key = "loading_more") {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                  contentAlignment = Alignment.Center,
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
}

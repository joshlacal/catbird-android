package blue.catbird.ui.feed

import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.FeedPost
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.feed.components.FeedPostCard
import blue.catbird.ui.feed.components.ThreadSliceCard
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Home Feed screen – displays the user's timeline with pull-to-refresh,
 * infinite scroll, and post interaction support.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
  onNavigateToPostDetail: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onReplyToPost: (FeedPost) -> Unit = {},
  modifier: Modifier = Modifier,
  viewModel: FeedViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsState()

  CatbirdContentPane(
    modifier = modifier.fillMaxSize(),
  ) {
    when (val state = uiState) {
      is FeedUiState.Loading -> {
        LoadingView(message = "Loading feed…")
      }

      is FeedUiState.Error -> {
        ErrorStateView(
          message = state.message,
          onRetry = { viewModel.refresh() },
        )
      }

      is FeedUiState.Success -> {
        if (state.posts.isEmpty() && !state.isRefreshing) {
          EmptyStateView(
            title = "Your feed is empty",
            subtitle = "Follow some accounts to see posts here.",
          )
        } else {
          FeedContent(
            slices = state.slices,
            posts = state.posts,
            isRefreshing = state.isRefreshing,
            isLoadingMore = state.isLoadingMore,
            hasMore = state.hasMore,
            onRefresh = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onPostClick = { post -> onNavigateToPostDetail(post.uri) },
            onAuthorClick = { post -> onNavigateToProfile(post.author.did) },
            onLikeToggle = viewModel::onLikeToggle,
            onRepostToggle = viewModel::onRepostToggle,
            onReplyToPost = onReplyToPost,
            getPostViewModel = viewModel::getPostViewModel,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
    }
  }
}

@Composable
private fun FeedContent(
  slices: List<blue.catbird.services.feed.FeedTuner.FeedSlice>,
  posts: List<FeedPost>,
  isRefreshing: Boolean,
  isLoadingMore: Boolean,
  hasMore: Boolean,
  onRefresh: () -> Unit,
  onLoadMore: () -> Unit,
  onPostClick: (FeedPost) -> Unit,
  onAuthorClick: (FeedPost) -> Unit,
  onLikeToggle: (FeedPost) -> Unit,
  onRepostToggle: (FeedPost) -> Unit,
  onReplyToPost: (FeedPost) -> Unit,
  getPostViewModel: (FeedPost) -> blue.catbird.ui.feed.FeedPostViewModel,
  modifier: Modifier = Modifier,
) {
  val listState = rememberLazyListState()
  val context = LocalContext.current
  val spacing = CatbirdTheme.spacing

  val shouldLoadMore by remember {
    derivedStateOf {
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      val totalItems = listState.layoutInfo.totalItemsCount
      hasMore && lastVisible >= totalItems - 5
    }
  }

  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) onLoadMore()
  }

  PullToRefreshContainer(
    isRefreshing = isRefreshing,
    onRefresh = onRefresh,
    modifier = modifier,
  ) {
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(
        start = spacing.medium,
        top = spacing.large,
        end = spacing.medium,
        bottom = spacing.large,
      ),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      item(key = "feed_header") {
        FeedHeroHeader(postCount = posts.size)
      }

      if (slices.isNotEmpty()) {
        items(
          items = slices,
          key = { it.id },
        ) { slice ->
          ThreadSliceCard(
            slice = slice,
            getViewModel = getPostViewModel,
            onNavigateToPost = { uri ->
              val post = slice.items.find { it.post.uri == uri }?.post
              if (post != null) onPostClick(post)
            },
            onNavigateToProfile = { did ->
              val post = slice.items.find { it.post.author.did == did }?.post
              if (post != null) onAuthorClick(post)
            },
            onReply = onReplyToPost,
            onLike = onLikeToggle,
            onRepost = onRepostToggle,
            onShare = { post ->
              val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, bskyPostUrl(post))
              }
              context.startActivity(Intent.createChooser(intent, "Share post"))
            },
          )
        }
      } else {
        items(
          items = posts,
          key = { it.uri },
        ) { post ->
          FeedPostCard(
            post = post,
            onPostClick = { onPostClick(post) },
            onAuthorClick = { onAuthorClick(post) },
            onReply = { onReplyToPost(post) },
            onRepost = { onRepostToggle(post) },
            onLike = { onLikeToggle(post) },
            onShare = {
              val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, bskyPostUrl(post))
              }
              context.startActivity(Intent.createChooser(intent, "Share post"))
            },
          )
        }
      }

      if (isLoadingMore) {
        item(key = "loading_more") {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = CatbirdTheme.elevation.level1,
            shape = MaterialTheme.shapes.extraLarge,
          ) {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.large),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator()
            }
          }
        }
      }

      item(key = "bottom_spacer") {
        Spacer(modifier = Modifier.height(80.dp))
      }
    }
  }
}

@Composable
private fun FeedHeroHeader(
  postCount: Int,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val postCountLabel = when (postCount) {
    1 -> "1 post loaded"
    else -> "$postCount posts loaded"
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(
        animationSpec = tween(durationMillis = CatbirdTheme.motion.medium),
      ),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level2,
    shape = MaterialTheme.shapes.extraLarge,
  ) {
    Column(
      modifier = Modifier.padding(spacing.cardPadding),
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      Text(
        text = "Home",
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = "Catch up on the latest posts from people you follow.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FeedSummaryPill(
          label = postCountLabel,
          containerColor = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        FeedSummaryPill(
          label = "Pull to refresh",
          containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun FeedSummaryPill(
  label: String,
  containerColor: androidx.compose.ui.graphics.Color,
  contentColor: androidx.compose.ui.graphics.Color,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    color = containerColor,
    contentColor = contentColor,
    shape = MaterialTheme.shapes.large,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      modifier = Modifier.padding(
        horizontal = spacing.medium,
        vertical = spacing.small,
      ),
    )
  }
}

/** Build a bsky.app URL for sharing a post. */
private fun bskyPostUrl(post: FeedPost): String {
  val handle = post.author.handle
  val rkey = post.uri.substringAfterLast("/")
  return "https://bsky.app/profile/$handle/post/$rkey"
}

package blue.catbird.ui.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.theme.CatbirdTheme

/**
 * Screen showing a paginated list of users who liked a post.
 */
@Composable
fun PostLikesScreen(
  onNavigateBack: () -> Unit,
  onNavigateToProfile: (String) -> Unit,
  viewModel: PostLikesViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsState()
  val listState = rememberLazyListState()
  val spacing = CatbirdTheme.spacing

  val shouldLoadMore by remember {
    derivedStateOf {
      val lastVisibleItem = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      lastVisibleItem >= state.likes.size - 5 && state.cursor != null && !state.isLoadingMore
    }
  }

  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) viewModel.loadMore()
  }

  CatbirdScreenScaffold(
    title = "Liked by",
    onNavigateBack = onNavigateBack,
    centerAlignedTopBar = false,
    contentMaxWidth = 960.dp,
  ) {
    when {
      state.isLoading && state.likes.isEmpty() -> {
        LoadingView(message = "Loading likes…")
      }
      state.error != null && state.likes.isEmpty() -> {
        ErrorStateView(
          message = state.error!!,
          onRetry = { viewModel.loadLikes() },
        )
      }
      state.likes.isEmpty() -> {
        EmptyStateView(
          title = "No likes yet",
          subtitle = "People who like this post will appear here.",
        )
      }
      else -> {
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(spacing.small),
          contentPadding = PaddingValues(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = spacing.medium,
            bottom = spacing.xxxLarge,
          ),
        ) {
          items(items = state.likes, key = { it.did }) { like ->
            ThreadAudienceUserRow(
              displayName = like.displayName ?: like.handle,
              handle = "@${like.handle}",
              avatarUrl = like.avatarUrl,
              onClick = { onNavigateToProfile(like.did) },
            )
          }

          if (state.isLoadingMore) {
            item(key = "loading_more") {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(spacing.large),
                contentAlignment = Alignment.Center,
              ) {
                CircularProgressIndicator(modifier = Modifier.padding(spacing.small))
              }
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun ThreadAudienceUserRow(
  displayName: String,
  handle: String,
  avatarUrl: String?,
  onClick: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = CatbirdTheme.elevation.level1,
  ) {
    UserRow(
      displayName = displayName,
      handle = handle,
      avatarUrl = avatarUrl,
      onClick = onClick,
      modifier = Modifier.padding(horizontal = spacing.small, vertical = spacing.xSmall),
    )
  }
}

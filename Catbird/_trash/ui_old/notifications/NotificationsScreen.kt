package blue.catbird.ui.notifications

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.notifications.components.NotificationGroupItem
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun NotificationsScreen(
  onNavigateToPostDetail: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  viewModel: NotificationsViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  LaunchedEffect(Unit) {
    viewModel.markSeen()
  }

  CatbirdScreenScaffold(title = "Notifications") {
    when (val state = uiState) {
      is NotificationsUiState.Loading -> {
        LoadingView(message = "Loading notifications…")
      }

      is NotificationsUiState.Error -> {
        ErrorStateView(
          message = state.message,
          onRetry = viewModel::loadNotifications,
        )
      }

      is NotificationsUiState.Success -> {
        NotificationsContent(
          state = state,
          onRefresh = viewModel::refresh,
          onLoadMore = viewModel::loadMore,
          onFilterSelected = viewModel::setFilter,
          onNavigateToPostDetail = onNavigateToPostDetail,
          onNavigateToProfile = onNavigateToProfile,
        )
      }
    }
  }
}

@Composable
private fun NotificationsContent(
  state: NotificationsUiState.Success,
  onRefresh: () -> Unit,
  onLoadMore: () -> Unit,
  onFilterSelected: (NotificationFilter) -> Unit,
  onNavigateToPostDetail: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  val listState = rememberLazyListState()
  val shouldLoadMore by remember {
    derivedStateOf {
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      val totalItems = listState.layoutInfo.totalItemsCount
      lastVisible >= totalItems - 3 && state.hasMore && !state.isLoadingMore
    }
  }

  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) onLoadMore()
  }

  PullToRefreshContainer(
    isRefreshing = state.isRefreshing,
    onRefresh = onRefresh,
  ) {
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(horizontal = spacing.large, vertical = spacing.medium),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      item(key = "header") {
        NotificationsHeaderCard(
          selectedFilter = state.selectedFilter,
          onFilterSelected = onFilterSelected,
        )
      }

      if (state.groups.isEmpty()) {
        item(key = "empty") {
          EmptyStateView(
            title = "No notifications",
            subtitle = "When people interact with your posts, you'll see it here.",
            modifier = Modifier.padding(top = spacing.xxLarge),
          )
        }
      } else {
        items(
          items = state.groups,
          key = { "${it.reason}_${it.subjectUri}_${it.indexedAt}" },
        ) { group ->
          NotificationGroupItem(
            group = group,
            onNavigateToProfile = onNavigateToProfile,
            onNavigateToPost = onNavigateToPostDetail,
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

@Composable
private fun NotificationsHeaderCard(
  selectedFilter: NotificationFilter,
  onFilterSelected: (NotificationFilter) -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Text(
        text = "Activity",
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = "Mentions, follows, replies, and other account activity are grouped here so you can scan quickly.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      NotificationFilterRow(
        selectedFilter = selectedFilter,
        onFilterSelected = onFilterSelected,
      )
    }
  }
}

@Composable
private fun NotificationFilterRow(
  selectedFilter: NotificationFilter,
  onFilterSelected: (NotificationFilter) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  androidx.compose.foundation.layout.Row(
    modifier = modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    NotificationFilter.entries.forEach { filter ->
      FilterChip(
        selected = filter == selectedFilter,
        onClick = { onFilterSelected(filter) },
        label = { Text(filter.label) },
      )
    }
  }
}

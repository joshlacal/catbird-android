package blue.catbird.ui.notifications

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.notifications.components.NotificationGroupItem

/**
 * Full-screen notification center.
 *
 * Grouped notifications are displayed in a pull-to-refresh LazyColumn
 * with infinite scroll and filter tabs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
  onNavigateToPostDetail: (String) -> Unit,
  onNavigateToProfile: (String) -> Unit,
  viewModel: NotificationsViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  // Mark notifications as seen when this screen is entered
  LaunchedEffect(Unit) {
    viewModel.markSeen()
  }

  Column(modifier = Modifier.fillMaxSize()) {
    TopAppBar(title = { Text("Notifications") })

    when (val state = uiState) {
      is NotificationsUiState.Loading -> {
        LoadingView(message = "Loading notifications…")
      }

      is NotificationsUiState.Error -> {
        ErrorStateView(
          message = state.message,
          onRetry = { viewModel.loadNotifications() },
        )
      }

      is NotificationsUiState.Success -> {
        NotificationsContent(
          state = state,
          onRefresh = { viewModel.refresh() },
          onLoadMore = { viewModel.loadMore() },
          onFilterSelected = { viewModel.setFilter(it) },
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
  val listState = rememberLazyListState()

  // Trigger loadMore when near the bottom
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
    ) {
      // Filter chips
      item(key = "filters") {
        NotificationFilterRow(
          selectedFilter = state.selectedFilter,
          onFilterSelected = onFilterSelected,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        )
      }

      if (state.groups.isEmpty()) {
        item(key = "empty") {
          EmptyStateView(
            title = "No notifications",
            subtitle = "When people interact with your posts, you'll see it here.",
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
          HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
          )
        }

        // Loading-more indicator
        if (state.isLoadingMore) {
          item(key = "loading_more") {
            LoadingView(
              modifier = Modifier.padding(vertical = 16.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun NotificationFilterRow(
  selectedFilter: NotificationFilter,
  onFilterSelected: (NotificationFilter) -> Unit,
  modifier: Modifier = Modifier,
) {
  ScrollableTabRow(
    selectedTabIndex = NotificationFilter.entries.indexOf(selectedFilter),
    modifier = modifier,
    edgePadding = 0.dp,
    divider = {},
  ) {
    NotificationFilter.entries.forEach { filter ->
      Tab(
        selected = filter == selectedFilter,
        onClick = { onFilterSelected(filter) },
        text = { Text(filter.label) },
      )
    }
  }
}

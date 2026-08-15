package blue.catbird.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FormatListBulleted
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
import blue.catbird.domain.model.AppList
import blue.catbird.ui.components.CatbirdFloatingActionButton
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.lists.components.ListCard
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun ListsScreen(
  onNavigateBack: () -> Unit,
  onNavigateToListDetail: (String) -> Unit,
  onNavigateToCreateList: () -> Unit,
  viewModel: ListsViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  CatbirdScreenScaffold(
    title = "Lists",
    onNavigateBack = onNavigateBack,
    floatingActionButton = {
      CatbirdFloatingActionButton(
        onClick = onNavigateToCreateList,
        icon = Icons.Filled.Add,
        contentDescription = "Create list",
      )
    },
    contentMaxWidth = 960.dp,
  ) {
    when (val state = uiState) {
      is ListsUiState.Loading -> {
        LoadingView(message = "Loading lists…")
      }

      is ListsUiState.Error -> {
        ErrorStateView(
          message = state.message,
          onRetry = viewModel::loadLists,
        )
      }

      is ListsUiState.Success -> {
        if (state.curateLists.isEmpty() && state.modLists.isEmpty() && state.referenceLists.isEmpty()) {
          EmptyStateView(
            title = "No lists yet",
            subtitle = "Create a list to organize accounts you want to revisit later.",
            icon = Icons.Filled.FormatListBulleted,
          )
        } else {
          ListsContent(
            state = state,
            onRefresh = viewModel::refresh,
            onListClick = onNavigateToListDetail,
            onLoadMore = viewModel::loadMore,
          )
        }
      }
    }
  }
}

@Composable
private fun ListsContent(
  state: ListsUiState.Success,
  onRefresh: () -> Unit,
  onListClick: (String) -> Unit,
  onLoadMore: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  val listState = rememberLazyListState()
  val shouldLoadMore by remember {
    derivedStateOf {
      val lastVisibleItem = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      val totalItems = listState.layoutInfo.totalItemsCount
      lastVisibleItem >= totalItems - 3 && state.hasMore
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
      item(key = "overview") {
        ListsOverviewCard(state = state)
      }

      listSection(
        key = "curation",
        title = "Curation lists",
        description = "Hand-picked accounts you want to browse together.",
        lists = state.curateLists,
        onListClick = onListClick,
      )
      listSection(
        key = "moderation",
        title = "Moderation lists",
        description = "Safety-focused lists for muting, blocking, and review.",
        lists = state.modLists,
        onListClick = onListClick,
      )
      listSection(
        key = "reference",
        title = "Reference lists",
        description = "Collections you keep around for context and discovery.",
        lists = state.referenceLists,
        onListClick = onListClick,
      )

      item(key = "fab_spacing") {
        Spacer(modifier = Modifier.padding(bottom = spacing.xxxLarge))
      }
    }
  }
}

private fun LazyListScope.listSection(
  key: String,
  title: String,
  description: String,
  lists: List<AppList>,
  onListClick: (String) -> Unit,
) {
  if (lists.isEmpty()) return

  item(key = "header_$key") {
    ListSectionHeader(
      title = title,
      description = description,
      count = lists.size,
    )
  }

  items(
    items = lists,
    key = { it.uri },
  ) { list ->
    ListCard(
      list = list,
      onClick = { onListClick(list.uri) },
    )
  }
}

@Composable
private fun ListsOverviewCard(state: ListsUiState.Success) {
  val spacing = CatbirdTheme.spacing
  val totalLists = state.curateLists.size + state.modLists.size + state.referenceLists.size

  Surface(
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxWidth()
        .padding(spacing.large),
    ) {
      val wideLayout = maxWidth >= 420.dp

      Column(verticalArrangement = Arrangement.spacedBy(spacing.medium)) {
        Text(
          text = "Organize your communities",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "Lists help you gather accounts into reusable discovery surfaces for browsing, safety, and reference.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (wideLayout) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.small),
          ) {
            ListStatPill(
              text = "$totalLists total",
              modifier = Modifier.weight(1f),
            )
            ListStatPill(
              text = "${state.curateLists.size} curated",
              modifier = Modifier.weight(1f),
            )
            ListStatPill(
              text = "${state.modLists.size} moderation",
              modifier = Modifier.weight(1f),
            )
          }
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(spacing.small)) {
            ListStatPill(text = "$totalLists total")
            ListStatPill(text = "${state.curateLists.size} curated")
            ListStatPill(text = "${state.modLists.size} moderation")
          }
        }
      }
    }
  }
}

@Composable
private fun ListSectionHeader(
  title: String,
  description: String,
  count: Int,
) {
  val spacing = CatbirdTheme.spacing

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    ListStatPill(text = count.toString())
  }
}

@Composable
private fun ListStatPill(
  text: String,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
  ) {
    Text(
      text = text,
      modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.small),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

package blue.catbird.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.repository.TypeaheadProfile
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.search.components.RecentSearchesList
import blue.catbird.ui.search.components.SearchBar
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun SearchScreen(
  onNavigateToProfile: (String) -> Unit,
  onNavigateToHashtag: (String) -> Unit,
  onNavigateToPostDetail: (String) -> Unit,
  viewModel: SearchViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val wideHeader = maxWidth >= 720.dp

    CatbirdContentPane(modifier = Modifier.fillMaxSize()) {
      Column(modifier = Modifier.fillMaxSize()) {
        SearchHeader(
          query = state.query,
          isActive = state.hasSearched || state.query.isNotEmpty(),
          isTypeaheadLoading = state.isTypeaheadLoading,
          wideLayout = wideHeader,
          onQueryChanged = viewModel::onQueryChanged,
          onSearch = viewModel::onSearchSubmitted,
          onClear = viewModel::onClearSearch,
        )

        when {
          state.hasSearched -> {
            SearchResultsContent(
              selectedTab = state.selectedTab,
              onTabSelected = viewModel::onTabSelected,
              posts = state.posts,
              isPostsLoading = state.isPostsLoading,
              isPostsLoadingMore = state.isPostsLoadingMore,
              onLoadMorePosts = viewModel::loadMorePosts,
              onPostClick = onNavigateToPostDetail,
              onAuthorClick = onNavigateToProfile,
              people = state.people,
              isPeopleLoading = state.isPeopleLoading,
              isPeopleLoadingMore = state.isPeopleLoadingMore,
              onLoadMorePeople = viewModel::loadMorePeople,
              onProfileClick = onNavigateToProfile,
              feeds = state.feeds,
              isFeedsLoading = state.isFeedsLoading,
              isFeedsLoadingMore = state.isFeedsLoadingMore,
              onLoadMoreFeeds = viewModel::loadMoreFeeds,
              onFeedClick = { /* TODO: navigate to feed detail */ },
              onSubscribeFeed = { /* TODO: subscribe to feed */ },
              modifier = Modifier.fillMaxSize(),
            )
          }

          state.query.isNotEmpty() && state.typeaheadResults.isNotEmpty() -> {
            TypeaheadDropdown(
              results = state.typeaheadResults,
              onProfileClick = onNavigateToProfile,
              modifier = Modifier.fillMaxSize(),
            )
          }

          else -> {
            DiscoveryHomeContent(
              showRecentSearches = state.query.isEmpty() && state.recentSearches.isNotEmpty(),
              recentSearches = state.recentSearches,
              suggestedFollows = state.suggestedFollows,
              suggestedFeeds = state.suggestedFeeds,
              isDiscoveryLoading = state.isDiscoveryLoading,
              onRecentSearchClick = { query ->
                viewModel.onQueryChanged(query)
                viewModel.onSearchSubmitted()
              },
              onRemoveRecentSearch = viewModel::onRemoveRecentSearch,
              onClearHistory = viewModel::onClearHistory,
              onProfileClick = onNavigateToProfile,
              onFeedClick = { /* TODO */ },
              onSubscribeFeed = { /* TODO */ },
              modifier = Modifier.fillMaxSize(),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SearchHeader(
  query: String,
  isActive: Boolean,
  isTypeaheadLoading: Boolean,
  wideLayout: Boolean,
  onQueryChanged: (String) -> Unit,
  onSearch: () -> Unit,
  onClear: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = spacing.large, vertical = spacing.medium),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    if (wideLayout) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(spacing.xxLarge),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xxLarge),
      ) {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
          Text(
            text = "Search",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Discover people, posts, and curated feeds with a search surface that scales from phones to larger windows.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Column(
          modifier = Modifier.weight(1.15f),
          verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
          SearchBar(
            query = query,
            onQueryChanged = onQueryChanged,
            onSearch = onSearch,
            onClear = onClear,
            isActive = isActive,
          )
          if (isTypeaheadLoading && query.isNotBlank()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
        }
      }
    } else {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(spacing.large),
        verticalArrangement = Arrangement.spacedBy(spacing.small),
      ) {
        Text(
          text = "Search",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "Find people, posts, and feeds from one place.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SearchBar(
          query = query,
          onQueryChanged = onQueryChanged,
          onSearch = onSearch,
          onClear = onClear,
          isActive = isActive,
        )
        if (isTypeaheadLoading && query.isNotBlank()) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
      }
    }
  }
}

@Composable
private fun DiscoveryHomeContent(
  showRecentSearches: Boolean,
  recentSearches: List<String>,
  suggestedFollows: List<blue.catbird.domain.model.ProfileView>,
  suggestedFeeds: List<blue.catbird.domain.model.FeedGenerator>,
  isDiscoveryLoading: Boolean,
  onRecentSearchClick: (String) -> Unit,
  onRemoveRecentSearch: (String) -> Unit,
  onClearHistory: () -> Unit,
  onProfileClick: (String) -> Unit,
  onFeedClick: (blue.catbird.domain.model.FeedGenerator) -> Unit,
  onSubscribeFeed: (blue.catbird.domain.model.FeedGenerator) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier
      .verticalScroll(rememberScrollState())
      .padding(horizontal = spacing.large, vertical = spacing.small),
    verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
  ) {
    if (showRecentSearches) {
      RecentSearchesList(
        searches = recentSearches,
        onSearchClick = onRecentSearchClick,
        onRemove = onRemoveRecentSearch,
        onClearAll = onClearHistory,
      )
    }

    DiscoveryContent(
      suggestedFollows = suggestedFollows,
      suggestedFeeds = suggestedFeeds,
      isLoading = isDiscoveryLoading,
      onProfileClick = onProfileClick,
      onFeedClick = onFeedClick,
      onSubscribeFeed = onSubscribeFeed,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun TypeaheadDropdown(
  results: List<TypeaheadProfile>,
  onProfileClick: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(spacing.small),
  ) {
    item(key = "header") {
      Column(
        modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.small),
        verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
      ) {
        Text(
          text = "People",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "Tap a profile to jump straight into its timeline.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    items(results, key = { it.did }) { profile ->
      Surface(
        modifier = Modifier
          .padding(horizontal = spacing.large)
          .fillMaxWidth()
          .clickable { onProfileClick(profile.did) },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.large, vertical = spacing.medium),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
          AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.displayName ?: profile.handle,
            size = 44.dp,
          )

          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
          ) {
            Text(
              text = profile.displayName ?: profile.handle,
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "@${profile.handle}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }

          Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
  }
}

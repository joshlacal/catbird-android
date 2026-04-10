package blue.catbird.ui.search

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.search.components.FeedGeneratorCard
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.util.DateTimeUtils
import blue.catbird.util.relativeTimestamp

@Composable
fun SearchResultsContent(
  selectedTab: SearchTab,
  onTabSelected: (SearchTab) -> Unit,
  posts: List<FeedPost>,
  isPostsLoading: Boolean,
  isPostsLoadingMore: Boolean,
  onLoadMorePosts: () -> Unit,
  onPostClick: (String) -> Unit,
  onAuthorClick: (String) -> Unit,
  people: List<ProfileView>,
  isPeopleLoading: Boolean,
  isPeopleLoadingMore: Boolean,
  onLoadMorePeople: () -> Unit,
  onProfileClick: (String) -> Unit,
  feeds: List<FeedGenerator>,
  isFeedsLoading: Boolean,
  isFeedsLoadingMore: Boolean,
  onLoadMoreFeeds: () -> Unit,
  onFeedClick: (FeedGenerator) -> Unit,
  onSubscribeFeed: (FeedGenerator) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Column(modifier = modifier.fillMaxSize()) {
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = spacing.large, vertical = spacing.small),
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
      TabRow(
        selectedTabIndex = selectedTab.ordinal,
        containerColor = Color.Transparent,
        divider = {},
      ) {
        SearchTab.entries.forEach { tab ->
          Tab(
            selected = selectedTab == tab,
            onClick = { onTabSelected(tab) },
            text = {
              Text(
                text = when (tab) {
                  SearchTab.POSTS -> "Posts"
                  SearchTab.PEOPLE -> "People"
                  SearchTab.FEEDS -> "Feeds"
                },
              )
            },
          )
        }
      }
    }

    when (selectedTab) {
      SearchTab.POSTS -> PostsTab(
        posts = posts,
        isLoading = isPostsLoading,
        isLoadingMore = isPostsLoadingMore,
        onLoadMore = onLoadMorePosts,
        onPostClick = onPostClick,
        onAuthorClick = onAuthorClick,
      )
      SearchTab.PEOPLE -> PeopleTab(
        people = people,
        isLoading = isPeopleLoading,
        isLoadingMore = isPeopleLoadingMore,
        onLoadMore = onLoadMorePeople,
        onProfileClick = onProfileClick,
      )
      SearchTab.FEEDS -> FeedsTab(
        feeds = feeds,
        isLoading = isFeedsLoading,
        isLoadingMore = isFeedsLoadingMore,
        onLoadMore = onLoadMoreFeeds,
        onFeedClick = onFeedClick,
        onSubscribeFeed = onSubscribeFeed,
      )
    }
  }
}

@Composable
private fun PostsTab(
  posts: List<FeedPost>,
  isLoading: Boolean,
  isLoadingMore: Boolean,
  onLoadMore: () -> Unit,
  onPostClick: (String) -> Unit,
  onAuthorClick: (String) -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  when {
    isLoading -> LoadingView(message = "Searching posts…")
    posts.isEmpty() -> EmptyStateView(
      title = "No posts found",
      subtitle = "Try a different search term.",
      icon = Icons.Outlined.SearchOff,
    )
    else -> {
      val listState = rememberLazyListState()
      val shouldLoadMore by remember {
        derivedStateOf {
          val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
          lastVisible >= posts.size - 3
        }
      }

      LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
      }

      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = spacing.large, vertical = spacing.medium),
        verticalArrangement = Arrangement.spacedBy(spacing.medium),
      ) {
        items(posts, key = { it.uri }) { post ->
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
            onPostClick = { onPostClick(post.uri) },
            onAuthorClick = { onAuthorClick(post.author.did) },
            showDivider = false,
          )
        }
        if (isLoadingMore) {
          item(key = "loading_more_posts") {
            LoadingMoreIndicator()
          }
        }
      }
    }
  }
}

@Composable
private fun PeopleTab(
  people: List<ProfileView>,
  isLoading: Boolean,
  isLoadingMore: Boolean,
  onLoadMore: () -> Unit,
  onProfileClick: (String) -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  when {
    isLoading -> LoadingView(message = "Searching people…")
    people.isEmpty() -> EmptyStateView(
      title = "No people found",
      subtitle = "Try a different search term.",
      icon = Icons.Outlined.SearchOff,
    )
    else -> {
      val listState = rememberLazyListState()
      val shouldLoadMore by remember {
        derivedStateOf {
          val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
          lastVisible >= people.size - 3
        }
      }

      LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
      }

      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = spacing.large, vertical = spacing.medium),
        verticalArrangement = Arrangement.spacedBy(spacing.small),
      ) {
        items(people, key = { it.did }) { profile ->
          Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
          ) {
            UserRow(
              displayName = profile.displayName ?: profile.handle,
              handle = "@${profile.handle}",
              avatarUrl = profile.avatarUrl,
              onClick = { onProfileClick(profile.did) },
              trailing = {
                if (!profile.isFollowing) {
                  CatbirdButton(
                    text = "Follow",
                    onClick = { /* TODO: follow */ },
                    style = CatbirdButtonStyle.Tonal,
                  )
                }
              },
            )
          }
        }
        if (isLoadingMore) {
          item(key = "loading_more_people") {
            LoadingMoreIndicator()
          }
        }
      }
    }
  }
}

@Composable
private fun FeedsTab(
  feeds: List<FeedGenerator>,
  isLoading: Boolean,
  isLoadingMore: Boolean,
  onLoadMore: () -> Unit,
  onFeedClick: (FeedGenerator) -> Unit,
  onSubscribeFeed: (FeedGenerator) -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  when {
    isLoading -> LoadingView(message = "Searching feeds…")
    feeds.isEmpty() -> EmptyStateView(
      title = "No feeds found",
      subtitle = "Try a different search term.",
      icon = Icons.Outlined.SearchOff,
    )
    else -> {
      val listState = rememberLazyListState()
      val shouldLoadMore by remember {
        derivedStateOf {
          val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
          lastVisible >= feeds.size - 3
        }
      }

      LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
      }

      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = spacing.large, vertical = spacing.medium),
        verticalArrangement = Arrangement.spacedBy(spacing.small),
      ) {
        items(feeds, key = { it.uri }) { feed ->
          FeedGeneratorCard(
            feed = feed,
            onClick = { onFeedClick(feed) },
            onSubscribe = { onSubscribeFeed(feed) },
          )
        }
        if (isLoadingMore) {
          item(key = "loading_more_feeds") {
            LoadingMoreIndicator()
          }
        }
      }
    }
  }
}

@Composable
private fun LoadingMoreIndicator() {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 16.dp),
    contentAlignment = Alignment.Center,
  ) {
    CircularProgressIndicator()
  }
}

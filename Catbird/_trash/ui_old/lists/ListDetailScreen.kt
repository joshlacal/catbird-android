package blue.catbird.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListMember
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdFloatingActionButton
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.lists.components.PurposeBadge
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun ListDetailScreen(
  onNavigateBack: () -> Unit,
  onNavigateToProfile: (String) -> Unit,
  onNavigateToPostDetail: (String) -> Unit,
  onNavigateToEditList: (String) -> Unit,
  onNavigateToAddMemberToList: (String) -> Unit,
  viewModel: ListDetailViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  var showDeleteDialog by remember { mutableStateOf(false) }

  if (showDeleteDialog) {
    AlertDialog(
      onDismissRequest = { showDeleteDialog = false },
      title = { Text("Delete List") },
      text = { Text("Are you sure you want to delete this list? This cannot be undone.") },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteDialog = false
            viewModel.deleteList(onNavigateBack)
          },
        ) {
          Text(
            text = "Delete",
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteDialog = false }) {
          Text("Cancel")
        }
      },
    )
  }

  CatbirdScreenScaffold(
    title = (uiState as? ListDetailUiState.Success)?.list?.name ?: "List",
    onNavigateBack = onNavigateBack,
    actions = {
      val state = uiState as? ListDetailUiState.Success
      if (state?.isOwner == true) {
        IconButton(onClick = { onNavigateToEditList(state.list.uri) }) {
          Icon(Icons.Filled.Edit, contentDescription = "Edit list")
        }
        IconButton(onClick = { showDeleteDialog = true }) {
          Icon(
            imageVector = Icons.Filled.Delete,
            contentDescription = "Delete list",
            tint = MaterialTheme.colorScheme.error,
          )
        }
      }
    },
    floatingActionButton = {
      val state = uiState as? ListDetailUiState.Success
      if (state?.isOwner == true && state.selectedTab == ListDetailTab.MEMBERS) {
        CatbirdFloatingActionButton(
          onClick = { onNavigateToAddMemberToList(state.list.uri) },
          icon = Icons.Filled.PersonAdd,
          contentDescription = "Add member",
        )
      }
    },
    contentMaxWidth = 960.dp,
  ) {
    when (val state = uiState) {
      is ListDetailUiState.Loading -> {
        LoadingView(message = "Loading list…")
      }

      is ListDetailUiState.Error -> {
        ErrorStateView(
          message = state.message,
          onRetry = viewModel::loadList,
        )
      }

      is ListDetailUiState.Success -> {
        ListDetailContent(
          state = state,
          onRefresh = viewModel::refresh,
          onTabSelected = viewModel::selectTab,
          onProfileClick = onNavigateToProfile,
          onPostClick = onNavigateToPostDetail,
          onRemoveMember = viewModel::removeMember,
          onLoadMoreMembers = viewModel::loadMoreMembers,
          onLoadMoreFeed = viewModel::loadMoreFeed,
        )
      }
    }
  }
}

@Composable
private fun ListDetailContent(
  state: ListDetailUiState.Success,
  onRefresh: () -> Unit,
  onTabSelected: (ListDetailTab) -> Unit,
  onProfileClick: (String) -> Unit,
  onPostClick: (String) -> Unit,
  onRemoveMember: (String) -> Unit,
  onLoadMoreMembers: () -> Unit,
  onLoadMoreFeed: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  PullToRefreshContainer(
    isRefreshing = state.isRefreshing,
    onRefresh = onRefresh,
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      ListHeader(
        list = state.list,
        isOwner = state.isOwner,
      )

      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = spacing.large),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
      ) {
        TabRow(
          selectedTabIndex = state.selectedTab.ordinal,
          containerColor = Color.Transparent,
          divider = {},
        ) {
          Tab(
            selected = state.selectedTab == ListDetailTab.MEMBERS,
            onClick = { onTabSelected(ListDetailTab.MEMBERS) },
            text = { Text("Members (${state.list.memberCount})") },
          )
          Tab(
            selected = state.selectedTab == ListDetailTab.FEED,
            onClick = { onTabSelected(ListDetailTab.FEED) },
            text = { Text("Feed") },
          )
        }
      }

      when (state.selectedTab) {
        ListDetailTab.MEMBERS -> MembersTab(
          members = state.members,
          isOwner = state.isOwner,
          hasMore = state.membersHasMore,
          onProfileClick = onProfileClick,
          onRemoveMember = onRemoveMember,
          onLoadMore = onLoadMoreMembers,
        )
        ListDetailTab.FEED -> FeedTab(
          posts = state.feedPosts,
          isLoading = state.isFeedLoading,
          hasMore = state.feedHasMore,
          onPostClick = onPostClick,
          onProfileClick = onProfileClick,
          onLoadMore = onLoadMoreFeed,
        )
      }
    }
  }
}

@Composable
private fun ListHeader(
  list: AppList,
  isOwner: Boolean,
) {
  val spacing = CatbirdTheme.spacing

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = spacing.large, vertical = spacing.medium),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxWidth()
        .padding(spacing.xxLarge),
    ) {
      val wideLayout = maxWidth >= 620.dp

      if (wideLayout) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(spacing.xxLarge),
        ) {
          AvatarImage(
            avatarUrl = list.avatarUrl,
            displayName = list.name,
            size = 88.dp,
          )

          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.small),
          ) {
            Text(
              text = list.name,
              style = MaterialTheme.typography.headlineSmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "by @${list.creator.handle}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!list.description.isNullOrBlank()) {
              Text(
                text = list.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(spacing.small),
          ) {
            PurposeBadge(purpose = list.purpose)
            ListInfoChip(text = "${list.memberCount} member${if (list.memberCount != 1) "s" else ""}")
            if (isOwner) {
              Text(
                text = "You manage this list",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
        }
      } else {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
          AvatarImage(
            avatarUrl = list.avatarUrl,
            displayName = list.name,
            size = 72.dp,
          )
          Text(
            text = list.name,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
          )
          Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.small),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            PurposeBadge(purpose = list.purpose)
            ListInfoChip(text = "${list.memberCount} member${if (list.memberCount != 1) "s" else ""}")
          }
          Text(
            text = "by @${list.creator.handle}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (!list.description.isNullOrBlank()) {
            Text(
              text = list.description,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
          if (isOwner) {
            Text(
              text = "You manage this list",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MembersTab(
  members: List<ListMember>,
  isOwner: Boolean,
  hasMore: Boolean,
  onProfileClick: (String) -> Unit,
  onRemoveMember: (String) -> Unit,
  onLoadMore: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  val listState = rememberLazyListState()
  val shouldLoadMore by remember {
    derivedStateOf {
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      val total = listState.layoutInfo.totalItemsCount
      lastVisible >= total - 3 && hasMore
    }
  }

  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) onLoadMore()
  }

  if (members.isEmpty()) {
    EmptyStateView(
      title = "No members yet",
      subtitle = "Add members to start using this list as a discovery surface.",
      modifier = Modifier.padding(top = spacing.xxLarge),
    )
  } else {
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(horizontal = spacing.large, vertical = spacing.medium),
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      items(members, key = { it.itemUri }) { member ->
        Surface(
          shape = MaterialTheme.shapes.large,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
          UserRow(
            displayName = member.displayName ?: member.handle,
            handle = "@${member.handle}",
            avatarUrl = member.avatarUrl,
            onClick = { onProfileClick(member.did) },
            trailing = if (isOwner) {
              {
                IconButton(onClick = { onRemoveMember(member.itemUri) }) {
                  Icon(
                    imageVector = Icons.Filled.PersonRemove,
                    contentDescription = "Remove member",
                    tint = MaterialTheme.colorScheme.error,
                  )
                }
              }
            } else {
              null
            },
          )
        }
      }
    }
  }
}

@Composable
private fun FeedTab(
  posts: List<FeedPost>,
  isLoading: Boolean,
  hasMore: Boolean,
  onPostClick: (String) -> Unit,
  onProfileClick: (String) -> Unit,
  onLoadMore: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing

  if (isLoading && posts.isEmpty()) {
    LoadingView(message = "Loading feed…")
    return
  }

  if (posts.isEmpty()) {
    EmptyStateView(
      title = "No posts yet",
      subtitle = "Posts from list members will appear here.",
      modifier = Modifier.padding(top = spacing.xxLarge),
    )
    return
  }

  val listState = rememberLazyListState()
  val shouldLoadMore by remember {
    derivedStateOf {
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      val total = listState.layoutInfo.totalItemsCount
      lastVisible >= total - 3 && hasMore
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
        timestamp = formatRelativeTime(post.indexedAt),
        replyCount = post.replyCount,
        repostCount = post.repostCount,
        likeCount = post.likeCount,
        isLiked = post.isLiked,
        isReposted = post.isReposted,
        onReply = { /* TODO */ },
        onRepost = { /* TODO */ },
        onLike = { /* TODO */ },
        onShare = { /* TODO */ },
        onPostClick = { onPostClick(post.uri) },
        onAuthorClick = { onProfileClick(post.author.did) },
        showDivider = false,
      )
    }
  }
}

@Composable
private fun ListInfoChip(text: String) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
  ) {
    Text(
      text = text,
      modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.xSmall),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

private fun formatRelativeTime(isoTimestamp: String): String {
  return try {
    val instant = java.time.Instant.parse(isoTimestamp)
    val now = java.time.Instant.now()
    val duration = java.time.Duration.between(instant, now)
    when {
      duration.toMinutes() < 1 -> "now"
      duration.toHours() < 1 -> "${duration.toMinutes()}m"
      duration.toDays() < 1 -> "${duration.toHours()}h"
      duration.toDays() < 7 -> "${duration.toDays()}d"
      else -> "${duration.toDays() / 7}w"
    }
  } catch (_: Exception) {
    ""
  }
}

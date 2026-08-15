package blue.catbird.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.theme.CatbirdTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BlueskyConversationListScreen(
  onConversationClick: (String) -> Unit,
  onNewMessageClick: () -> Unit,
  viewModel: BlueskyConversationListViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val userDid = viewModel.getUserDid()

  BlueskyConversationListContent(
    uiState = uiState,
    userDid = userDid,
    onConversationClick = onConversationClick,
    onNewMessageClick = onNewMessageClick,
    onRefresh = viewModel::refreshConversations,
    onLoadMore = viewModel::loadMore,
    onDeleteConversation = viewModel::deleteConversation,
    onMuteConversation = viewModel::muteConversation,
    onUnmuteConversation = viewModel::unmuteConversation,
    onRetry = viewModel::retryLoad,
  )
}

@Composable
private fun BlueskyConversationListContent(
  uiState: BlueskyConvoListUiState,
  userDid: String,
  onConversationClick: (String) -> Unit,
  onNewMessageClick: () -> Unit,
  onRefresh: () -> Unit,
  onLoadMore: () -> Unit,
  onDeleteConversation: (String) -> Unit,
  onMuteConversation: (String) -> Unit,
  onUnmuteConversation: (String) -> Unit,
  onRetry: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  val conversationCount = (uiState as? BlueskyConvoListUiState.Success)?.conversations?.size ?: 0
  val unreadConversationCount = (uiState as? BlueskyConvoListUiState.Success)
    ?.conversations
    ?.count { it.unreadCount > 0 }
    ?: 0

  CatbirdContentPane(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      ConversationOverviewCard(
        conversationCount = conversationCount,
        unreadConversationCount = unreadConversationCount,
        onNewMessageClick = onNewMessageClick,
        modifier = Modifier
          .fillMaxWidth()
          .padding(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = spacing.medium,
          ),
      )

      Spacer(modifier = Modifier.height(spacing.medium))

      when (uiState) {
        is BlueskyConvoListUiState.Loading -> {
          LoadingView(
            message = "Loading direct messages…",
            modifier = Modifier.fillMaxSize(),
          )
        }

        is BlueskyConvoListUiState.Error -> {
          ErrorStateView(
            message = uiState.message,
            onRetry = onRetry,
            modifier = Modifier.fillMaxSize(),
          )
        }

        is BlueskyConvoListUiState.Success -> {
          if (uiState.conversations.isEmpty()) {
            EmptyConversationState(
              onNewMessageClick = onNewMessageClick,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            PullToRefreshContainer(
              isRefreshing = uiState.isRefreshing,
              onRefresh = onRefresh,
              modifier = Modifier.fillMaxSize(),
            ) {
              ConversationList(
                conversations = uiState.conversations,
                userDid = userDid,
                hasMore = uiState.hasMore,
                isLoadingMore = uiState.isLoadingMore,
                onConversationClick = onConversationClick,
                onLoadMore = onLoadMore,
                onDeleteConversation = onDeleteConversation,
                onMuteConversation = onMuteConversation,
                onUnmuteConversation = onUnmuteConversation,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ConversationOverviewCard(
  conversationCount: Int,
  unreadConversationCount: Int,
  onNewMessageClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing
  val summary = when {
    conversationCount == 0 -> "Search for a handle to start a Bluesky direct message."
    unreadConversationCount > 0 -> "$unreadConversationCount unread conversation${if (unreadConversationCount == 1) "" else "s"} waiting for you."
    else -> "$conversationCount active direct conversation${if (conversationCount == 1) "" else "s"}."
  }

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.primaryContainer,
    tonalElevation = CatbirdTheme.elevation.level2,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
        Text(
          text = "Bluesky messages",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Text(
          text = summary,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.84f),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ConversationMetaChip(
          text = if (conversationCount == 1) "1 thread" else "$conversationCount threads",
          containerColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        ConversationMetaChip(
          text = if (unreadConversationCount == 1) "1 unread" else "$unreadConversationCount unread",
          containerColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }

      CatbirdButton(
        text = "New message",
        onClick = onNewMessageClick,
        leadingIcon = {
          Icon(
            imageVector = Icons.Default.Add,
            contentDescription = null,
          )
        },
      )
    }
  }
}

@Composable
private fun EmptyConversationState(
  onNewMessageClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier
      .fillMaxSize()
      .padding(horizontal = spacing.screenHorizontal),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    EmptyStateView(
      title = "No direct messages yet",
      subtitle = "Pick someone on Bluesky and send the first note to open a thread.",
      icon = CatbirdIcons.messageSquare,
    )
    Spacer(modifier = Modifier.height(spacing.large))
    CatbirdButton(
      text = "Start a message",
      onClick = onNewMessageClick,
      style = CatbirdButtonStyle.Primary,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationList(
  conversations: List<BlueskyConvo>,
  userDid: String,
  hasMore: Boolean,
  isLoadingMore: Boolean,
  onConversationClick: (String) -> Unit,
  onLoadMore: () -> Unit,
  onDeleteConversation: (String) -> Unit,
  onMuteConversation: (String) -> Unit,
  onUnmuteConversation: (String) -> Unit,
) {
  val listState = rememberLazyListState()
  val spacing = CatbirdTheme.spacing

  val shouldLoadMore by remember(listState, conversations.size, hasMore, isLoadingMore) {
    derivedStateOf {
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      hasMore && !isLoadingMore && lastVisible >= conversations.size - 2
    }
  }
  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) onLoadMore()
  }

  LazyColumn(
    state = listState,
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(spacing.small),
    contentPadding = PaddingValues(
      start = spacing.screenHorizontal,
      end = spacing.screenHorizontal,
      bottom = spacing.xxxLarge,
    ),
  ) {
    item(key = "dm_section_header") {
      Column(
        modifier = Modifier.padding(bottom = spacing.small),
        verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
      ) {
        Text(
          text = "Recent conversations",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "Swipe right to mute and left to delete.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    items(conversations, key = { it.id }) { convo ->
      val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
          when (value) {
            SwipeToDismissBoxValue.EndToStart -> {
              onDeleteConversation(convo.id)
              true
            }
            SwipeToDismissBoxValue.StartToEnd -> {
              if (convo.muted) onUnmuteConversation(convo.id) else onMuteConversation(convo.id)
              false
            }
            else -> false
          }
        },
      )

      SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
          val direction = dismissState.dismissDirection
          val backgroundColor = when (direction) {
            SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
            SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.secondaryContainer
            else -> Color.Transparent
          }
          val icon = when (direction) {
            SwipeToDismissBoxValue.EndToStart -> Icons.Default.Delete
            SwipeToDismissBoxValue.StartToEnd -> {
              if (convo.muted) Icons.Default.VolumeUp else Icons.Default.VolumeOff
            }
            else -> null
          }

          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(horizontal = 20.dp),
            contentAlignment = when (direction) {
              SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
              else -> Alignment.CenterStart
            },
          ) {
            Surface(
              color = backgroundColor,
              shape = MaterialTheme.shapes.extraLarge,
              tonalElevation = CatbirdTheme.elevation.level1,
            ) {
              Box(
                modifier = Modifier
                  .fillMaxSize()
                  .padding(horizontal = 20.dp),
                contentAlignment = when (direction) {
                  SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                  else -> Alignment.CenterStart
                },
              ) {
                icon?.let {
                  Icon(imageVector = it, contentDescription = null)
                }
              }
            }
          }
        },
      ) {
        ConversationRow(
          convo = convo,
          userDid = userDid,
          onClick = { onConversationClick(convo.id) },
        )
      }
    }

    if (isLoadingMore) {
      item(key = "dm_loading_more") {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.extraLarge,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          tonalElevation = CatbirdTheme.elevation.level1,
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(spacing.large),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp))
          }
        }
      }
    }
  }
}

@Composable
private fun ConversationRow(
  convo: BlueskyConvo,
  userDid: String,
  onClick: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  val otherParticipantCount = convo.members.count { it.did != userDid }
  val preview = when {
    convo.lastMessage == null -> "No messages yet"
    convo.lastMessage.isDeleted -> "Message deleted"
    else -> convo.lastMessage.text
  }

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    shape = MaterialTheme.shapes.extraLarge,
    color = if (convo.unreadCount > 0) {
      MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
      MaterialTheme.colorScheme.surfaceContainerLow
    },
    tonalElevation = if (convo.unreadCount > 0) {
      CatbirdTheme.elevation.level2
    } else {
      CatbirdTheme.elevation.level1
    },
    border = if (convo.unreadCount > 0) {
      BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
    } else {
      null
    },
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = spacing.large, vertical = spacing.large),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ConversationAvatarStack(
        convo = convo,
        userDid = userDid,
      )

      Spacer(modifier = Modifier.width(spacing.large))

      Column(modifier = Modifier.weight(1f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = convo.displayName(userDid),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (convo.unreadCount > 0) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          convo.lastMessage?.sentAt?.let { date ->
            Spacer(modifier = Modifier.width(spacing.small))
            Text(
              text = formatRelativeDate(date),
              style = MaterialTheme.typography.labelSmall,
              color = if (convo.unreadCount > 0) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
        }

        Spacer(modifier = Modifier.height(spacing.xSmall))

        Text(
          text = preview,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(spacing.small))

        Row(
          horizontalArrangement = Arrangement.spacedBy(spacing.small),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ConversationMetaChip(
            text = if (otherParticipantCount <= 1) "Direct message" else "$otherParticipantCount people",
          )
          if (convo.muted) {
            ConversationMetaChip(
              text = "Muted",
              containerColor = MaterialTheme.colorScheme.secondaryContainer,
              contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
          }
          if (convo.unreadCount > 0) {
            Badge(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
              Text(if (convo.unreadCount > 99) "99+" else convo.unreadCount.toString())
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ConversationAvatarStack(
  convo: BlueskyConvo,
  userDid: String,
  modifier: Modifier = Modifier,
) {
  val avatars = convo.otherAvatars(userDid).take(2)
  val displayName = convo.displayName(userDid)

  if (avatars.size <= 1) {
    AvatarImage(
      avatarUrl = avatars.firstOrNull(),
      displayName = displayName,
      modifier = modifier,
      size = 56.dp,
    )
  } else {
    Box(
      modifier = modifier
        .width(72.dp)
        .height(56.dp),
    ) {
      AvatarImage(
        avatarUrl = avatars[1],
        displayName = displayName,
        modifier = Modifier.align(Alignment.BottomStart),
        size = 40.dp,
      )
      Surface(
        modifier = Modifier.align(Alignment.TopEnd),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.background,
      ) {
        AvatarImage(
          avatarUrl = avatars[0],
          displayName = displayName,
          modifier = Modifier.padding(2.dp),
          size = 42.dp,
        )
      }
    }
  }
}

@Composable
private fun ConversationMetaChip(
  text: String,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
  contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  Surface(
    shape = MaterialTheme.shapes.large,
    color = containerColor,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = contentColor,
      modifier = Modifier.padding(
        horizontal = CatbirdTheme.spacing.medium,
        vertical = CatbirdTheme.spacing.xSmall,
      ),
    )
  }
}

private fun formatRelativeDate(date: Date): String {
  val diff = System.currentTimeMillis() - date.time
  return when {
    diff < 60_000 -> "now"
    diff < 3_600_000 -> "${diff / 60_000}m"
    diff < 86_400_000 -> "${diff / 3_600_000}h"
    diff < 604_800_000 -> SimpleDateFormat("EEE", Locale.getDefault()).format(date)
    else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(date)
  }
}

package blue.catbird.ui.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun ConversationListScreen(
    onConversationClick: (String) -> Unit,
    onNewConversationClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onChatRequestsClick: () -> Unit = {},
    viewModel: ConversationListViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    ConversationListContent(
        uiState = uiState,
        onConversationClick = onConversationClick,
        onNewConversationClick = onNewConversationClick,
        onSettingsClick = onSettingsClick,
        onChatRequestsClick = onChatRequestsClick,
        onRefresh = viewModel::refreshConversations,
        onDeleteConversation = viewModel::deleteConversation,
        onRetry = viewModel::retryLoad,
    )
}

@Composable
private fun ConversationListContent(
    uiState: ConversationListUiState,
    onConversationClick: (String) -> Unit,
    onNewConversationClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onChatRequestsClick: () -> Unit,
    onRefresh: () -> Unit,
    onDeleteConversation: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val spacing = CatbirdTheme.spacing
    CatbirdContentPane(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            ConversationOverviewCard(
                uiState = uiState,
                onNewConversationClick = onNewConversationClick,
                onChatRequestsClick = onChatRequestsClick,
                onSettingsClick = onSettingsClick,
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
                is ConversationListUiState.Loading -> {
                    LoadingView(message = "Loading conversations…")
                }

                is ConversationListUiState.Error -> {
                    ErrorStateView(
                        message = uiState.message,
                        onRetry = if (uiState.canRetry) onRetry else null,
                    )
                }

                is ConversationListUiState.Success -> {
                    if (uiState.conversations.isEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            EmptyStateView(
                                title = "No groups yet",
                                subtitle = "Start an encrypted group conversation to chat privately.",
                                icon = Icons.Default.Add,
                            )
                            Spacer(modifier = Modifier.height(spacing.large))
                            CatbirdButton(
                                text = "Create group",
                                onClick = onNewConversationClick,
                                modifier = Modifier.padding(horizontal = spacing.screenHorizontal),
                            )
                        }
                    } else {
                        PullToRefreshBox(
                            isRefreshing = uiState.isRefreshing,
                            onRefresh = onRefresh,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            ConversationList(
                                conversations = uiState.conversations,
                                onConversationClick = onConversationClick,
                                onDeleteConversation = onDeleteConversation,
                                modifier = Modifier.fillMaxSize(),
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
    uiState: ConversationListUiState,
    onNewConversationClick: () -> Unit,
    onChatRequestsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    val summary = when (uiState) {
        ConversationListUiState.Loading -> "Checking your encrypted conversations…"
        is ConversationListUiState.Error -> "We couldn't load your groups right now."
        is ConversationListUiState.Success -> if (uiState.conversations.isEmpty()) {
            "Start a new conversation or review pending chat requests."
        } else {
            "${uiState.conversations.size} active encrypted conversations"
        }
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
                Text(
                    text = "Encrypted groups",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.medium),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CatbirdButton(
                    text = "New group",
                    onClick = onNewConversationClick,
                    modifier = Modifier.weight(1f),
                )
                CatbirdButton(
                    text = "Requests",
                    onClick = onChatRequestsClick,
                    modifier = Modifier.weight(1f),
                    style = CatbirdButtonStyle.Tonal,
                )
                CatbirdButton(
                    text = "Settings",
                    onClick = onSettingsClick,
                    style = CatbirdButtonStyle.Text,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationList(
    conversations: List<ConversationUiModel>,
    onConversationClick: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing.small),
        contentPadding = PaddingValues(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            bottom = spacing.xxxLarge,
        ),
    ) {
        items(
            items = conversations,
            key = { it.conversationId },
        ) { conversation ->
            ConversationItem(
                conversation = conversation,
                onClick = { onConversationClick(conversation.conversationId) },
                onDelete = { onDeleteConversation(conversation.conversationId) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun ConversationItem(
    conversation: ConversationUiModel,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ConversationItemContent(
        conversation = conversation,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun ConversationItemContent(
    conversation: ConversationUiModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (conversation.hasUnread) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.large, vertical = spacing.large),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarImage(
                avatarUrl = conversation.avatarUrl,
                displayName = conversation.displayName,
                size = 56.dp,
            )

            Spacer(modifier = Modifier.width(spacing.large))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = conversation.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (conversation.hasUnread) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(spacing.small))
                    Text(
                        text = conversation.lastMessageTime,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(spacing.xSmall))

                Text(
                    text = conversation.lastMessagePreview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(spacing.small))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.small),
                ) {
                    ConversationMetaChip(text = if (conversation.memberCount == 1) "1 member" else "${conversation.memberCount} members")
                    conversation.statusBadge?.let {
                        ConversationMetaChip(
                            text = it,
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    if (conversation.hasUnread) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Text(conversation.unreadCount.toString())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationMetaChip(
    text: String,
    containerColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSecondaryContainer,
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

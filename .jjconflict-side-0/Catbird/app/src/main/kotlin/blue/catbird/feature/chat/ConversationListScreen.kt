package blue.catbird.feature.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.theme.accentTextColor
import blue.catbird.theme.TitleMediumEmphasized
import blue.catbird.ui.components.AvatarImage
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import blue.catbird.domain.model.UnifiedConversation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationListScreen(
    onConversationClick: (String) -> Unit,
    onNewConversation: () -> Unit,
    onBlueskyConversationClick: (String) -> Unit = {},
    viewModel: ConversationListViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val listState = rememberLazyListState()
    val isNewChatFabExpanded by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 48
        }
    }

    var actionTarget by remember { mutableStateOf<UnifiedConversation.Mls?>(null) }
    var muteTarget by remember { mutableStateOf<UnifiedConversation.Mls?>(null) }
    var leaveTarget by remember { mutableStateOf<UnifiedConversation.Mls?>(null) }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Chats",
                        style = expressiveTopAppBarTitleStyle(),
                        maxLines = 1,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewConversation,
                expanded = isNewChatFabExpanded,
                icon = {
                    Icon(Icons.Default.Edit, contentDescription = null)
                },
                text = { Text("New chat") },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            if (uiState.conversations.isEmpty() && !uiState.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Default.ChatBubbleOutline,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                        Text(
                            "No conversations yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Start one!",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        uiState.conversations,
                        key = { it.id },
                        contentType = { "conversation" },
                    ) { convo ->
                        ConversationRow(
                            conversation = convo,
                            onClick = {
                                when (convo) {
                                    is UnifiedConversation.Mls -> onConversationClick(convo.id)
                                    is UnifiedConversation.Bluesky -> onBlueskyConversationClick(convo.id)
                                }
                            },
                            onLongClick = {
                                if (convo is UnifiedConversation.Mls) {
                                    actionTarget = convo
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // Long-press action sheet
    actionTarget?.let { target ->
        ConversationActionSheet(
            conversation = target,
            onDismiss = { actionTarget = null },
            onMute = {
                actionTarget = null
                muteTarget = target
            },
            onMarkRead = {
                viewModel.markAllRead(target.id)
                actionTarget = null
            },
            onLeave = {
                actionTarget = null
                leaveTarget = target
            },
        )
    }

    // Mute duration picker
    muteTarget?.let { target ->
        MuteDurationSheet(
            isCurrentlyMuted = target.isMuted,
            onDismiss = { muteTarget = null },
            onSelect = { mutedUntil ->
                viewModel.setMuted(target.id, mutedUntil)
                muteTarget = null
            },
        )
    }

    // Leave confirmation
    leaveTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { leaveTarget = null },
            title = {
                Text(if (target.isGroup) "Leave Group?" else "Leave Conversation?")
            },
            text = {
                Text("You'll no longer receive messages from this conversation.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.leaveConversation(target.id)
                        leaveTarget = null
                    },
                ) {
                    Text(
                        "Leave",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { leaveTarget = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    conversation: UnifiedConversation,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val hasUnread = conversation.unreadCount > 0
    val isMuted = conversation.isMuted

    val unreadText = if (hasUnread && !isMuted) "${conversation.unreadCount} unread, " else ""
    val mutedText = if (isMuted) "Muted, " else ""
    val encryptedText = if (conversation is UnifiedConversation.Mls) "Encrypted, " else ""
    val lastMsg = conversation.lastMessagePreview?.let { "Last message: $it" } ?: ""
    val timeText = conversation.lastActivityAt.takeIf { it > 0 }?.let { ", ${formatTimestamp(it)}" } ?: ""
    val rowDescription = "${conversation.title}, $encryptedText$mutedText$unreadText$lastMsg$timeText"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = rowDescription
            }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = conversation.avatarUrl,
            displayName = conversation.title,
            size = 48.dp,
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (conversation is UnifiedConversation.Mls) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = "Encrypted",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = conversation.title,
                        style = if (hasUnread && !isMuted) TitleMediumEmphasized
                        else MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isMuted) {
                        Icon(
                            Icons.Default.NotificationsOff,
                            contentDescription = "Muted",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                conversation.lastActivityAt.takeIf { it > 0 }?.let { epochMs ->
                    Text(
                        text = formatTimestamp(epochMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            isMuted -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            hasUnread -> accentTextColor()
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = conversation.lastMessagePreview ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (hasUnread && !isMuted) {
                    Spacer(Modifier.width(8.dp))
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(
                            text = if (conversation.unreadCount > 99) "99+"
                            else conversation.unreadCount.toString(),
                        )
                    }
                }
            }
        }
    }
}

private fun formatTimestamp(epochMs: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - epochMs
    return when {
        diff < 60_000 -> "now"
        diff < 3_600_000 -> "${diff / 60_000}m"
        diff < 86_400_000 -> "${diff / 3_600_000}h"
        diff < 604_800_000 -> "${diff / 86_400_000}d"
        else -> {
            val date = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
            date.format(java.util.Date(epochMs))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationActionSheet(
    conversation: UnifiedConversation.Mls,
    onDismiss: () -> Unit,
    onMute: () -> Unit,
    onMarkRead: () -> Unit,
    onLeave: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isMuted = conversation.isMuted
    val hasUnread = conversation.unreadCount > 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = conversation.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            ActionSheetRow(
                icon = if (isMuted) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                label = if (isMuted) "Unmute" else "Mute",
                onClick = onMute,
            )

            if (hasUnread) {
                ActionSheetRow(
                    icon = Icons.Default.MarkEmailRead,
                    label = "Mark as read",
                    onClick = onMarkRead,
                )
            }

            ActionSheetRow(
                icon = Icons.AutoMirrored.Filled.ExitToApp,
                label = if (conversation.isGroup) "Leave group" else "Leave conversation",
                onClick = onLeave,
                destructive = true,
            )
        }
    }
}

@Composable
private fun ActionSheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.onSurface

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = tint,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
        )
    }
}

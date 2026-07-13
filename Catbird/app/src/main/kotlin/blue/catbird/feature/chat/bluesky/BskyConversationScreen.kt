package blue.catbird.feature.chat.bluesky

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.theme.ReceivedBubbleShape
import blue.catbird.theme.SentBubbleShape
import blue.catbird.ui.components.AvatarImage
import kotlinx.coroutines.launch

private val SenderColors = listOf(
    0xFF6366F1, // Indigo
    0xFF14B8A6, // Teal
    0xFFF97316, // Orange
    0xFFEC4899, // Pink
    0xFF8B5CF6, // Violet
    0xFF06B6D4, // Cyan
    0xFFEAB308, // Yellow
    0xFFEF4444, // Red
).map { androidx.compose.ui.graphics.Color(it) }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BskyConversationScreen(
    onBack: () -> Unit,
    viewModel: BskyConversationViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var inputText by remember { mutableStateOf("") }
    var showOverflow by remember { mutableStateOf(false) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var showMembersSheet by remember { mutableStateOf(false) }
    // Message whose parent-reply chip was just tapped; briefly highlighted.
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    // Message currently showing its long-press context menu.
    var contextMenuMessageId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            kotlinx.coroutines.delay(1500)
            highlightedMessageId = null
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.startPolling()
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.stopPolling()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopPolling()
        }
    }

    LaunchedEffect(uiState.didLeave) {
        if (uiState.didLeave) {
            onBack()
        }
    }

    // Scroll to oldest detector
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo }
            .collect { visibleItems ->
                val lastVisibleItem = visibleItems.lastOrNull()
                if (lastVisibleItem != null && lastVisibleItem.index >= listState.layoutInfo.totalItemsCount - 5) {
                    viewModel.loadMore()
                }
            }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = uiState.conversationName,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        if (uiState.isGroup && uiState.memberCount > 0) {
                            Text(
                                text = "${uiState.memberCount} members",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showOverflow = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(
                            expanded = showOverflow,
                            onDismissRequest = { showOverflow = false },
                        ) {
                            if (uiState.isGroup) {
                                DropdownMenuItem(
                                    text = { Text("Members") },
                                    leadingIcon = { Icon(Icons.Default.People, contentDescription = null) },
                                    onClick = {
                                        showOverflow = false
                                        showMembersSheet = true
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (uiState.isMuted) "Unmute" else "Mute") },
                                leadingIcon = {
                                    Icon(
                                        if (uiState.isMuted) Icons.Default.Notifications
                                        else Icons.Default.NotificationsOff,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    showOverflow = false
                                    viewModel.toggleMute()
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (uiState.isGroup) "Leave group"
                                        else "Leave conversation",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ExitToApp,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    showOverflow = false
                                    showLeaveDialog = true
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column {
                uiState.replyTarget?.let { target ->
                    val replyName = uiState.members
                        .firstOrNull { it.did == target.senderDid }
                        ?.effectiveDisplayName
                        ?: if (target.isFromMe) "yourself" else target.senderDid.takeLast(12)
                    ReplyPreviewBar(
                        senderName = replyName,
                        preview = target.text,
                        onCancel = { viewModel.clearReplyTarget() },
                    )
                }
                MessageInputBar(
                    text = inputText,
                    onTextChange = { inputText = it },
                    onSend = {
                        viewModel.sendMessage(inputText)
                        inputText = ""
                    },
                )
            }
        },
        modifier = Modifier.imePadding(),
    ) { padding ->
        if (uiState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            val maxBubbleWidth = (LocalConfiguration.current.screenWidthDp * 0.80f).dp
            val messages = remember(uiState.messages) { uiState.messages.asReversed() }

            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 12.dp),
            ) {
                itemsIndexed(
                    messages,
                    key = { _, message -> message.id },
                    contentType = { _, message -> if (message.isDeleted) "deleted" else "message" },
                ) { index, message ->
                    val prevMessage = messages.getOrNull(index + 1) // +1 because reversed
                    val nextMessage = messages.getOrNull(index - 1)

                    val isSameSenderAsPrev = prevMessage != null &&
                        prevMessage.senderDid == message.senderDid &&
                        !prevMessage.isDeleted && !message.isDeleted

                    val isSameSenderAsNext = nextMessage != null &&
                        nextMessage.senderDid == message.senderDid &&
                        !nextMessage.isDeleted && !message.isDeleted

                    if (message.isDeleted) {
                        SystemMessage(text = "Message deleted")
                    } else {
                        val isFailed = uiState.failedMessageIds.contains(message.id)
                        val senderProfile = uiState.members.firstOrNull { it.did == message.senderDid }
                        val senderName = senderProfile?.effectiveDisplayName ?: message.senderDid.takeLast(12)

                        val repliedTo = message.repliedTo
                        val parentSenderName = repliedTo?.takeUnless { it.isUnavailable }?.let { rt ->
                            uiState.members.firstOrNull { it.did == rt.senderDid }
                                ?.effectiveDisplayName
                                ?: rt.senderDid.takeLast(12)
                        }

                        Box {
                            MessageBubble(
                                message = message,
                                maxWidth = maxBubbleWidth,
                                isGroup = uiState.isGroup,
                                showSenderName = uiState.isGroup && !message.isFromMe && !isSameSenderAsPrev,
                                senderName = senderName,
                                isFailed = isFailed,
                                isHighlighted = highlightedMessageId == message.id,
                                repliedToSenderName = parentSenderName,
                                onRetry = { viewModel.retrySendMessage(message.id) },
                                onLongPress = { contextMenuMessageId = message.id },
                                onQuotedParentClick = onParentClick@{
                                    val parentId = repliedTo?.id?.takeIf { it.isNotEmpty() }
                                        ?: return@onParentClick
                                    val targetIndex = messages.indexOfFirst { it.id == parentId }
                                    if (targetIndex >= 0) {
                                        highlightedMessageId = parentId
                                        coroutineScope.launch {
                                            listState.animateScrollToItem(targetIndex)
                                        }
                                    }
                                },
                            )

                            DropdownMenu(
                                expanded = contextMenuMessageId == message.id,
                                onDismissRequest = { contextMenuMessageId = null },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Reply") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.AutoMirrored.Filled.Reply,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        contextMenuMessageId = null
                                        viewModel.setReplyTarget(message)
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(if (isSameSenderAsNext && !message.isDeleted) 2.dp else 6.dp))
                }
            }
        }

        uiState.error?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .padding(8.dp)
                        .background(
                            MaterialTheme.colorScheme.errorContainer,
                            RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }

    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = {
                Text(if (uiState.isGroup) "Leave Group?" else "Leave Conversation?")
            },
            text = {
                Text("You'll no longer receive messages from this conversation.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLeaveDialog = false
                        viewModel.leaveConversation()
                    },
                ) {
                    Text("Leave", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showMembersSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showMembersSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
            ) {
                Text(
                    text = "Group Members",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                )

                uiState.members.forEach { member ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AvatarImage(
                            avatarUrl = member.avatarUrl,
                            displayName = member.effectiveDisplayName,
                            size = 40.dp,
                        )
                        Column {
                            Text(
                                text = member.effectiveDisplayName,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = "@${member.handle}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SystemMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

/** Compact quoted-parent chip rendered above a reply message's bubble. */
@Composable
private fun QuotedParentChip(
    repliedTo: BlueskyRepliedTo,
    senderName: String?,
    isOwn: Boolean,
    maxWidth: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val label = if (repliedTo.isUnavailable) "Original message unavailable"
    else (senderName ?: "Unknown")
    val preview = if (repliedTo.isUnavailable) "" else repliedTo.textPreview

    Box(
        modifier = Modifier
            .widthIn(max = maxWidth)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
            .clickable(enabled = !repliedTo.isUnavailable, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(if (preview.isNotBlank()) 28.dp else 16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
            )
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (repliedTo.isUnavailable) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    fontStyle = if (repliedTo.isUnavailable) FontStyle.Italic else FontStyle.Normal,
                    maxLines = 1,
                )
                if (preview.isNotBlank()) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Bar shown above the composer indicating the message being replied to. */
@Composable
private fun ReplyPreviewBar(
    senderName: String,
    preview: String,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Replying to $senderName",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onCancel) {
            Icon(Icons.Default.Close, contentDescription = "Cancel reply")
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: BlueskyMessage,
    maxWidth: androidx.compose.ui.unit.Dp,
    isGroup: Boolean,
    showSenderName: Boolean,
    senderName: String,
    isFailed: Boolean,
    isHighlighted: Boolean,
    repliedToSenderName: String?,
    onRetry: () -> Unit,
    onLongPress: () -> Unit,
    onQuotedParentClick: () -> Unit,
) {
    val isOwn = message.isFromMe
    val senderColor = remember(message.senderDid) {
        SenderColors[message.senderDid.hashCode().let { (it % SenderColors.size + SenderColors.size) % SenderColors.size }]
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
    ) {
        if (showSenderName) {
            Text(
                text = senderName,
                style = MaterialTheme.typography.labelMedium,
                color = senderColor,
                modifier = Modifier.padding(
                    start = if (!isOwn) 12.dp else 0.dp,
                    end = if (isOwn) 12.dp else 0.dp,
                    bottom = 2.dp,
                ),
            )
        }

        message.repliedTo?.let { repliedTo ->
            QuotedParentChip(
                repliedTo = repliedTo,
                senderName = repliedToSenderName,
                isOwn = isOwn,
                maxWidth = maxWidth,
                onClick = onQuotedParentClick,
            )
            Spacer(modifier = Modifier.height(2.dp))
        }

        val normalBg = if (isOwn) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant
        val bubbleBg by animateColorAsState(
            targetValue = if (isHighlighted) MaterialTheme.colorScheme.tertiaryContainer else normalBg,
            label = "bubbleHighlight",
        )

        Box(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .clip(if (isOwn) SentBubbleShape else ReceivedBubbleShape)
                .background(bubbleBg)
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongPress,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isOwn) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 4.dp),
        ) {
            Text(
                text = formatMessageTimestamp(message.sentAt.time),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )

            if (message.isPending) {
                if (isFailed) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Failed to send, tap to retry",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable(onClick = onRetry),
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageInputBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            placeholder = {
                Text(text = "Message")
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            ),
            singleLine = false,
            maxLines = 4,
        )

        FilledIconButton(
            onClick = onSend,
            enabled = text.isNotBlank(),
            modifier = Modifier.size(48.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            ),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
    }
}

private fun formatMessageTimestamp(epochMs: Long): String {
    val sdf = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(epochMs))
}

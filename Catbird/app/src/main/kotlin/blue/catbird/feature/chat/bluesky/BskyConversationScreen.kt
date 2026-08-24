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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import blue.catbird.data.chat.BskyConvoSession
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyReaction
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
    onNavigateToProfile: ((String) -> Unit)? = null,
    onNavigateToThread: ((String) -> Unit)? = null,
    viewModel: BskyConversationViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var inputText by remember { mutableStateOf(viewModel.getDraft()) }
    var showOverflow by remember { mutableStateOf(false) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var showMembersSheet by remember { mutableStateOf(false) }
    var showReportConvoDialog by remember { mutableStateOf(false) }
    var showAfterReportDialog by remember { mutableStateOf(false) }

    var selectedMessageForActions by remember { mutableStateOf<BlueskyMessage?>(null) }
    var selectedMessageForReactionsDetail by remember { mutableStateOf<BlueskyMessage?>(null) }
    var selectedMessageForReport by remember { mutableStateOf<BlueskyMessage?>(null) }
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            kotlinx.coroutines.delay(1500)
            highlightedMessageId = null
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.resume()
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.background(inputText)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.background(inputText)
        }
    }

    LaunchedEffect(uiState.didLeave) {
        if (uiState.didLeave) {
            onBack()
        }
    }

    // Scroll to oldest detector for pagination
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
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column(
                        modifier = Modifier.clickable {
                            if (!uiState.isGroup && uiState.otherMemberDid != null && onNavigateToProfile != null) {
                                onNavigateToProfile(uiState.otherMemberDid!!)
                            }
                        }
                    ) {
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
                            if (!uiState.isGroup && uiState.otherMemberDid != null && onNavigateToProfile != null) {
                                DropdownMenuItem(
                                    text = { Text("Go to profile") },
                                    onClick = {
                                        showOverflow = false
                                        onNavigateToProfile(uiState.otherMemberDid!!)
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
                                text = { Text("Report conversation") },
                                leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                                onClick = {
                                    showOverflow = false
                                    showReportConvoDialog = true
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
                // Connection or send failure banners
                if (uiState.busError) {
                    ErrorBanner(
                        text = "Connection lost — Tap to reconnect",
                        onClick = { viewModel.retryBus() },
                    )
                } else if (uiState.sendFailure == BskyConvoSession.SendFailure.RECOVERABLE) {
                    ErrorBanner(
                        text = "Message failed to send — Tap to retry",
                        onClick = { viewModel.retryFailedSends() },
                    )
                }

                // Staged embed preview
                uiState.stagedEmbed?.let { preview ->
                    StagedEmbedPreview(
                        preview = preview,
                        onRemove = { viewModel.clearStagedEmbed() },
                    )
                }

                // Reply target preview bar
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

                // Bottom area: Request Footer | Blocked Footer | MessageInputBar
                if (uiState.isRequest) {
                    RequestFooter(
                        onAccept = { viewModel.accept() },
                        onReject = { viewModel.reject() },
                        onBlock = {
                            viewModel.toggleBlockOtherMember()
                            viewModel.reject()
                        },
                        onReport = { showReportConvoDialog = true },
                    )
                } else if (uiState.blockedByMe || uiState.blockedMe) {
                    BlockedFooter(
                        blockedByMe = uiState.blockedByMe,
                        onUnblock = { viewModel.toggleBlockOtherMember() },
                        onLeave = { viewModel.leaveConversation() },
                    )
                } else {
                    MessageInputBar(
                        text = inputText,
                        graphemeCount = uiState.graphemeCount,
                        onTextChange = {
                            inputText = it
                            viewModel.onComposerTextChanged(it)
                        },
                        onSend = {
                            viewModel.sendMessage(inputText)
                            inputText = ""
                        },
                    )
                }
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
                        val senderProfile = uiState.members.firstOrNull { it.did == message.senderDid }
                        val senderName = senderProfile?.effectiveDisplayName ?: message.senderDid.takeLast(12)

                        val repliedTo = message.repliedTo
                        val parentSenderName = repliedTo?.takeUnless { it.isUnavailable }?.let { rt ->
                            uiState.members.firstOrNull { it.did == rt.senderDid }
                                ?.effectiveDisplayName
                                ?: rt.senderDid.takeLast(12)
                        }

                        MessageBubble(
                            message = message,
                            myDid = viewModel.session.myDid,
                            maxWidth = maxBubbleWidth,
                            showSenderName = uiState.isGroup && !message.isFromMe && !isSameSenderAsPrev,
                            senderName = senderName,
                            isHighlighted = highlightedMessageId == message.id,
                            repliedToSenderName = parentSenderName,
                            onLongPress = { selectedMessageForActions = message },
                            onToggleReaction = { emoji -> viewModel.toggleReaction(message.id, emoji) },
                            onShowReactionsDetail = { selectedMessageForReactionsDetail = message },
                            onPostEmbedClick = { uri -> onNavigateToThread?.invoke(uri) },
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
                    }

                    Spacer(Modifier.height(if (isSameSenderAsNext && !message.isDeleted) 2.dp else 6.dp))
                }
            }
        }
    }

    // Message context actions sheet
    selectedMessageForActions?.let { msg ->
        MessageActionsSheet(
            message = msg,
            isRequest = uiState.isRequest,
            onDismiss = { selectedMessageForActions = null },
            onReact = { emoji -> viewModel.toggleReaction(msg.id, emoji) },
            onReply = { viewModel.setReplyTarget(msg) },
            onDeleteForSelf = { viewModel.deleteMessage(msg.id) },
            onReport = { selectedMessageForReport = msg },
        )
    }

    // Reactions detail sheet
    selectedMessageForReactionsDetail?.let { msg ->
        ReactionsDetailSheet(
            reactions = msg.reactions,
            members = uiState.members,
            onDismiss = { selectedMessageForReactionsDetail = null },
        )
    }

    // Report message dialog
    selectedMessageForReport?.let { msg ->
        ReportMessageDialog(
            title = "Report Message",
            onDismiss = { selectedMessageForReport = null },
            onSubmit = { reasonType, details ->
                selectedMessageForReport = null
                viewModel.reportMessage(msg.id, reasonType, details)
                showAfterReportDialog = true
            },
        )
    }

    // Report conversation dialog
    if (showReportConvoDialog) {
        ReportMessageDialog(
            title = "Report Conversation",
            onDismiss = { showReportConvoDialog = false },
            onSubmit = { reasonType, details ->
                showReportConvoDialog = false
                viewModel.reportConversation(reasonType, details)
                showAfterReportDialog = true
            },
        )
    }

    if (showAfterReportDialog) {
        AfterReportDialog(
            onDismiss = { showAfterReportDialog = false },
            onBlock = { viewModel.toggleBlockOtherMember() },
            onLeave = { viewModel.leaveConversation() },
        )
    }

    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = {
                Text(if (uiState.isGroup) "Leave Group?" else "Leave Conversation?")
            },
            text = {
                Text("Your messages will be deleted for you, but not for the other participant.")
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
private fun ErrorBanner(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun RequestFooter(
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onBlock: () -> Unit,
    onReport: () -> Unit,
) {
    var showRejectMenu by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onAccept,
            modifier = Modifier.weight(1f),
        ) {
            Text("Accept")
        }

        Box(modifier = Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { showRejectMenu = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reject")
            }

            DropdownMenu(
                expanded = showRejectMenu,
                onDismissRequest = { showRejectMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Delete for me") },
                    onClick = {
                        showRejectMenu = false
                        onReject()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Block account", color = MaterialTheme.colorScheme.error) },
                    onClick = {
                        showRejectMenu = false
                        onBlock()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Report") },
                    onClick = {
                        showRejectMenu = false
                        onReport()
                    },
                )
            }
        }
    }
}

@Composable
private fun BlockedFooter(
    blockedByMe: Boolean,
    onUnblock: () -> Unit,
    onLeave: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "You can read chat history but can't send new messages.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (blockedByMe) {
                Button(onClick = onUnblock) {
                    Text("Unblock")
                }
            }
            OutlinedButton(onClick = onLeave) {
                Text("Leave Chat")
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
    myDid: String,
    maxWidth: androidx.compose.ui.unit.Dp,
    showSenderName: Boolean,
    senderName: String,
    isHighlighted: Boolean,
    repliedToSenderName: String?,
    onLongPress: () -> Unit,
    onToggleReaction: (String) -> Unit,
    onShowReactionsDetail: () -> Unit,
    onPostEmbedClick: (String) -> Unit,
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
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (message.text.isNotBlank()) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isOwn) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                message.embed?.let { embed ->
                    MessageEmbedCard(
                        embed = embed,
                        onPostClick = onPostEmbedClick,
                    )
                }
            }
        }

        // Reaction chips row
        ReactionChipsRow(
            message = message,
            myDid = myDid,
            onToggle = onToggleReaction,
            onShowDetail = onShowReactionsDetail,
            modifier = Modifier.widthIn(max = maxWidth),
        )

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
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.dp,
                )
            }
        }
    }
}

@Composable
private fun MessageInputBar(
    text: String,
    graphemeCount: Int,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val isOverLimit = graphemeCount > 1000
    val showCounter = graphemeCount >= 900

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                placeholder = {
                    Text(text = "Message")
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                ),
                singleLine = false,
                maxLines = 4,
            )

            if (showCounter) {
                Text(
                    text = "$graphemeCount/1000",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isOverLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(end = 12.dp, top = 2.dp),
                )
            }
        }

        FilledIconButton(
            onClick = onSend,
            enabled = text.isNotBlank() && !isOverLimit,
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

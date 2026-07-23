package blue.catbird.ui.conversation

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.conversation.components.SystemMessageView
import blue.catbird.ui.theme.CatbirdTheme
import java.util.Date

/**
 * Conversation detail screen
 *
 * Displays messages in a conversation with real-time updates, message input,
 * and comprehensive error handling.
 *
 * Features:
 * - Message list with date separators
 * - Real-time message delivery via SSE
 * - Typing indicators
 * - Message input with send button
 * - Pull-to-refresh
 * - Infinite scroll (load more messages)
 * - Error states with retry
 * - Loading states for decryption
 * - Auto-scroll to bottom on new messages
 *
 * @param conversationId ID of the conversation to display
 * @param onNavigateBack Callback when back button is pressed
 * @param viewModel ViewModel for this screen (injected by Hilt)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailScreen(
    conversationId: String,
    onNavigateBack: () -> Unit,
    onNavigateToGroupDetail: (String) -> Unit = {},
    viewModel: ConversationDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val linkPreviews by viewModel.linkPreviews.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val spacing = CatbirdTheme.spacing
    var showAddMemberDialog by remember { mutableStateOf(false) }
    var reactionDetailsMessageId by remember { mutableStateOf<String?>(null) }
    var showPostPicker by remember { mutableStateOf(false) }

    // Show error in snackbar
    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            val result = snackbarHostState.showSnackbar(
                message = error.message,
                actionLabel = if (error.retryable) "Retry" else null,
                withDismissAction = true
            )
            if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                // Retry action based on error type
                when (error) {
                    is ErrorState.LoadMessagesFailed -> viewModel.loadMessages()
                    is ErrorState.SendMessageFailed -> {
                        // Already handled by retry button on message
                    }
                    else -> viewModel.refresh()
                }
            }
            viewModel.clearError()
        }
    }

    // Auto-scroll to bottom on new messages (when user is near bottom).
    // The LazyColumn uses reverseLayout = true, so index 0 is the newest message
    // (visually at the bottom). "Near bottom" means the first visible item is
    // close to index 0.
    val isNearBottom by remember {
        derivedStateOf {
            val firstVisibleIndex = listState.firstVisibleItemIndex
            firstVisibleIndex <= 2
        }
    }

    LaunchedEffect(uiState.messageGroups.size) {
        if (isNearBottom && uiState.messageGroups.isNotEmpty()) {
            // Index 0 = newest message in a reverseLayout list
            listState.animateScrollToItem(index = 0)
        }
    }

    Scaffold(
        topBar = {
            ConversationDetailTopBar(
                title = uiState.displayTitle,
                subtitle = getSubtitle(uiState),
                onNavigateBack = onNavigateBack,
                onRefresh = { viewModel.refresh() },
                onAddMember = { showAddMemberDialog = true },
                onTitleClick = { onNavigateToGroupDetail(conversationId) }
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        },
        modifier = Modifier.imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) { padding ->
        CatbirdContentPane(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            maxWidth = 960.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
            ) {
                if (uiState.connectionState == ConnectionState.Error) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = spacing.screenHorizontal,
                                vertical = spacing.xSmall,
                            )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = spacing.large,
                                    vertical = spacing.small,
                                )
                        ) {
                            Text(
                                text = "Connection lost — messages may be delayed",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { viewModel.reconnectEventStream() }
                            ) {
                                Text(
                                    text = "Reconnect",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when {
                        uiState.isLoading && !uiState.hasMessages -> {
                            LoadingState(
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        uiState.error != null && !uiState.hasMessages -> {
                            ErrorState(
                                error = uiState.error!!,
                                onRetry = { viewModel.loadMessages() },
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        !uiState.hasMessages -> {
                            EmptyState(
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        else -> {
                            PullToRefreshBox(
                                isRefreshing = uiState.isRefreshing,
                                onRefresh = { viewModel.refresh() },
                                state = rememberPullToRefreshState(),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                MessageList(
                                    uiState = uiState,
                                    listState = listState,
                                    imageCache = viewModel.imageCache,
                                    linkPreviews = linkPreviews,
                                    onRetryMessage = { messageId ->
                                        viewModel.retryFailedMessage(messageId)
                                    },
                                    onDeleteMessage = { messageId ->
                                        // TODO: Implement message deletion
                                    },
                                    onToggleReaction = { messageId, emoji ->
                                        viewModel.toggleReaction(messageId, emoji)
                                    },
                                    onShowReactionDetails = { messageId ->
                                        reactionDetailsMessageId = messageId
                                    },
                                    onRetryOptimistic = { localId ->
                                        viewModel.retryOptimisticMessage(localId)
                                    },
                                    onDismissOptimistic = { localId ->
                                        viewModel.dismissFailedMessage(localId)
                                    },
                                    onLoadMore = {
                                        viewModel.loadMoreMessages()
                                    }
                                )
                            }
                        }
                    }
                }

                if (uiState.typingIndicator !is TypingIndicatorState.None) {
                    TypingIndicatorBubble(
                        typingState = uiState.typingIndicator
                    )
                }

                if (uiState.selectedImageUri != null) {
                    ImagePreviewBar(
                        uri = uiState.selectedImageUri,
                        isUploading = uiState.isUploadingImage,
                        onRemove = { viewModel.clearSelectedImage() }
                    )
                }

                if (uiState.selectedPostEmbed != null) {
                    PostEmbedPreviewBar(
                        post = uiState.selectedPostEmbed!!,
                        onRemove = { viewModel.clearPostEmbed() }
                    )
                }

                MessageInputField(
                    value = uiState.messageInput,
                    onValueChange = { viewModel.updateMessageInput(it) },
                    onSend = {
                        viewModel.sendMessage(uiState.messageInput)
                    },
                    onImageSelected = { uri -> viewModel.onImageSelected(uri) },
                    onEmbedPost = { showPostPicker = true },
                    enabled = uiState.isMessageComposerEnabled,
                    canSend = uiState.canSendMessage,
                    placeholderText = "Message...",
                    isSending = uiState.isSending || uiState.isUploadingImage,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showAddMemberDialog) {
        AddMemberDialog(
            onDismiss = { showAddMemberDialog = false },
            onAddMember = { did ->
                viewModel.addMembers(listOf(did))
                showAddMemberDialog = false
            }
        )
    }

    if (showPostPicker) {
        blue.catbird.ui.conversation.components.PostPickerSheet(
            onPostSelected = { post ->
                viewModel.onPostEmbedSelected(post)
                showPostPicker = false
            },
            onDismiss = { showPostPicker = false },
            onSearch = { query -> viewModel.searchPosts(query) },
            onResolveUrl = { url -> viewModel.resolvePostUrl(url) }
        )
    }

    // Reaction details bottom sheet
    reactionDetailsMessageId?.let { messageId ->
        val summaries = uiState.reactionsMap[messageId] ?: emptyList()
        val syntheticEntities = summaries.flatMap { summary ->
            summary.reactors.map { did ->
                blue.catbird.data.local.db.entity.ReactionEntity(
                    messageId = messageId,
                    conversationId = conversationId,
                    senderDid = did,
                    emoji = summary.emoji,
                    action = "add",
                    createdAt = java.util.Date()
                )
            }
        }
        blue.catbird.ui.conversation.components.ReactionDetailsSheet(
            reactions = syntheticEntities,
            members = uiState.members,
            currentUserDid = uiState.currentUserDid,
            onRemoveReaction = { emoji ->
                viewModel.toggleReaction(messageId, emoji)
            },
            onDismiss = { reactionDetailsMessageId = null }
        )
    }
}

/**
 * Top app bar for conversation detail screen
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationDetailTopBar(
    title: String,
    subtitle: String?,
    onNavigateBack: () -> Unit,
    onRefresh: () -> Unit,
    onAddMember: () -> Unit,
    onTitleClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showMenu by remember { mutableStateOf(false) }

    CatbirdTopAppBar(
        title = title,
        centerAligned = false,
        titleContent = {
            Column(
                modifier = Modifier.clickable(onClick = onTitleClick)
            ) {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back"
                )
            }
        },
        actions = {
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh"
                )
            }
            IconButton(onClick = { showMenu = !showMenu }) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "More options"
                )
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Add Member") },
                    onClick = {
                        showMenu = false
                        onAddMember()
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.PersonAdd,
                            contentDescription = null
                        )
                    }
                )
            }
        },
        modifier = modifier
    )
}

/**
 * Get subtitle text based on connection state and member count
 */
private fun getSubtitle(uiState: ConversationDetailUiState): String? {
    return when {
        uiState.connectionState == ConnectionState.Connecting -> "Connecting..."
        uiState.connectionState == ConnectionState.Reconnecting -> "Reconnecting..."
        uiState.connectionState == ConnectionState.Error -> "Connection lost"
        uiState.members.size > 2 -> "${uiState.members.size} members"
        else -> null
    }
}

/**
 * Message list with date separators and infinite scroll
 */
@Composable
private fun MessageList(
    uiState: ConversationDetailUiState,
    listState: LazyListState,
    imageCache: blue.catbird.services.mls.MLSImageCache,
    linkPreviews: Map<String, blue.catbird.services.mls.LinkPreview> = emptyMap(),
    onRetryMessage: (String) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onToggleReaction: (String, String) -> Unit,
    onShowReactionDetails: (String) -> Unit,
    onRetryOptimistic: (String) -> Unit,
    onDismissOptimistic: (String) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isGroupConversation = uiState.members.size > 2
    val spacing = CatbirdTheme.spacing

    // Trigger load more when scrolling near top
    val shouldLoadMore by remember {
        derivedStateOf {
            val firstVisibleItem = listState.firstVisibleItemIndex
            firstVisibleItem < 5 && uiState.hasMoreMessages && !uiState.isLoadingMore
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }

    LazyColumn(
        state = listState,
        reverseLayout = true, // Start from bottom
        contentPadding = PaddingValues(vertical = spacing.small),
        modifier = modifier.fillMaxSize()
    ) {
        // Messages (grouped by date)
        uiState.messageGroups.reversed().forEach { group ->
            items(
                items = group.messages.reversed(),
                key = { message -> message.messageId }
            ) { message ->
                if (message.isSystemMessage) {
                    SystemMessageView(
                        systemMessageType = message.systemMessageType!!,
                        actorDisplayName = message.actorDisplayName,
                        targetDisplayName = message.targetDisplayName
                    )
                } else {
                    val messageWithReactions = message.copy(
                        reactions = uiState.reactionsMap[message.messageId] ?: emptyList()
                    )
                    MessageBubble(
                        message = messageWithReactions,
                        isGroupConversation = isGroupConversation,
                        onRetry = onRetryMessage,
                        onDelete = onDeleteMessage,
                        onToggleReaction = onToggleReaction,
                        onShowReactionDetails = onShowReactionDetails,
                        onRetryOptimistic = onRetryOptimistic,
                        onDismissOptimistic = onDismissOptimistic,
                        imageCache = imageCache,
                        linkPreview = linkPreviews[message.messageId]
                    )
                }
            }

            // Date separator
            item(key = "date_${group.date.time}") {
                DateSeparator(dateText = group.dateHeader)
            }
        }

        // Loading more indicator
        if (uiState.isLoadingMore) {
            item(key = "loading_more") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(spacing.large),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

/**
 * Calculate total items in LazyColumn (for auto-scroll)
 */
private fun calculateTotalItems(uiState: ConversationDetailUiState): Int {
    var count = 0
    uiState.messageGroups.forEach { group ->
        count += group.messages.size + 1 // +1 for date separator
    }
    if (uiState.isLoadingMore) {
        count += 1 // Loading indicator
    }
    return count
}

/**
 * Message input field with send button
 */
@Composable
private fun MessageInputField(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onImageSelected: (android.net.Uri) -> Unit,
    onEmbedPost: () -> Unit = {},
    enabled: Boolean,
    canSend: Boolean,
    placeholderText: String,
    isSending: Boolean,
    modifier: Modifier = Modifier
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val spacing = CatbirdTheme.spacing

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level2,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.small, vertical = spacing.small)
        ) {
            // Image picker button
            blue.catbird.ui.conversation.components.ImagePickerButton(
                onImageSelected = onImageSelected,
                enabled = enabled && !isSending,
                modifier = Modifier
                    .size(48.dp)
                    .align(Alignment.CenterVertically)
            )

            // Embed post button
            IconButton(
                onClick = onEmbedPost,
                enabled = enabled && !isSending,
                modifier = Modifier
                    .size(40.dp)
                    .align(Alignment.CenterVertically)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Embed Post",
                    modifier = Modifier.size(20.dp)
                )
            }

            CatbirdTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = { Text(placeholderText) },
                enabled = enabled && !isSending,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Send
                ),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (canSend && !isSending) {
                            onSend()
                            keyboardController?.hide()
                        }
                    }
                ),
                minLines = 1,
                maxLines = 4,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = spacing.small)
            )

            // Send button
            IconButton(
                onClick = {
                    onSend()
                    keyboardController?.hide()
                },
                enabled = canSend && !isSending,
                modifier = Modifier
                    .size(48.dp)
                    .align(Alignment.CenterVertically)
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send message",
                        tint = if (canSend && !isSending) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        }
                    )
                }
            }
        }
    }
}

/**
 * Loading state for initial load
 */
@Composable
private fun LoadingState(
    modifier: Modifier = Modifier
) {
    LoadingView(
        modifier = modifier.fillMaxSize(),
        message = "Loading messages…",
    )
}

/**
 * Error state with retry button
 */
@Composable
private fun ErrorState(
    error: ErrorState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    ErrorStateView(
        message = error.message,
        modifier = modifier.fillMaxSize(),
        onRetry = if (error.retryable) onRetry else null,
    )
}

/**
 * Empty state when no messages
 */
@Composable
private fun EmptyState(
    modifier: Modifier = Modifier
) {
    EmptyStateView(
        title = "No messages yet",
        subtitle = "Send a message to start the conversation.",
        modifier = modifier.fillMaxSize(),
    )
}
@Composable
private fun AddMemberDialog(
    onDismiss: () -> Unit,
    onAddMember: (String) -> Unit
) {
    var did by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Member") },
        text = {
            Column {
                Text("Enter the DID of the user you want to add.")
                Spacer(modifier = Modifier.height(CatbirdTheme.spacing.small))
                CatbirdTextField(
                    value = did,
                    onValueChange = { did = it },
                    label = { Text("User DID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAddMember(did) },
                enabled = did.isNotBlank()
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Preview bar showing a thumbnail of the selected image with a remove button.
 */
@Composable
private fun ImagePreviewBar(
    uri: android.net.Uri?,
    isUploading: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (uri == null) return
    val spacing = CatbirdTheme.spacing

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.medium, vertical = spacing.small)
        ) {
            coil.compose.AsyncImage(
                model = uri,
                contentDescription = "Selected image",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .padding(end = 0.dp)
            )

            Spacer(modifier = Modifier.width(spacing.medium))

            if (isUploading) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(spacing.small))
                Text("Uploading...", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Image attached", style = MaterialTheme.typography.bodySmall)
            }

            Spacer(modifier = Modifier.weight(1f))

            if (!isUploading) {
                IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove image",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Preview bar showing a compact post embed with a remove button.
 */
@Composable
private fun PostEmbedPreviewBar(
    post: blue.catbird.services.mls.PostEmbed,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = CatbirdTheme.spacing

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.medium, vertical = spacing.small)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = post.authorDisplayName ?: "@${post.authorHandle}",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = post.text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove post embed",
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

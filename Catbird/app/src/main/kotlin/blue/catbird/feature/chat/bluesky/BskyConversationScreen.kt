package blue.catbird.feature.chat.bluesky

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.chat.BskyConvoSession
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.feature.chat.ChatBubbleText
import blue.catbird.feature.chat.ChatCompositionProbe
import blue.catbird.feature.chat.LocalChatCompositionProbe
import blue.catbird.feature.chat.calculateChatBubbleMaxWidth
import blue.catbird.feature.chat.components.ChatMessageActionsSheet
import blue.catbird.feature.chat.components.ChatMessageBubbleShell
import blue.catbird.feature.chat.components.ConversationLifecycleDraftEffect
import blue.catbird.feature.chat.components.IncomingMessageFeedbackEffect
import blue.catbird.feature.chat.components.ReplyPreviewBar
import blue.catbird.feature.chat.components.ReverseListPaginationEffect
import blue.catbird.feature.chat.components.SystemMessage
import blue.catbird.feature.chat.components.TypingIndicatorBubble
import blue.catbird.feature.chat.components.nestedScaffoldImePadding
import blue.catbird.feature.chat.components.rememberConversationViewModel
import blue.catbird.feature.chat.components.senderColorForDid
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.findFragmentActivity
import blue.catbird.security.rememberBiometricAuthManager
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.MentionSuggestion
import blue.catbird.ui.components.MentionSuggestionsState
import blue.catbird.ui.components.MentionSuggestionsStrip
import blue.catbird.ui.components.applyMentionReplacement
import blue.catbird.ui.components.handleMentionKeyEvent
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.security.AppLockOverlay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BskyConversationScreen(
    convoId: String = "",
    pendingEmbedUri: String? = null,
    showBackButton: Boolean = true,
    onBack: () -> Unit,
    onNavigateToProfile: ((String) -> Unit)? = null,
    onNavigateToThread: ((String) -> Unit)? = null,
    onNavigateToFeed: ((String) -> Unit)? = null,
    onNavigateToList: ((String) -> Unit)? = null,
    onNavigateToStarterPack: ((String) -> Unit)? = null,
    viewModel: BskyConversationViewModel =
        rememberConversationViewModel(
            keyPrefix = "bsky_",
            conversationId = convoId,
            "convoId" to convoId,
            "pendingEmbedUri" to pendingEmbedUri,
        ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberSaveable(convoId, saver = LazyListState.Saver) { LazyListState() }
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showOverflow by rememberSaveable { mutableStateOf(false) }
    var pendingDestructiveAction by rememberSaveable { mutableStateOf<PendingDestructiveAction?>(null) }
    var showBlockDialog by rememberSaveable { mutableStateOf(false) }
    var showMembersSheet by rememberSaveable { mutableStateOf(false) }
    var showReportConvoDialog by rememberSaveable { mutableStateOf(false) }
    var showAfterReportDialog by rememberSaveable { mutableStateOf(false) }

    var selectedMessageForActionsId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedMessageForReactionsDetailId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedMessageForReportId by rememberSaveable { mutableStateOf<String?>(null) }
    var highlightedMessageId by rememberSaveable { mutableStateOf<String?>(null) }

    // Indexed once per message/member list change, not scanned per keystroke or per row.
    val messagesById = remember(uiState.messages) { uiState.messages.associateBy { it.id } }
    val membersByDid = remember(uiState.members) { uiState.members.associateBy { it.did } }
    val selectedMessageForActions = selectedMessageForActionsId?.let { messagesById[it] }
    val selectedMessageForReactionsDetail = selectedMessageForReactionsDetailId?.let { messagesById[it] }
    val selectedMessageForReport = selectedMessageForReportId?.let { messagesById[it] }
    LocalChatCompositionProbe.current?.let { probe -> SideEffect { probe(ChatCompositionProbe.SCREEN_ROOT) } }

    val context = LocalContext.current
    val view = LocalView.current
    val feedback = rememberCatbirdFeedback()
    val biometricAuthManager = rememberBiometricAuthManager()
    val isChatUnlocked by (biometricAuthManager?.isChatUnlocked ?: remember { MutableStateFlow(false) })
        .collectAsStateWithLifecycle()
    val isConversationLocked =
        !isChatUnlocked && biometricAuthManager?.isConversationLocked(convoId, isMls = false) == true
    var isAuthenticatingUnlock by remember { mutableStateOf(false) }

    val triggerChatUnlock: () -> Unit = {
        val activity = context.findFragmentActivity()
        if (activity != null && !isAuthenticatingUnlock) {
            isAuthenticatingUnlock = true
            coroutineScope.launch {
                try {
                    val result =
                        BiometricPromptHelper.authenticate(
                            activity = activity,
                            title = "Unlock chat",
                            subtitle = "Confirm biometric or device credential",
                        )
                    if (result is BiometricPromptHelper.AuthResult.Success) {
                        biometricAuthManager?.unlockChat()
                    }
                } finally {
                    isAuthenticatingUnlock = false
                }
            }
        }
    }

    LaunchedEffect(isConversationLocked, convoId) {
        if (isConversationLocked) {
            triggerChatUnlock()
        }
    }

    if (isConversationLocked) {
        AppLockOverlay(onUnlockClick = triggerChatUnlock)
        return
    }
    IncomingMessageFeedbackEffect(
        conversationId = convoId,
        messages = uiState.messages,
        isLoading = uiState.isLoading,
        messageId = { it.id },
        messageTimestampMs = { it.sentAt.time },
        isIncomingAlertable = { !it.isFromMe && !it.isDeleted && !it.isPending },
        feedback = feedback,
        view = view,
    )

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

    // The draft is persisted synchronously on every keystroke (onComposerTextChanged), so the
    // root reads it from the ViewModel here instead of observing the composer text state.
    ConversationLifecycleDraftEffect(
        onResume = viewModel::resume,
        onBackground = viewModel::background,
        getDraft = viewModel::getDraft,
    )

    LaunchedEffect(uiState.didLeave) {
        if (uiState.didLeave) {
            onBack()
        }
    }

    // Scroll to oldest detector for pagination
    ReverseListPaginationEffect(
        listState = listState,
        onLoadOlder = viewModel::loadMore,
    )

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = {
                    Column(
                        modifier =
                            Modifier.clickable {
                                if (!uiState.isGroup && uiState.otherMemberDid != null && onNavigateToProfile != null) {
                                    onNavigateToProfile(uiState.otherMemberDid!!)
                                }
                            },
                    ) {
                        Text(
                            text = uiState.conversationName,
                            style = topBarInlineTitleStyle(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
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
                            shape = RoundedCornerShape(18.dp),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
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
                                        if (uiState.isMuted) {
                                            Icons.Default.Notifications
                                        } else {
                                            Icons.Default.NotificationsOff
                                        },
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    showOverflow = false
                                    viewModel.toggleMute()
                                },
                            )
                            if (!uiState.isGroup && uiState.otherMemberDid != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (uiState.blockedByMe) "Unblock account" else "Block account",
                                            color =
                                                if (uiState.blockedByMe) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.error
                                                },
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Block,
                                            contentDescription = null,
                                            tint =
                                                if (uiState.blockedByMe) {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                } else {
                                                    MaterialTheme.colorScheme.error
                                                },
                                        )
                                    },
                                    onClick = {
                                        showOverflow = false
                                        if (uiState.blockedByMe) {
                                            viewModel.toggleBlockOtherMember()
                                        } else {
                                            showBlockDialog = true
                                        }
                                    },
                                )
                            }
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
                                        if (uiState.isGroup) {
                                            "Leave group"
                                        } else {
                                            "Leave conversation"
                                        },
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
                                    pendingDestructiveAction = PendingDestructiveAction.LeaveConversation
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(
                modifier =
                    Modifier
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                        ).navigationBarsPadding(),
            ) {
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
                    val replyName =
                        membersByDid[target.senderDid]
                            ?.effectiveDisplayName
                            ?: if (target.isFromMe) "yourself" else target.senderDid.takeLast(12)
                    ReplyPreviewBar(
                        senderName = replyName,
                        preview = target.text,
                        onCancel = { viewModel.clearReplyTarget() },
                    )
                }

                // Typing indicator bubble
                TypingIndicatorBubble(typingState = uiState.typingState)

                // Bottom area: Request Footer | Blocked Footer | MessageInputBar
                if (uiState.isRequest) {
                    RequestFooter(
                        onAccept = { viewModel.accept() },
                        onReject = { pendingDestructiveAction = PendingDestructiveAction.RejectRequest },
                        onBlock = { pendingDestructiveAction = PendingDestructiveAction.BlockAndRejectRequest },
                        onReport = { showReportConvoDialog = true },
                    )
                } else if (uiState.blockedByMe || uiState.blockedMe) {
                    BlockedFooter(
                        blockedByMe = uiState.blockedByMe,
                        onUnblock = { viewModel.toggleBlockOtherMember() },
                        onLeave = { pendingDestructiveAction = PendingDestructiveAction.LeaveConversation },
                    )
                } else {
                    BskyComposerSection(
                        convoId = convoId,
                        initialDraft = viewModel::getDraft,
                        hasStagedEmbed = uiState.stagedEmbed != null,
                        mentionStateFlow = viewModel.mentionState,
                        onValueChange = viewModel::onComposerValueChanged,
                        onMentionSelected = viewModel::onMentionSelected,
                        onDismissMentions = viewModel::dismissMentions,
                        onSend = { text ->
                            if (text.isNotBlank() || uiState.stagedEmbed != null) {
                                feedback.play(FeedbackMoment.MESSAGE_SENT, view = view)
                            }
                            viewModel.sendMessage(text)
                        },
                    )
                }
            }
        },
        modifier = Modifier.nestedScaffoldImePadding(),
    ) { padding ->
        if (uiState.isLoading) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
            ) {
                val maxBubbleWidth = calculateChatBubbleMaxWidth(maxWidth)
                val messages = remember(uiState.messages) { uiState.messages.asReversed() }

                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                ) {
                    itemsIndexed(
                        messages,
                        key = { _, message -> message.id },
                        contentType = { _, message -> if (message.isDeleted) "deleted" else "message" },
                    ) { index, message ->
                        LocalChatCompositionProbe.current?.let { probe ->
                            SideEffect { probe(ChatCompositionProbe.MESSAGE_ROW) }
                        }
                        val prevMessage = messages.getOrNull(index + 1) // +1 because reversed
                        val nextMessage = messages.getOrNull(index - 1)

                        val isSameSenderAsPrev =
                            prevMessage != null &&
                                prevMessage.senderDid == message.senderDid &&
                                !prevMessage.isDeleted &&
                                !message.isDeleted

                        val isSameSenderAsNext =
                            nextMessage != null &&
                                nextMessage.senderDid == message.senderDid &&
                                !nextMessage.isDeleted &&
                                !message.isDeleted

                        if (message.isDeleted) {
                            SystemMessage(text = "Message deleted")
                        } else {
                            val senderProfile = membersByDid[message.senderDid]
                            val senderName = senderProfile?.effectiveDisplayName ?: message.senderDid.takeLast(12)

                            val repliedTo = message.repliedTo
                            val parentSenderName =
                                repliedTo?.takeUnless { it.isUnavailable }?.let { rt ->
                                    membersByDid[rt.senderDid]
                                        ?.effectiveDisplayName
                                        ?: rt.senderDid.takeLast(12)
                                }

                            val uriHandler = LocalUriHandler.current
                            MessageBubble(
                                message = message,
                                myDid = viewModel.session.myDid,
                                maxWidth = maxBubbleWidth,
                                showSenderName = uiState.isGroup && !message.isFromMe && !isSameSenderAsPrev,
                                senderName = senderName,
                                isHighlighted = highlightedMessageId == message.id,
                                repliedToSenderName = parentSenderName,
                                onLongPress = { selectedMessageForActionsId = message.id },
                                onRetrySend = { messageId -> viewModel.retryMessage(messageId) },
                                onToggleReaction = { emoji -> viewModel.toggleReaction(message.id, emoji) },
                                onShowReactionsDetail = { selectedMessageForReactionsDetailId = message.id },
                                onPostEmbedClick = { uri -> onNavigateToThread?.invoke(uri) },
                                onFeedEmbedClick = { uri -> onNavigateToFeed?.invoke(uri) },
                                onListEmbedClick = { uri -> onNavigateToList?.invoke(uri) },
                                onLabelerEmbedClick = { did -> onNavigateToProfile?.invoke(did) },
                                onStarterPackEmbedClick = { uri -> onNavigateToStarterPack?.invoke(uri) },
                                onGroupInviteEmbedClick = { url -> runCatching { uriHandler.openUri(url) } },
                                onQuotedParentClick = onParentClick@{
                                    val parentId =
                                        repliedTo?.id?.takeIf { it.isNotEmpty() }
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
    }

    // Message context actions sheet
    selectedMessageForActions?.let { msg ->
        val isUnsettled = msg.isPending || msg.deliveryStatus != MessageDeliveryStatus.DELIVERED
        ChatMessageActionsSheet(
            copyableText = msg.text.takeIf { it.isNotBlank() },
            canReact = !uiState.isRequest && !msg.isDeleted && !isUnsettled,
            canReply = !msg.isDeleted && !isUnsettled,
            onDismiss = { selectedMessageForActionsId = null },
            onReact = { emoji -> viewModel.toggleReaction(msg.id, emoji) },
            onReply = { viewModel.setReplyTarget(msg) },
            onDeleteForSelf =
                if (!isUnsettled) {
                    { pendingDestructiveAction = PendingDestructiveAction.DeleteMessage(msg.id) }
                } else {
                    null
                },
            onReport = if (!isUnsettled && !msg.isFromMe) ({ selectedMessageForReportId = msg.id }) else null,
        )
    }

    // Reactions detail sheet
    selectedMessageForReactionsDetail?.let { msg ->
        ReactionsDetailSheet(
            reactions = msg.reactions,
            members = uiState.members,
            onDismiss = { selectedMessageForReactionsDetailId = null },
        )
    }

    // Report message dialog
    selectedMessageForReport?.let { msg ->
        ReportMessageDialog(
            title = "Report Message",
            onDismiss = { selectedMessageForReportId = null },
            onSubmit = { reasonType, details ->
                selectedMessageForReportId = null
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

    if (showBlockDialog && !uiState.isGroup && uiState.otherMemberDid != null) {
        AlertDialog(
            onDismissRequest = { showBlockDialog = false },
            title = {
                Text(
                    if (uiState.conversationName.isNotBlank()) {
                        "Block ${uiState.conversationName}?"
                    } else {
                        "Block Account?"
                    },
                )
            },
            text = {
                Text("Blocked accounts cannot message you, reply to your posts, or view your profile.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBlockDialog = false
                        viewModel.toggleBlockOtherMember()
                    },
                ) {
                    Text("Block", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    pendingDestructiveAction?.let { action ->
        DestructiveActionConfirmationDialog(
            action = action,
            isGroup = uiState.isGroup,
            onDismiss = { pendingDestructiveAction = null },
            onConfirm = { confirmed ->
                pendingDestructiveAction = null
                when (confirmed) {
                    PendingDestructiveAction.LeaveConversation -> viewModel.leaveConversation()
                    PendingDestructiveAction.RejectRequest -> viewModel.reject()
                    PendingDestructiveAction.BlockAndRejectRequest -> viewModel.blockAndReject()
                    is PendingDestructiveAction.DeleteMessage -> viewModel.deleteMessage(confirmed.messageId)
                }
            },
        )
    }

    if (showMembersSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        CatbirdModalBottomSheet(
            onDismissRequest = { showMembersSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier =
                    Modifier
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
                        modifier =
                            Modifier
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
internal fun DestructiveActionConfirmationDialog(
    action: PendingDestructiveAction,
    isGroup: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (PendingDestructiveAction) -> Unit,
) {
    val title =
        when (action) {
            PendingDestructiveAction.LeaveConversation ->
                if (isGroup) "Leave Group?" else "Leave Conversation?"
            PendingDestructiveAction.RejectRequest -> "Delete request?"
            PendingDestructiveAction.BlockAndRejectRequest -> "Block account?"
            is PendingDestructiveAction.DeleteMessage -> "Delete message?"
        }
    val message =
        when (action) {
            PendingDestructiveAction.LeaveConversation ->
                "Your messages will be deleted for you, but not for the other participant."
            PendingDestructiveAction.RejectRequest ->
                "This chat request will be deleted for you, and its messages will be removed from your inbox."
            PendingDestructiveAction.BlockAndRejectRequest ->
                "This account will be blocked from messaging you, and this chat request will be removed."
            is PendingDestructiveAction.DeleteMessage ->
                "This message will be deleted for you, but other participants will still see it."
        }
    val confirmLabel =
        when (action) {
            PendingDestructiveAction.LeaveConversation -> "Leave"
            PendingDestructiveAction.RejectRequest -> "Delete"
            PendingDestructiveAction.BlockAndRejectRequest -> "Block"
            is PendingDestructiveAction.DeleteMessage -> "Delete"
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = { onConfirm(action) }) {
                Text(confirmLabel, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ErrorBanner(
    text: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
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
        modifier =
            Modifier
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
        modifier =
            Modifier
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
private fun MessageBubble(
    message: BlueskyMessage,
    myDid: String,
    maxWidth: androidx.compose.ui.unit.Dp,
    showSenderName: Boolean,
    senderName: String,
    isHighlighted: Boolean,
    repliedToSenderName: String?,
    onLongPress: () -> Unit,
    onRetrySend: ((String) -> Unit)? = null,
    onToggleReaction: (String) -> Unit,
    onShowReactionsDetail: () -> Unit,
    onPostEmbedClick: (String) -> Unit,
    onFeedEmbedClick: (String) -> Unit = {},
    onListEmbedClick: (String) -> Unit = {},
    onLabelerEmbedClick: (String) -> Unit = {},
    onStarterPackEmbedClick: (String) -> Unit = {},
    onGroupInviteEmbedClick: (String) -> Unit = {},
    onQuotedParentClick: () -> Unit,
) {
    val isOwn = message.isFromMe
    val isFailed = message.deliveryStatus.isFailed
    val senderColor =
        remember(message.senderDid) {
            senderColorForDid(message.senderDid)
        }
    val accent = LocalAccentColor.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val sentGradientBrush =
        remember(accent, isDark) {
            CatbirdGradients.sentBubbleBrush(accentColor = accent, darkTheme = isDark)
        }
    val sentTextColor =
        remember(accent, isDark) {
            CatbirdGradients.sentBubbleContentColor(accentColor = accent, darkTheme = isDark)
        }
    val normalBg =
        when {
            isFailed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
            isOwn -> CatbirdGradients.sentBubbleColors(accentColor = accent, darkTheme = isDark).first()
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val bubbleBg by animateColorAsState(
        targetValue = if (isHighlighted) MaterialTheme.colorScheme.tertiaryContainer else normalBg,
        animationSpec = CatbirdMotion.effectsFast(),
        label = "bubbleHighlight",
    )
    val useSentGradient = isOwn && !isFailed && !isHighlighted
    val textColor =
        resolveBskyBubbleTextColor(
            isFailed = isFailed,
            isHighlighted = isHighlighted,
            useSentGradient = useSentGradient,
            sentTextColor = sentTextColor,
            errorColor = MaterialTheme.colorScheme.onErrorContainer,
            highlightColor = MaterialTheme.colorScheme.onTertiaryContainer,
            surfaceColor = MaterialTheme.colorScheme.onSurface,
        )
    val repliedTo = message.repliedTo

    ChatMessageBubbleShell(
        isOwn = isOwn,
        maxWidth = maxWidth,
        bubbleBackgroundColor = bubbleBg,
        bubbleBackgroundBrush = if (useSentGradient) sentGradientBrush else null,
        showSenderName = showSenderName,
        senderName = senderName,
        senderColor = senderColor,
        hasReplyRef = repliedTo != null,
        replyParentName = repliedToSenderName,
        replyParentPreview = repliedTo?.textPreview,
        isReplyParentUnavailable = repliedTo?.isUnavailable == true,
        onQuotedParentClick = onQuotedParentClick,
        deliveryStatus = message.deliveryStatus,
        timestampMs = message.sentAt.time,
        onRetrySend = onRetrySend?.let { retry -> { retry(message.id) } },
        onLongClick = onLongPress,
        reactions = {
            ReactionChipsRow(
                message = message,
                myDid = myDid,
                onToggle = onToggleReaction,
                onShowDetail = onShowReactionsDetail,
                modifier = Modifier.widthIn(max = maxWidth),
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (message.text.isNotBlank()) {
                ChatBubbleText(
                    text = message.text,
                    ink = textColor,
                    isSentBubble = useSentGradient,
                    facets = message.facets,
                )
            }

            message.embed?.let { embed ->
                MessageEmbedCard(
                    embed = embed,
                    onPostClick = onPostEmbedClick,
                    onFeedClick = onFeedEmbedClick,
                    onListClick = onListEmbedClick,
                    onLabelerClick = onLabelerEmbedClick,
                    onStarterPackClick = onStarterPackEmbedClick,
                    onGroupInviteClick = onGroupInviteEmbedClick,
                )
            }
        }
    }
}

private fun resolveBskyBubbleTextColor(
    isFailed: Boolean,
    isHighlighted: Boolean,
    useSentGradient: Boolean,
    sentTextColor: androidx.compose.ui.graphics.Color,
    errorColor: androidx.compose.ui.graphics.Color,
    highlightColor: androidx.compose.ui.graphics.Color,
    surfaceColor: androidx.compose.ui.graphics.Color,
): androidx.compose.ui.graphics.Color =
    when {
        isFailed -> errorColor
        isHighlighted -> highlightColor
        useSentGradient -> sentTextColor
        else -> surfaceColor
    }

/**
 * Owns the draft text and mention popup state so a keystroke or typeahead update recomposes
 * only the composer, never the screen root or the message list. The grapheme count is derived
 * here instead of round-tripping through the screen UI state.
 */
@Composable
internal fun BskyComposerSection(
    convoId: String,
    initialDraft: () -> String,
    hasStagedEmbed: Boolean,
    mentionStateFlow: StateFlow<MentionSuggestionsState> = remember { MutableStateFlow(MentionSuggestionsState()) },
    onValueChange: (TextFieldValue) -> Unit,
    onMentionSelected: (MentionSuggestion, TextFieldValue) -> Unit = { _, _ -> },
    onDismissMentions: () -> Unit = {},
    onSend: (String) -> Unit,
) {
    val mentionState by mentionStateFlow.collectAsStateWithLifecycle()
    var inputValue by rememberSaveable(convoId, stateSaver = TextFieldValue.Saver) {
        val draft = initialDraft()
        mutableStateOf(TextFieldValue(text = draft, selection = TextRange(draft.length)))
    }
    var selectedSuggestionIndex by remember(mentionState.suggestions) { mutableIntStateOf(0) }

    fun acceptSuggestion(suggestion: MentionSuggestion) {
        val token = mentionState.token ?: return
        val updated = applyMentionReplacement(inputValue, token, suggestion.handle)
        inputValue = updated
        onMentionSelected(suggestion, updated)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (mentionState.isVisible) {
            MentionSuggestionsStrip(
                suggestions = mentionState.suggestions,
                isLoading = mentionState.isLoading,
                selectedIndex = selectedSuggestionIndex,
                showLocalBadge = true,
                onSelectMention = ::acceptSuggestion,
                testTagPrefix = "bsky_mention_suggestions_strip",
            )
        }

        MessageInputBar(
            value = inputValue,
            hasStagedEmbed = hasStagedEmbed,
            onValueChange = { next ->
                inputValue = next
                onValueChange(next)
            },
            onPreviewKeyEvent = { event ->
                handleMentionKeyEvent(
                    keyEvent = event,
                    mentionState = mentionState,
                    selectedIndex = selectedSuggestionIndex,
                    onSelectedIndexChange = { selectedSuggestionIndex = it },
                    onAccept = ::acceptSuggestion,
                    onDismiss = onDismissMentions,
                )
            },
            onBlur = onDismissMentions,
            onSend = {
                onSend(inputValue.text)
                inputValue = TextFieldValue("")
            },
        )
    }
}

@Composable
internal fun MessageInputBar(
    value: TextFieldValue,
    hasStagedEmbed: Boolean = false,
    onValueChange: (TextFieldValue) -> Unit,
    onPreviewKeyEvent: (KeyEvent) -> Boolean = { false },
    onBlur: () -> Unit = {},
    onSend: () -> Unit,
) {
    val message = remember(value.text) { BlueskyMessageText(value.text) }
    val showCounter = message.graphemes > BlueskyMessageText.MAX_GRAPHEMES - 100 || message.exceedsByteLimit
    var hadFocus by remember { mutableStateOf(false) }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                ).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = {
                    Text(
                        text = "Message…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent(onPreviewKeyEvent)
                        .onFocusChanged { focusState ->
                            if (hadFocus && !focusState.isFocused) {
                                onBlur()
                            }
                            hadFocus = focusState.isFocused
                        },
                shape = RoundedCornerShape(24.dp),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                singleLine = false,
                maxLines = 4,
            )

            if (showCounter) {
                Text(
                    text =
                        if (message.exceedsByteLimit) {
                            "Message exceeds the 10,000-byte limit"
                        } else {
                            "${message.graphemes}/${BlueskyMessageText.MAX_GRAPHEMES}"
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (message.exceedsLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .align(Alignment.End)
                            .padding(end = 12.dp, top = 2.dp),
                )
            }
        }

        FilledIconButton(
            onClick = onSend,
            enabled = message.canSend(hasStagedEmbed),
            modifier =
                Modifier
                    .size(48.dp)
                    .testTag("bsky_send_button"),
            shape = CircleShape,
            colors =
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                ),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
    }
}

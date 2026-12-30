package blue.catbird.feature.chat.bluesky

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.chat.BskyConvoSession
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.feature.chat.ChatBubbleText
import blue.catbird.feature.chat.ChatCompositionProbe
import blue.catbird.feature.chat.LocalChatCompositionProbe
import blue.catbird.feature.chat.calculateChatBubbleMaxWidth
import blue.catbird.feature.chat.components.ChatMessageActionsSheet
import blue.catbird.feature.chat.components.ChatMessageBubbleShell
import blue.catbird.feature.chat.components.ChatRequestActionRow
import blue.catbird.feature.chat.components.ConversationLifecycleDraftEffect
import blue.catbird.feature.chat.components.IncomingMessageFeedbackEffect
import blue.catbird.feature.chat.components.LeaveConversationDialog
import blue.catbird.feature.chat.components.ReplyPreviewBar
import blue.catbird.feature.chat.components.ReverseListPaginationEffect
import blue.catbird.feature.chat.components.SystemMessage
import blue.catbird.feature.chat.components.TypingIndicatorBubble
import blue.catbird.feature.chat.components.nestedScaffoldImePadding
import blue.catbird.feature.chat.components.rememberChatBubbleStyle
import blue.catbird.feature.chat.components.rememberConversationViewModel
import blue.catbird.feature.chat.components.rememberMessageHighlightState
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.findFragmentActivity
import blue.catbird.security.rememberBiometricAuthManager
import blue.catbird.services.translation.TranslationService
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.InlinePostTranslation
import blue.catbird.ui.components.MentionSuggestion
import blue.catbird.ui.components.MentionSuggestionsState
import blue.catbird.ui.components.MentionSuggestionsStrip
import blue.catbird.ui.components.applyMentionReplacement
import blue.catbird.ui.components.handleMentionKeyEvent
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.security.AppLockOverlay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BskyConversationScreen(
    convoId: String = "",
    pendingEmbedUri: String? = null,
    pendingText: String? = null,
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
            "pendingText" to pendingText,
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

    val highlightState = rememberMessageHighlightState()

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
                    val profileDid =
                        uiState.otherMemberDid?.takeIf { !uiState.isGroup && onNavigateToProfile != null }
                    Column(
                        modifier =
                            if (profileDid != null && onNavigateToProfile != null) {
                                Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable(role = Role.Button) {
                                        onNavigateToProfile(profileDid)
                                    }
                            } else {
                                Modifier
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
                                text = stringResource(R.string.chat_members, uiState.memberCount),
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
                                    text = { Text(stringResource(R.string.communities_members)) },
                                    leadingIcon = { Icon(Icons.Default.People, contentDescription = null) },
                                    onClick = {
                                        showOverflow = false
                                        showMembersSheet = true
                                    },
                                )
                            }
                            if (!uiState.isGroup && uiState.otherMemberDid != null && onNavigateToProfile != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.chat_go_to_profile)) },
                                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                                    onClick = {
                                        showOverflow = false
                                        onNavigateToProfile(uiState.otherMemberDid!!)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (uiState.isMuted) stringResource(R.string.lists_unmute) else stringResource(R.string.lists_mute),
                                    )
                                },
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
                                            if (uiState.blockedByMe) {
                                                stringResource(R.string.profile_unblock_account)
                                            } else {
                                                stringResource(R.string.chat_block_account)
                                            },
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
                                text = { Text(stringResource(R.string.chat_report_conversation)) },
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
                                            stringResource(R.string.chat_leave_group)
                                        } else {
                                            stringResource(R.string.chat_leave_conversation)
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
                    Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                    ),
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
                            val translatableText = message.text.takeIf { !message.isDeleted && it.isNotBlank() }
                            val translationFlow =
                                remember(viewModel, message.id, translatableText) {
                                    if (translatableText != null) {
                                        viewModel.observeMessageTranslation(message.id)
                                    } else {
                                        flowOf(TranslationService.TranslationState.Idle)
                                    }
                                }
                            MessageBubble(
                                message = message,
                                myDid = viewModel.session.myDid,
                                maxWidth = maxBubbleWidth,
                                showSenderName = uiState.isGroup && !message.isFromMe && !isSameSenderAsPrev,
                                senderName = senderName,
                                isHighlighted = highlightState.highlightedMessageId == message.id,
                                repliedToSenderName = parentSenderName,
                                translationFlow = translationFlow,
                                onHideTranslation = { viewModel.clearMessageTranslation(message.id) },
                                onRetryTranslation = {
                                    translatableText?.let { text -> viewModel.translateMessage(message.id, text) }
                                },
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
                                onQuotedParentClick = {
                                    highlightState.highlightAndScrollTo(
                                        targetId = repliedTo?.id,
                                        messages = messages,
                                        messageId = { it.id },
                                        listState = listState,
                                        coroutineScope = coroutineScope,
                                    )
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
            onTranslate = if (!msg.isDeleted) ({ text -> viewModel.translateMessage(msg.id, text) }) else null,
        )
    }

    // Reactions detail sheet
    selectedMessageForReactionsDetail?.let { msg ->
        ReactionsDetailSheet(
            reactions = msg.reactions,
            members = uiState.members,
            onDismiss = { selectedMessageForReactionsDetailId = null },
            onMemberClick =
                onNavigateToProfile?.let { navigate ->
                    { did ->
                        selectedMessageForReactionsDetailId = null
                        navigate(did)
                    }
                },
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
                        stringResource(R.string.chat_block_user_confirm_title, uiState.conversationName)
                    } else {
                        stringResource(R.string.feed_block_account)
                    },
                )
            },
            text = {
                Text(stringResource(R.string.chat_block_user_confirm_body))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBlockDialog = false
                        viewModel.toggleBlockOtherMember()
                    },
                ) {
                    Text(stringResource(R.string.lists_block), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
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
        BskyMembersSheet(
            members = uiState.members,
            onDismiss = { showMembersSheet = false },
            onMemberClick =
                onNavigateToProfile?.let { navigate ->
                    { did ->
                        showMembersSheet = false
                        navigate(did)
                    }
                },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BskyMembersSheet(
    members: List<BlueskyProfile>,
    onDismiss: () -> Unit,
    onMemberClick: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.chat_group_members),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )

            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag("bsky_members_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(
                    items = members,
                    key = { it.did },
                ) { member ->
                    val rowModifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .then(
                                if (onMemberClick != null) {
                                    Modifier
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Button
                                        }.clickable { onMemberClick(member.did) }
                                } else {
                                    Modifier
                                },
                            ).padding(horizontal = 24.dp, vertical = 8.dp)

                    Row(
                        modifier = rowModifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AvatarImage(
                            avatarUrl = member.avatarUrl,
                            displayName = member.effectiveDisplayName,
                            size = 40.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = member.effectiveDisplayName,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "@${member.handle}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
    if (action == PendingDestructiveAction.LeaveConversation) {
        LeaveConversationDialog(
            isGroup = isGroup,
            bodyText = stringResource(R.string.chat_your_messages_will_be_deleted_for),
            onDismiss = onDismiss,
            onConfirmLeave = { onConfirm(action) },
            modifier = Modifier.adaptiveDialogWidth(),
        )
    } else {
        val title =
            when (action) {
                PendingDestructiveAction.RejectRequest -> stringResource(R.string.chat_delete_request_title)
                PendingDestructiveAction.BlockAndRejectRequest -> stringResource(R.string.chat_block_account_title)
                is PendingDestructiveAction.DeleteMessage -> stringResource(R.string.chat_delete_message_title)
                PendingDestructiveAction.LeaveConversation -> error("Handled by LeaveConversationDialog")
            }
        val message =
            when (action) {
                PendingDestructiveAction.RejectRequest ->
                    stringResource(R.string.chat_delete_request_body)
                PendingDestructiveAction.BlockAndRejectRequest ->
                    stringResource(R.string.chat_block_account_body)
                is PendingDestructiveAction.DeleteMessage ->
                    stringResource(R.string.chat_delete_message_body)
                PendingDestructiveAction.LeaveConversation -> error("Handled by LeaveConversationDialog")
            }
        val confirmLabel =
            when (action) {
                PendingDestructiveAction.RejectRequest -> stringResource(R.string.common_delete)
                PendingDestructiveAction.BlockAndRejectRequest -> stringResource(R.string.lists_block)
                is PendingDestructiveAction.DeleteMessage -> stringResource(R.string.common_delete)
                PendingDestructiveAction.LeaveConversation -> error("Handled by LeaveConversationDialog")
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
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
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
    ChatRequestActionRow(
        onAccept = onAccept,
        onReject = onReject,
        onBlock = onBlock,
        onReport = onReport,
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalSpacing = 12.dp,
        verticalAlignment = Alignment.CenterVertically,
    )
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
            text = stringResource(R.string.chat_you_can_read_chat_history_but),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (blockedByMe) {
                Button(onClick = onUnblock) {
                    Text(stringResource(R.string.lists_unblock))
                }
            }
            OutlinedButton(onClick = onLeave) {
                Text(stringResource(R.string.chat_leave_chat))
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
    translationFlow: Flow<TranslationService.TranslationState> = emptyFlow(),
    onHideTranslation: () -> Unit = {},
    onRetryTranslation: () -> Unit = {},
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
    val bubbleStyle =
        rememberChatBubbleStyle(
            senderDid = message.senderDid,
            isOwn = isOwn,
            isFailed = isFailed,
        )
    val bubbleBg by animateColorAsState(
        targetValue = if (isHighlighted) MaterialTheme.colorScheme.tertiaryContainer else bubbleStyle.normalBackgroundColor,
        animationSpec = CatbirdMotion.effectsFast(),
        label = "bubbleHighlight",
    )
    val useSentGradient = isOwn && !isFailed && !isHighlighted
    val textColor =
        resolveBskyBubbleTextColor(
            isFailed = isFailed,
            isHighlighted = isHighlighted,
            useSentGradient = useSentGradient,
            sentTextColor = bubbleStyle.sentTextColor,
            errorColor = MaterialTheme.colorScheme.onErrorContainer,
            highlightColor = MaterialTheme.colorScheme.onTertiaryContainer,
            surfaceColor = MaterialTheme.colorScheme.onSurface,
        )
    val repliedTo = message.repliedTo
    val translationState by translationFlow.collectAsStateWithLifecycle(
        initialValue = TranslationService.TranslationState.Idle,
    )

    ChatMessageBubbleShell(
        isOwn = isOwn,
        maxWidth = maxWidth,
        bubbleBackgroundColor = bubbleBg,
        bubbleBackgroundBrush = if (useSentGradient) bubbleStyle.sentGradientBrush else null,
        showSenderName = showSenderName,
        senderName = senderName,
        senderColor = bubbleStyle.senderColor,
        hasReplyRef = repliedTo != null,
        replyParentName = repliedToSenderName,
        replyParentPreview = repliedTo?.textPreview,
        isReplyParentUnavailable = repliedTo?.isUnavailable == true,
        onQuotedParentClick = onQuotedParentClick,
        deliveryStatus = message.deliveryStatus,
        timestampMs = message.sentAt.time,
        onRetrySend = onRetrySend?.let { retry -> { retry(message.id) } },
        onLongClick = onLongPress,
        translation =
            if (translationState !is TranslationService.TranslationState.Idle) {
                {
                    InlinePostTranslation(
                        state = translationState,
                        onHide = onHideTranslation,
                        onRetry = onRetryTranslation,
                        modifier = Modifier.widthIn(max = maxWidth),
                    )
                }
            } else {
                null
            },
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
                        text = stringResource(R.string.chat_message_2),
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
                            stringResource(R.string.chat_message_exceeds_the_10_000_byte)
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

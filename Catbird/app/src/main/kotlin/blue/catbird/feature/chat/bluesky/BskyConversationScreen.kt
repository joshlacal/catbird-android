package blue.catbird.feature.chat.bluesky

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.core.os.bundleOf
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.HiltViewModelFactory
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.viewmodel.compose.viewModel
import blue.catbird.feature.chat.calculateChatBubbleMaxWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.chat.BskyConvoSession
import blue.catbird.data.chat.TypingIndicatorManager
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyReaction
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.domain.model.MessageDeliveryStatus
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
    convoId: String = "",
    pendingEmbedUri: String? = null,
    showBackButton: Boolean = true,
    onBack: () -> Unit,
    onNavigateToProfile: ((String) -> Unit)? = null,
    onNavigateToThread: ((String) -> Unit)? = null,
    onNavigateToFeed: ((String) -> Unit)? = null,
    onNavigateToList: ((String) -> Unit)? = null,
    onNavigateToStarterPack: ((String) -> Unit)? = null,
    viewModel: BskyConversationViewModel = run {
        val owner = checkNotNull(LocalViewModelStoreOwner.current)
        val context = LocalContext.current
        val factory = remember(owner) {
            HiltViewModelFactory(
                context = context,
                delegateFactory = (owner as? HasDefaultViewModelProviderFactory)?.defaultViewModelProviderFactory
                    ?: SavedStateViewModelFactory(),
            )
        }
        val defaultExtras = (owner as? HasDefaultViewModelProviderFactory)?.defaultViewModelCreationExtras ?: CreationExtras.Empty
        val extras = remember(convoId, pendingEmbedUri) {
            MutableCreationExtras(defaultExtras).apply {
                if (convoId.isNotBlank()) {
                    set(
                        DEFAULT_ARGS_KEY,
                        bundleOf(
                            "convoId" to convoId,
                            "pendingEmbedUri" to pendingEmbedUri,
                        ),
                    )
                }
            }
        }
        viewModel(
            viewModelStoreOwner = owner,
            key = if (convoId.isNotBlank()) "bsky_$convoId" else null,
            factory = factory,
            extras = extras,
        )
    },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberSaveable(convoId, saver = LazyListState.Saver) { LazyListState() }
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var inputText by rememberSaveable(convoId) { mutableStateOf(viewModel.getDraft()) }
    var showOverflow by rememberSaveable { mutableStateOf(false) }
    var showLeaveDialog by rememberSaveable { mutableStateOf(false) }
    var showMembersSheet by rememberSaveable { mutableStateOf(false) }
    var showReportConvoDialog by rememberSaveable { mutableStateOf(false) }
    var showAfterReportDialog by rememberSaveable { mutableStateOf(false) }

    var selectedMessageForActionsId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedMessageForReactionsDetailId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedMessageForReportId by rememberSaveable { mutableStateOf<String?>(null) }
    var highlightedMessageId by rememberSaveable { mutableStateOf<String?>(null) }

    val selectedMessageForActions = uiState.messages.firstOrNull { it.id == selectedMessageForActionsId }
    val selectedMessageForReactionsDetail = uiState.messages.firstOrNull { it.id == selectedMessageForReactionsDetailId }
    val selectedMessageForReport = uiState.messages.firstOrNull { it.id == selectedMessageForReportId }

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

    val currentInputText by rememberUpdatedState(inputText)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.resume()
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.background(currentInputText)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.background(currentInputText)
        }
    }

    LaunchedEffect(uiState.didLeave) {
        if (uiState.didLeave) {
            onBack()
        }
    }

    // Scroll to oldest detector for pagination
    LaunchedEffect(listState) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val lastIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastIndex >= total - 5
        }
            .distinctUntilChanged()
            .collect { isNearOldest ->
                if (isNearOldest) {
                    viewModel.loadMore()
                }
            }
    }

    // QA-7 / Feature 13: CatbirdScaffold insets the nav host above the bottom tab bar,
    // but Modifier.padding does not consume window insets. Measure space already reserved
    // below this screen and consume it so imePadding() only adds the keyboard's actual overlap.
    val density = LocalDensity.current
    var consumedBottomPx by remember { mutableIntStateOf(0) }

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
                            style = blue.catbird.theme.expressiveTopAppBarTitleStyle(),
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
            Column(
                modifier = Modifier.navigationBarsPadding()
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

                // Typing indicator bubble
                TypingIndicatorBubble(typingState = uiState.typingState)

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
                        hasStagedEmbed = uiState.stagedEmbed != null,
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
        modifier = Modifier
            .onGloballyPositioned { coordinates ->
                val rootHeight = coordinates.findRootCoordinates().size.height
                val screenBottom = coordinates.positionInRoot().y + coordinates.size.height
                consumedBottomPx = (rootHeight - screenBottom).roundToInt().coerceAtLeast(0)
            }
            .consumeWindowInsets(PaddingValues(bottom = with(density) { consumedBottomPx.toDp() }))
            .imePadding(),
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
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                val maxBubbleWidth = calculateChatBubbleMaxWidth(maxWidth)
                val messages = remember(uiState.messages) { uiState.messages.asReversed() }

                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier
                        .fillMaxSize()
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
    }

    // Message context actions sheet
    selectedMessageForActions?.let { msg ->
        MessageActionsSheet(
            message = msg,
            isRequest = uiState.isRequest,
            onDismiss = { selectedMessageForActionsId = null },
            onReact = { emoji -> viewModel.toggleReaction(msg.id, emoji) },
            onReply = { viewModel.setReplyTarget(msg) },
            onDeleteForSelf = { viewModel.deleteMessage(msg.id) },
            onReport = { selectedMessageForReportId = msg.id },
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

        val normalBg = when {
            isFailed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
            isOwn -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
        val bubbleBg by animateColorAsState(
            targetValue = if (isHighlighted) MaterialTheme.colorScheme.tertiaryContainer else normalBg,
            label = "bubbleHighlight",
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (isOwn) Arrangement.End else Arrangement.Start,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isOwn && isFailed) {
                IconButton(
                    onClick = { onRetrySend?.invoke(message.id) },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Retry sending message",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
            }

            Box(
                modifier = Modifier
                    .widthIn(max = maxWidth)
                    .clip(if (isOwn) SentBubbleShape else ReceivedBubbleShape)
                    .background(bubbleBg)
                    .combinedClickable(
                        onClick = {
                            if (isFailed) {
                                onRetrySend?.invoke(message.id)
                            }
                        },
                        onLongClick = onLongPress,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (message.text.isNotBlank()) {
                        val highlightedText = blue.catbird.ui.components.rememberHighlightedPostText(message.text)
                        Text(
                            text = highlightedText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = when {
                                isFailed -> MaterialTheme.colorScheme.onErrorContainer
                                isOwn -> MaterialTheme.colorScheme.onPrimaryContainer
                                else -> MaterialTheme.colorScheme.onSurface
                            },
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
                color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )

            when (message.deliveryStatus) {
                MessageDeliveryStatus.PENDING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                MessageDeliveryStatus.FAILED_RETRYABLE,
                MessageDeliveryStatus.FAILED_TERMINAL -> {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Failed to send",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = "Failed — Tap to retry",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.clickable { onRetrySend?.invoke(message.id) },
                    )
                }
                MessageDeliveryStatus.DELIVERED -> {
                    if (isOwn) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Delivered",
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TypingIndicatorBubble(
    typingState: TypingIndicatorState,
    modifier: Modifier = Modifier,
) {
    if (typingState is TypingIndicatorState.None) return

    val label = remember(typingState) {
        TypingIndicatorManager.formatTypingText(typingState)
    }
    if (label.isBlank()) return

    Row(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ThreeDotPulsingAnimation()
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ThreeDotPulsingAnimation() {
    val infiniteTransition = rememberInfiniteTransition(label = "dots")
    val alpha1 by infiniteTransition.animateFloat(
        initialValue = 0.2f, targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(600), repeatMode = RepeatMode.Reverse),
        label = "dot1",
    )
    val alpha2 by infiniteTransition.animateFloat(
        initialValue = 0.2f, targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(600, delayMillis = 200), repeatMode = RepeatMode.Reverse),
        label = "dot2",
    )
    val alpha3 by infiniteTransition.animateFloat(
        initialValue = 0.2f, targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(600, delayMillis = 400), repeatMode = RepeatMode.Reverse),
        label = "dot3",
    )

    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = alpha1)))
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = alpha2)))
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = alpha3)))
    }
}

@Composable
internal fun MessageInputBar(
    text: String,
    graphemeCount: Int,
    hasStagedEmbed: Boolean = false,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val isOverLimit = graphemeCount > 1000
    val showCounter = graphemeCount >= 900

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                placeholder = {
                    Text(
                        text = "Message…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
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
            enabled = (text.isNotBlank() || hasStagedEmbed) && !isOverLimit,
            modifier = Modifier
                .size(48.dp)
                .testTag("bsky_send_button"),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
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

private fun formatMessageTimestamp(epochMs: Long): String {
    val sdf = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(epochMs))
}

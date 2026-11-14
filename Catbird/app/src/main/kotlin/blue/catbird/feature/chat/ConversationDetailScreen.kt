package blue.catbird.feature.chat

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
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import androidx.core.os.bundleOf
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.hilt.lifecycle.viewmodel.HiltViewModelFactory
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.viewmodel.compose.viewModel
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.feature.chat.bluesky.TypingIndicatorBubble
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.domain.model.ReportSubject
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.theme.ReceivedBubbleShape
import blue.catbird.theme.SentBubble
import blue.catbird.theme.SentBubbleShape
import blue.catbird.data.local.db.entity.ReactionEntity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.filled.Warning
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.mls.MlsSdkManager
import coil3.compose.AsyncImage
import coil3.request.crossfade
import coil3.request.ImageRequest
import androidx.compose.ui.graphics.painter.ColorPainter
import timber.log.Timber
import kotlin.math.roundToInt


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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailScreen(
    conversationId: String = "",
    showBackButton: Boolean = true,
    onBack: () -> Unit,
    onGroupDetailClick: (String) -> Unit = {},
    viewModel: ConversationDetailViewModel = run {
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
        val extras = remember(conversationId) {
            MutableCreationExtras(defaultExtras).apply {
                if (conversationId.isNotBlank()) {
                    set(DEFAULT_ARGS_KEY, bundleOf("conversationId" to conversationId))
                }
            }
        }
        viewModel(
            viewModelStoreOwner = owner,
            key = if (conversationId.isNotBlank()) "mls_$conversationId" else null,
            factory = factory,
            extras = extras,
        )
    },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberSaveable(conversationId, saver = LazyListState.Saver) { LazyListState() }
    var inputText by rememberSaveable(conversationId) { mutableStateOf(viewModel.getDraft()) }
    var showOverflow by rememberSaveable { mutableStateOf(false) }
    var showMuteSheet by rememberSaveable { mutableStateOf(false) }
    var showLeaveDialog by rememberSaveable { mutableStateOf(false) }
    var showLearnMoreDialog by rememberSaveable { mutableStateOf(false) }
    var showResetConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var showReportSheet by rememberSaveable { mutableStateOf(false) }
    var showBlockConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val isMuted = isMutedNow(uiState.mutedUntil)

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var fullScreenImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    // Message whose parent-reply chip was just tapped; briefly highlighted.
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            kotlinx.coroutines.delay(1500)
            highlightedMessageId = null
        }
    }

    val singlePhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.sendImageMessage(uri, context.contentResolver, altText = null, caption = "")
            }
        }
    )

    LaunchedEffect(uiState.didLeave) {
        if (uiState.didLeave) onBack()
    }

    LaunchedEffect(uiState.blockSuccess) {
        if (uiState.blockSuccess) {
            snackbarHostState.showSnackbar("Blocked sender successfully")
            viewModel.clearBlockSuccess()
        }
    }

    LaunchedEffect(uiState.reportSuccess) {
        if (uiState.reportSuccess) {
            snackbarHostState.showSnackbar("Reported sender successfully")
            viewModel.clearReportSuccess()
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            snackbarHostState.showSnackbar(error)
            viewModel.clearError()
        }
    }

    LaunchedEffect(uiState.draftRestored) {
        uiState.draftRestored?.let { restored ->
            inputText = restored
            viewModel.clearDraftRestored()
        }
    }

    val currentInputText by rememberUpdatedState(inputText)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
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

    // QA-7: CatbirdScaffold already insets the nav host above the bottom tab bar via its
    // innerPadding, but Modifier.padding does not consume window insets — so a bare
    // imePadding() on this nested Scaffold lifted the composer by the full keyboard
    // height and left a tab-bar-sized gap between the input bar and the tab bar / IME.
    // Measure how much bottom space the outer scaffold already reserves below this
    // screen and consume it, so imePadding() only adds the keyboard's actual overlap.
    val density = LocalDensity.current
    var consumedBottomPx by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.displayCutoutPadding()) {
                TopAppBar(
                    title = {
                        Column(
                            modifier = if (uiState.isGroup) {
                                Modifier
                                    .minimumInteractiveComponentSize()
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "${uiState.conversationName}, ${uiState.memberCount} members, View group info"
                                    }
                                    .clickable {
                                        onGroupDetailClick(uiState.conversationId)
                                    }
                            } else Modifier,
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
                                        text = { Text("Group info") },
                                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                        onClick = {
                                            showOverflow = false
                                            onGroupDetailClick(uiState.conversationId)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (isMuted) "Unmute" else "Mute") },
                                    leadingIcon = {
                                        Icon(
                                            if (isMuted) Icons.Default.Notifications
                                            else Icons.Default.NotificationsOff,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showOverflow = false
                                        if (isMuted) {
                                            viewModel.setMuted(null)
                                        } else {
                                            showMuteSheet = true
                                        }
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
                                if (!uiState.isGroup && uiState.peerDid != null) {
                                    DropdownMenuItem(
                                        text = { Text("Report spam") },
                                        leadingIcon = { Icon(Icons.Default.Warning, contentDescription = null) },
                                        onClick = {
                                            showOverflow = false
                                            showReportSheet = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Block sender", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Block,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            showOverflow = false
                                            showBlockConfirmDialog = true
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
                // E2E encryption badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Color(0xFF34C759).copy(alpha = 0.12f))
                        .padding(horizontal = 16.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = androidx.compose.ui.graphics.Color(0xFF34C759),
                    )
                    Text(
                        text = " End-to-end encrypted",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        color = androidx.compose.ui.graphics.Color(0xFF28A745),
                    )
                }

                // Layer 3: persistent quarantine banner. Shows whenever the
                // conversation has been paused by the orchestrator due to a
                // peer's bad commits / repeated framing failures. Reset CTA
                // calls userConfirmedManualReset which feeds the §S1 reset
                // vote; Learn more reveals suspected DIDs.
                uiState.quarantine?.let { q ->
                    QuarantineBanner(
                        quarantine = q,
                        isResetting = uiState.isResettingQuarantine,
                        onReset = { showResetConfirmDialog = true },
                        onLearnMore = { showLearnMoreDialog = true },
                    )
                }

                if (uiState.isPendingDeviceAccess) {
                    PendingDeviceAccessBanner()
                }

                if (uiState.isPendingInvitation) {
                    InvitationBanner(
                        isAccepting = uiState.isAcceptingInvitation,
                        onAccept = { viewModel.acceptInvitation() },
                        onDecline = { viewModel.declineInvitation() },
                    )
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier.navigationBarsPadding()
            ) {
                if (uiState.isPendingInvitation) {
                    InvitationActionBar(
                        isAccepting = uiState.isAcceptingInvitation,
                        onAccept = { viewModel.acceptInvitation() },
                        onDecline = { viewModel.declineInvitation() },
                    )
                } else {
                    uiState.replyTarget?.let { target ->
                        ReplyPreviewBar(
                            senderName = target.senderName,
                            preview = target.textPreview,
                            onCancel = { viewModel.clearReplyTarget() },
                        )
                    }
                    TypingIndicatorBubble(typingState = uiState.typingState)
                    MessageInputBar(
                        text = inputText,
                        onTextChange = {
                            inputText = it
                            viewModel.onComposerTextChanged(it)
                        },
                        onSend = {
                            viewModel.sendMessage(inputText)
                            inputText = ""
                        },
                        onAttachClick = {
                            singlePhotoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        isSending = uiState.isSending,
                        isQuarantined = uiState.quarantine != null,
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        modifier = Modifier
            .onGloballyPositioned { coordinates ->
                // Distance from the bottom of this screen to the bottom of the window —
                // i.e. the tab bar (plus system nav inset) the outer scaffold has
                // already padded us above. Constant while this screen is visible.
                val rootHeight = coordinates.findRootCoordinates().size.height
                val screenBottom = coordinates.positionInRoot().y + coordinates.size.height
                consumedBottomPx = (rootHeight - screenBottom).roundToInt().coerceAtLeast(0)
            }
            .consumeWindowInsets(PaddingValues(bottom = with(density) { consumedBottomPx.toDp() }))
            .imePadding(),
    ) { padding ->
        if (uiState.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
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

            // Load older messages when the user scrolls near the start of
            // history. `reverseLayout = true` puts the oldest message at the
            // largest index, so the tail of visibleItemsInfo is the oldest.
            LaunchedEffect(listState) {
                snapshotFlow {
                    val total = listState.layoutInfo.totalItemsCount
                    val lastIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    total > 0 && lastIndex >= total - 5
                }
                    .distinctUntilChanged()
                    .collect { isNearOldest ->
                        if (isNearOldest) {
                            viewModel.loadOlderMessages()
                        }
                    }
            }

            val messageMap = remember(messages) { messages.associateBy { it.id } }

            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("chat_message_list")
                    .padding(horizontal = 12.dp),
            ) {
                itemsIndexed(
                    messages,
                    key = { _, message -> message.id },
                    contentType = { _, message -> if (message.isSystem) "system" else "message" },
                ) { index, message ->
                    val prevMessage = messages.getOrNull(index + 1) // +1 because reversed
                    val nextMessage = messages.getOrNull(index - 1)

                    val isSameSenderAsPrev = prevMessage != null &&
                        MlsSdkManager.canonicalDidEquals(prevMessage.senderDid, message.senderDid) &&
                        !prevMessage.isSystem && !message.isSystem

                    val isSameSenderAsNext = nextMessage != null &&
                        MlsSdkManager.canonicalDidEquals(nextMessage.senderDid, message.senderDid) &&
                        !nextMessage.isSystem && !message.isSystem

                    // Show timestamp between message groups (when sender changes or >5min gap)
                    val showTimestamp = prevMessage == null ||
                        !MlsSdkManager.canonicalDidEquals(prevMessage.senderDid, message.senderDid) ||
                        (message.timestamp - prevMessage.timestamp) > 300_000

                    if (showTimestamp && !message.isSystem) {
                        Spacer(Modifier.height(8.dp))
                        val formattedTimestamp = remember(message.timestamp) {
                            formatMessageTimestamp(message.timestamp)
                        }
                        Text(
                            text = formattedTimestamp,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                    }

                    if (message.isSystem) {
                        SystemMessage(message)
                    } else {
                        // Resolve the reply parent from the loaded window. Absent
                        // parent (paged out / deleted) → render "unavailable".
                        val replyParentId = message.replyTo?.messageId
                        val replyParent = replyParentId?.let { pid ->
                            messageMap[pid]
                        }
                        val replyParentName = replyParent?.let {
                            it.senderName ?: if (it.isOwn) "You" else it.senderDid.takeLast(12)
                        }
                        val replyParentPreview = replyParent?.let {
                            when (val parsed = it.parsedMessage) {
                                is ParsedMlsMessage.ImageMessage -> parsed.caption.ifBlank { "Photo" }
                                is ParsedMlsMessage.PlainText -> parsed.text
                            }
                        }
                        MessageBubble(
                            message = message,
                            maxWidth = maxBubbleWidth,
                            isGroup = uiState.isGroup,
                            showSenderName = uiState.isGroup && !message.isOwn && !isSameSenderAsPrev,
                            tightSpacing = isSameSenderAsPrev,
                            reactions = uiState.reactions[message.id] ?: emptyList(),
                            ownDid = viewModel.currentUserDid,
                            isHighlighted = highlightedMessageId == message.id,
                            hasReplyRef = replyParentId != null,
                            replyParentName = replyParentName,
                            replyParentPreview = replyParentPreview,
                            onRetrySend = { messageId: String -> viewModel.retryMessage(messageId) },
                            onToggleReaction = { emoji ->
                                viewModel.toggleReaction(message.id, emoji)
                            },
                            onReply = { viewModel.setReplyTarget(message.id) },
                            onQuotedParentClick = onParentClick@{
                                val pid = replyParentId ?: return@onParentClick
                                val targetIndex = messages.indexOfFirst { it.id == pid }
                                if (targetIndex >= 0) {
                                    highlightedMessageId = pid
                                    coroutineScope.launch {
                                        listState.animateScrollToItem(targetIndex)
                                    }
                                }
                            },
                            onImageClick = { bytes ->
                                fullScreenImageBytes = bytes
                            },
                            loadImageBytes = { embed ->
                                viewModel.loadImageBytes(embed)
                            }
                        )
                    }

                    Spacer(Modifier.height(if (isSameSenderAsNext && !message.isSystem) 2.dp else 6.dp))
                }
            }
            }
        }

        uiState.error?.let { error ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.BottomCenter) {
                Text(
                    error,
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

    if (showMuteSheet) {
        MuteDurationSheet(
            isCurrentlyMuted = isMuted,
            onDismiss = { showMuteSheet = false },
            onSelect = { mutedUntil ->
                viewModel.setMuted(mutedUntil)
                showMuteSheet = false
            },
        )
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

    val currentQuarantine = uiState.quarantine
    if (showLearnMoreDialog && currentQuarantine != null) {
        QuarantineLearnMoreDialog(
            quarantine = currentQuarantine,
            onDismiss = { showLearnMoreDialog = false },
        )
    }
    if (showResetConfirmDialog && currentQuarantine != null) {
        QuarantineResetConfirmDialog(
            onConfirm = { viewModel.userConfirmedManualReset() },
            onDismiss = { showResetConfirmDialog = false },
        )
    }

    if (showBlockConfirmDialog && uiState.peerDid != null) {
        AlertDialog(
            onDismissRequest = { showBlockConfirmDialog = false },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text("Block sender?") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text("They will not be able to message you, and you will leave all shared conversations.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBlockConfirmDialog = false
                        uiState.peerDid?.let { viewModel.blockUser(it) }
                    },
                ) {
                    Text("Block", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockConfirmDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    val reportPeerDid = uiState.peerDid
    if (showReportSheet && reportPeerDid != null) {
        ReportSheet(
            subject = ReportSubject.Account(reportPeerDid),
            onDismiss = { showReportSheet = false }
        )
    }

    if (fullScreenImageBytes != null) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullScreenImageBytes = null }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black)
                    .clickable { fullScreenImageBytes = null },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = fullScreenImageBytes,
                    contentDescription = "Full screen image",
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun SystemMessage(message: ChatMessageItem) {
    Text(
        text = message.text,
        style = MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: ChatMessageItem,
    maxWidth: androidx.compose.ui.unit.Dp,
    isGroup: Boolean,
    showSenderName: Boolean,
    tightSpacing: Boolean,
    reactions: List<ReactionEntity>,
    ownDid: String,
    isHighlighted: Boolean,
    hasReplyRef: Boolean,
    replyParentName: String?,
    replyParentPreview: String?,
    onRetrySend: (String) -> Unit = {},
    onToggleReaction: (String) -> Unit,
    onReply: () -> Unit,
    onQuotedParentClick: () -> Unit,
    onImageClick: (ByteArray) -> Unit,
    loadImageBytes: suspend (MLSImageEmbedData) -> ByteArray,
) {
    val isOwn = message.isOwn
    val isFailed = message.deliveryStatus.isFailed
    val senderColor = remember(message.senderDid) {
        SenderColors[message.senderDid.hashCode().let { (it % SenderColors.size + SenderColors.size) % SenderColors.size }]
    }
    var showReactionsPopup by remember { mutableStateOf(false) }
    val highlightColor by animateColorAsState(
        targetValue = if (isHighlighted) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        } else {
            androidx.compose.ui.graphics.Color.Transparent
        },
        label = "replyHighlight",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(highlightColor),
        horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
    ) {
        if (showSenderName) {
            Text(
                text = message.senderName ?: message.senderDid.takeLast(12),
                style = MaterialTheme.typography.labelMedium,
                color = senderColor,
                modifier = Modifier.padding(
                    start = if (!isOwn) 12.dp else 0.dp,
                    end = if (isOwn) 12.dp else 0.dp,
                    bottom = 2.dp,
                ),
            )
        }

        // Quoted-parent chip for replies. Rendered above the bubble; when the
        // parent is not in the loaded window it shows an "unavailable" state.
        if (hasReplyRef) {
            QuotedParentChip(
                senderName = replyParentName,
                preview = replyParentPreview,
                isUnavailable = replyParentName == null,
                maxWidth = maxWidth,
                onClick = onQuotedParentClick,
            )
            Spacer(Modifier.height(2.dp))
        }

        val normalBg = when {
            isFailed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
            isOwn -> SentBubble
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }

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

            Box {
                Box(
                    modifier = Modifier
                        .widthIn(max = maxWidth)
                        .clip(if (isOwn) SentBubbleShape else ReceivedBubbleShape)
                        .background(normalBg)
                        .combinedClickable(
                            onClick = {
                                if (isFailed) {
                                    onRetrySend?.invoke(message.id)
                                }
                            },
                            onLongClick = { showReactionsPopup = true }
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    when (val parsed = message.parsedMessage) {
                        is ParsedMlsMessage.ImageMessage -> {
                            DecryptedImageBubble(
                                embed = parsed.embed,
                                caption = parsed.caption,
                                isOwn = isOwn,
                                onImageClick = onImageClick,
                                loadImageBytes = loadImageBytes
                            )
                        }
                        is ParsedMlsMessage.PlainText -> {
                            val displayText = if (isOwn) {
                                androidx.compose.ui.text.AnnotatedString(parsed.text)
                            } else {
                                blue.catbird.ui.components.rememberHighlightedPostText(parsed.text)
                            }
                            Text(
                                text = displayText,
                                style = MaterialTheme.typography.bodyLarge,
                                color = when {
                                    isFailed -> MaterialTheme.colorScheme.onErrorContainer
                                    isOwn -> androidx.compose.ui.graphics.Color.White
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }

                DropdownMenu(
                    expanded = showReactionsPopup,
                    onDismissRequest = { showReactionsPopup = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val quickEmojis = listOf("👍", "❤️", "😂", "😮", "😢", "🔥")
                        quickEmojis.forEach { emoji ->
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(CircleShape)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "React with $emoji"
                                    }
                                    .clickable {
                                        onToggleReaction(emoji)
                                        showReactionsPopup = false
                                    }
                                    .padding(8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = emoji,
                                    style = MaterialTheme.typography.titleLarge,
                                )
                            }
                        }
                    }
                    DropdownMenuItem(
                        text = { Text("Reply") },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null)
                        },
                        onClick = {
                            showReactionsPopup = false
                            onReply()
                        },
                    )
                }
            }
        }

        val grouped = remember(reactions, ownDid) {
            groupReactionsByEmoji(reactions, ownDid)
        }
        if (grouped.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .padding(top = 4.dp, start = if (isOwn) 0.dp else 8.dp, end = if (isOwn) 8.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                grouped.forEach { group ->
                    ReactionChip(
                        emoji = group.emoji,
                        count = group.count,
                        hasReacted = group.hasReacted,
                        onClick = { onToggleReaction(group.emoji) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 4.dp),
        ) {
            Text(
                text = formatMessageTimestamp(message.timestamp),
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
internal fun ReactionChip(
    emoji: String,
    count: Int,
    hasReacted: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (hasReacted) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }
    val contentColor = if (hasReacted) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val stateDescription = if (hasReacted) ", reacted" else ""
    val semanticsDesc = "$emoji reaction, $count ${if (count == 1) "reaction" else "reactions"}$stateDescription"

    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = semanticsDesc
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(text = emoji, style = MaterialTheme.typography.bodySmall)
        Text(text = count.toString(), style = MaterialTheme.typography.labelSmall, color = contentColor)
    }
}

/**
 * Compact quoted-parent chip rendered above a reply message's bubble. Mirrors
 * the Bluesky DM reply chip for cross-surface consistency. `senderName == null`
 * (i.e. the parent is not in the loaded window) renders an italic "unavailable"
 * state and is non-tappable.
 */
@Composable
internal fun QuotedParentChip(
    senderName: String?,
    preview: String?,
    isUnavailable: Boolean,
    maxWidth: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val label = if (isUnavailable) "Original message unavailable" else (senderName ?: "Unknown")
    val previewText = if (isUnavailable) "" else (preview ?: "")

    Box(
        modifier = Modifier
            .widthIn(max = maxWidth)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
            .semantics(mergeDescendants = true) {
                if (!isUnavailable) {
                    role = Role.Button
                    contentDescription = "Replying to $label: $previewText"
                }
            }
            .clickable(enabled = !isUnavailable, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(if (previewText.isNotBlank()) 28.dp else 16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
            )
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isUnavailable) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    fontStyle = if (isUnavailable) FontStyle.Italic else FontStyle.Normal,
                    maxLines = 1,
                )
                if (previewText.isNotBlank()) {
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onCancel) {
            Icon(Icons.Default.Close, contentDescription = "Cancel reply")
        }
    }
}

@Composable
private fun MessageInputBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onAttachClick: () -> Unit,
    isSending: Boolean,
    isQuarantined: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(
            onClick = onAttachClick,
            enabled = !isQuarantined,
            modifier = Modifier
                .size(48.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
        ) {
            Icon(
                Icons.Default.AttachFile,
                contentDescription = "Attach",
                tint = if (isQuarantined) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        OutlinedTextField(
            value = if (isQuarantined) "" else text,
            onValueChange = onTextChange,
            placeholder = {
                Text(
                    if (isQuarantined) "Conversation paused. Reset to continue." else "Message",
                )
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                disabledBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
            singleLine = false,
            maxLines = 4,
            enabled = !isQuarantined,
        )

        if (isSending) {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        } else {
            FilledIconButton(
                onClick = onSend,
                enabled = text.isNotBlank() && !isQuarantined,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                ),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

private fun formatMessageTimestamp(epochMs: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - epochMs
    val sdf = when {
        diff < 86_400_000 -> java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
        diff < 604_800_000 -> java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault())
        else -> java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
    }
    return sdf.format(java.util.Date(epochMs))
}

/**
 * Layer 3 quarantine banner — sits between the conversation top bar and the
 * message list. Mirrors the iOS banner in `MLSConversationDetailView`. The
 * `[Reset]` action calls into `OrchestratorBridge.user_confirmed_manual_reset`
 * via the ViewModel; `[Learn more]` reveals the suspected DIDs in a dialog.
 */
@Composable
private fun QuarantineBanner(
    quarantine: QuarantineState,
    isResetting: Boolean,
    onReset: () -> Unit,
    onLearnMore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.PauseCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "This conversation is paused",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = quarantine.description +
                    " — sends are blocked until you reset the conversation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
            )
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(
            onClick = onLearnMore,
            enabled = !isResetting,
        ) {
            Text("Learn more", color = MaterialTheme.colorScheme.onErrorContainer)
        }
        Spacer(Modifier.size(4.dp))
        TextButton(
            onClick = onReset,
            enabled = !isResetting,
        ) {
            if (isResetting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.size(8.dp))
            } else {
                Icon(
                    Icons.Default.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.size(4.dp))
            }
            Text(
                "Reset conversation",
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
internal fun PendingDeviceAccessBanner() {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("pending_device_access_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Device Waiting for Approval",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = "Approve this device from an existing signed-in device or enter a 6-digit pairing code in Spaces & Backup settings to unlock encrypted messages.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.88f),
                )
            }
        }
    }
}

@Composable
private fun InvitationBanner(
    isAccepting: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Email,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Conversation Invitation",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = "Accept this invitation to join the conversation and send messages.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = onDecline,
                enabled = !isAccepting,
            ) {
                Text("Decline", color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.size(8.dp))
            Button(
                onClick = onAccept,
                enabled = !isAccepting,
            ) {
                if (isAccepting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text("Accept")
            }
        }
    }
}

@Composable
private fun InvitationActionBar(
    isAccepting: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onDecline,
                enabled = !isAccepting,
                modifier = Modifier.weight(1f),
            ) {
                Text("Decline")
            }
            Button(
                onClick = onAccept,
                enabled = !isAccepting,
                modifier = Modifier.weight(1f),
            ) {
                if (isAccepting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text("Accept")
            }
        }
    }
}

@Composable
internal fun QuarantineLearnMoreDialog(
    quarantine: QuarantineState,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Got it") }
        },
        title = { Text("Why is this conversation paused?") },
        text = {
            Column {
                Text(
                    "Catbird detected that one or more devices in this conversation " +
                        "have been sending invalid messages. To prevent the problem from " +
                        "spreading, your device has paused the conversation locally. " +
                        "You can keep reading older messages.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.size(12.dp))
                Text("Reason: ${quarantine.description}", style = MaterialTheme.typography.bodySmall)
                quarantine.sinceMs?.let {
                    Spacer(Modifier.size(6.dp))
                    Text(
                        "Paused since: ${formatMessageTimestamp(it)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (quarantine.suspectedDids.isNotEmpty()) {
                    Spacer(Modifier.size(12.dp))
                    Text("Suspected devices:", style = MaterialTheme.typography.labelMedium)
                    quarantine.suspectedDids.forEach { did ->
                        Text(
                            "• $did",
                            style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        )
                    }
                } else {
                    Spacer(Modifier.size(12.dp))
                    Text(
                        "We could not attribute the invalid messages to a specific device.",
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                    )
                }
                Spacer(Modifier.size(12.dp))
                Text(
                    "Tap Reset conversation to start a new MLS group with the current " +
                        "members. Existing messages stay readable; new messages can flow again.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}

@Composable
internal fun QuarantineResetConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) {
                Text("Reset", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        title = { Text("Reset conversation?") },
        text = {
            Text(
                "This rebuilds the MLS group for everyone. Existing messages stay " +
                    "visible. Once the server-mediated reset completes, sending will " +
                    "be re-enabled.",
            )
        },
    )
}

@Composable
private fun DecryptedImageBubble(
    embed: MLSImageEmbedData,
    caption: String,
    isOwn: Boolean,
    onImageClick: (ByteArray) -> Unit,
    loadImageBytes: suspend (MLSImageEmbedData) -> ByteArray,
    modifier: Modifier = Modifier
) {
    var imageBytes by remember(embed.blobId) { mutableStateOf<ByteArray?>(null) }
    var isLoading by remember(embed.blobId) { mutableStateOf(true) }
    var isError by remember(embed.blobId) { mutableStateOf(false) }
    val placeholderColor = MaterialTheme.colorScheme.surfaceVariant
    val errorColor = MaterialTheme.colorScheme.errorContainer

    val aspectRatio = if (embed.width > 0 && embed.height > 0) {
        (embed.width.toFloat() / embed.height.toFloat()).coerceIn(0.5f, 2.5f)
    } else {
        1f
    }

    LaunchedEffect(embed.blobId) {
        isLoading = true
        isError = false
        try {
            imageBytes = loadImageBytes(embed)
        } catch (e: Exception) {
            Timber.e(e, "Failed to load decrypted image for blob=${embed.blobId}")
            isError = true
        } finally {
            isLoading = false
        }
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .sizeIn(maxWidth = 260.dp, maxHeight = 360.dp)
                .aspectRatio(aspectRatio)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(enabled = imageBytes != null) {
                    imageBytes?.let { onImageClick(it) }
                },
            contentAlignment = Alignment.Center
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (isError) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Error loading image",
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Failed to load image",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else {
                imageBytes?.let { bytes ->
                    val context = LocalContext.current
                    val request = remember(bytes, embed.blobId) {
                        ImageRequest.Builder(context)
                            .data(bytes)
                            .memoryCacheKey("mls_blob_${embed.blobId}")
                            .crossfade(true)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = embed.altText ?: "Image attachment",
                        placeholder = remember(placeholderColor) {
                            ColorPainter(placeholderColor)
                        },
                        error = remember(errorColor) {
                            ColorPainter(errorColor)
                        },
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        if (caption.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = caption,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isOwn) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

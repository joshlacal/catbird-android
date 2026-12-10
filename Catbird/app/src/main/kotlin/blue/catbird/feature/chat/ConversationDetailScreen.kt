package blue.catbird.feature.chat

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.VerifiedUser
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.hilt.lifecycle.viewmodel.HiltViewModelFactory
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.chat.components.ChatMessageBubbleShell
import blue.catbird.feature.chat.components.ReplyPreviewBar
import blue.catbird.feature.chat.components.SystemMessage
import blue.catbird.feature.chat.components.TypingIndicatorBubble
import blue.catbird.feature.chat.components.formatMessageTimestamp
import blue.catbird.feature.chat.components.senderColorForDid
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.SentBubble
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailScreen(
    conversationId: String = "",
    showBackButton: Boolean = true,
    onBack: () -> Unit,
    onGroupDetailClick: (String) -> Unit = {},
    viewModel: ConversationDetailViewModel =
        run {
            val owner = checkNotNull(LocalViewModelStoreOwner.current)
            val context = LocalContext.current
            val factory =
                remember(owner) {
                    HiltViewModelFactory(
                        context = context,
                        delegateFactory =
                            (owner as? HasDefaultViewModelProviderFactory)?.defaultViewModelProviderFactory
                                ?: SavedStateViewModelFactory(),
                    )
                }
            val defaultExtras = (owner as? HasDefaultViewModelProviderFactory)?.defaultViewModelCreationExtras ?: CreationExtras.Empty
            val extras =
                remember(conversationId) {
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
    val view = LocalView.current
    val feedback = rememberCatbirdFeedback()
    val coroutineScope = rememberCoroutineScope()
    var fullScreenImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    // Message whose parent-reply chip was just tapped; briefly highlighted.
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }

    val seenMessageIds = remember(conversationId) { mutableSetOf<String>() }
    var messagesSeeded by remember(conversationId) { mutableStateOf(false) }
    var latestSeenTimestamp by remember(conversationId) { mutableLongStateOf(0L) }
    LaunchedEffect(conversationId, uiState.messages, uiState.isLoading) {
        if (!messagesSeeded) {
            if (!uiState.isLoading) {
                uiState.messages.forEach { seenMessageIds.add(it.id) }
                latestSeenTimestamp = uiState.messages.maxOfOrNull { it.timestamp } ?: 0L
                messagesSeeded = true
            }
        } else {
            val newlyArrived = uiState.messages.filter { it.id !in seenMessageIds }
            newlyArrived.forEach { seenMessageIds.add(it.id) }
            val hasNewIncoming =
                newlyArrived.any { msg ->
                    !msg.isOwn && !msg.isSystem && msg.timestamp >= latestSeenTimestamp
                }
            val newestTimestamp = uiState.messages.maxOfOrNull { it.timestamp } ?: latestSeenTimestamp
            if (newestTimestamp > latestSeenTimestamp) {
                latestSeenTimestamp = newestTimestamp
            }
            if (hasNewIncoming) {
                feedback.play(FeedbackMoment.MESSAGE_RECEIVED, view = view)
            }
        }
    }

    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            kotlinx.coroutines.delay(1500)
            highlightedMessageId = null
        }
    }

    val singlePhotoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
            onResult = { uri ->
                if (uri != null) {
                    viewModel.sendImageMessage(uri, context.contentResolver, altText = null, caption = "")
                }
            },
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

    LocalChatCompositionProbe.current?.let { probe -> SideEffect { probe(ChatCompositionProbe.SCREEN_ROOT) } }

    // Every draft change (typing, failed-send restore) is persisted synchronously by the
    // ViewModel, so the root reads it back here instead of observing the composer text.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.resume()
                } else if (event == Lifecycle.Event.ON_PAUSE) {
                    viewModel.background(viewModel.getDraft())
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.background(viewModel.getDraft())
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
            val semanticColors = LocalCatbirdSemanticColors.current
            Column(modifier = Modifier.displayCutoutPadding()) {
                TopAppBar(
                    title = {
                        Column(
                            modifier =
                                if (uiState.isGroup) {
                                    Modifier
                                        .minimumInteractiveComponentSize()
                                        .semantics {
                                            role = Role.Button
                                            contentDescription =
                                                "${uiState.conversationName}, ${uiState.memberCount} members, View group info"
                                        }.clickable {
                                            onGroupDetailClick(uiState.conversationId)
                                        }
                                } else {
                                    Modifier
                                },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.VerifiedUser,
                                    contentDescription = "End-to-end encrypted",
                                    modifier = Modifier.size(18.dp),
                                    tint = semanticColors.encryptionShield,
                                )
                                Text(
                                    text = uiState.conversationName,
                                    style = topBarInlineTitleStyle(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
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
                                            if (isMuted) {
                                                Icons.Default.Notifications
                                            } else {
                                                Icons.Default.NotificationsOff
                                            },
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
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(semanticColors.encryptionShield.copy(alpha = 0.12f))
                            .padding(horizontal = 16.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = semanticColors.encryptionShield,
                    )
                    Text(
                        text = " End-to-end encrypted",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        color = semanticColors.encryptionText,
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
                modifier = Modifier.navigationBarsPadding(),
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
                    MlsComposerSection(
                        conversationId = conversationId,
                        initialDraft = viewModel::getDraft,
                        draftRestored = uiState.draftRestored,
                        onDraftRestoredConsumed = viewModel::clearDraftRestored,
                        onTextChange = viewModel::onComposerTextChanged,
                        onSend = { text ->
                            if (text.isNotBlank()) {
                                feedback.play(FeedbackMoment.MESSAGE_SENT, view = view)
                            }
                            viewModel.sendMessage(text)
                        },
                        onAttachClick = {
                            singlePhotoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        isSending = uiState.isSending,
                        isQuarantined = uiState.quarantine != null,
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        modifier =
            Modifier
                .onGloballyPositioned { coordinates ->
                    // Distance from the bottom of this screen to the bottom of the window —
                    // i.e. the tab bar (plus system nav inset) the outer scaffold has
                    // already padded us above. Constant while this screen is visible.
                    val rootHeight = coordinates.findRootCoordinates().size.height
                    val screenBottom = coordinates.positionInRoot().y + coordinates.size.height
                    consumedBottomPx = (rootHeight - screenBottom).roundToInt().coerceAtLeast(0)
                }.consumeWindowInsets(PaddingValues(bottom = with(density) { consumedBottomPx.toDp() }))
                .imePadding(),
    ) { padding ->
        if (uiState.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            BoxWithConstraints(
                modifier =
                    Modifier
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
                        val lastIndex =
                            listState.layoutInfo.visibleItemsInfo
                                .lastOrNull()
                                ?.index ?: 0
                        total > 0 && lastIndex >= total - 5
                    }.distinctUntilChanged()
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
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .testTag("chat_message_list")
                            .padding(horizontal = 12.dp),
                ) {
                    itemsIndexed(
                        messages,
                        key = { _, message -> message.id },
                        contentType = { _, message -> if (message.isSystem) "system" else "message" },
                    ) { index, message ->
                        LocalChatCompositionProbe.current?.let { probe ->
                            SideEffect { probe(ChatCompositionProbe.MESSAGE_ROW) }
                        }
                        val prevMessage = messages.getOrNull(index + 1) // +1 because reversed
                        val nextMessage = messages.getOrNull(index - 1)

                        val isSameSenderAsPrev =
                            prevMessage != null &&
                                MlsSdkManager.canonicalDidEquals(prevMessage.senderDid, message.senderDid) &&
                                !prevMessage.isSystem &&
                                !message.isSystem

                        val isSameSenderAsNext =
                            nextMessage != null &&
                                MlsSdkManager.canonicalDidEquals(nextMessage.senderDid, message.senderDid) &&
                                !nextMessage.isSystem &&
                                !message.isSystem

                        // Show timestamp between message groups (when sender changes or >5min gap)
                        val showTimestamp =
                            prevMessage == null ||
                                !MlsSdkManager.canonicalDidEquals(prevMessage.senderDid, message.senderDid) ||
                                (message.timestamp - prevMessage.timestamp) > 300_000

                        if (showTimestamp && !message.isSystem) {
                            Spacer(Modifier.height(8.dp))
                            val formattedTimestamp =
                                remember(message.timestamp) {
                                    formatMessageTimestamp(message.timestamp)
                                }
                            Text(
                                text = formattedTimestamp,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            Spacer(Modifier.height(4.dp))
                        }

                        if (message.isSystem) {
                            SystemMessage(text = message.text)
                        } else {
                            // Resolve the reply parent from the loaded window. Absent
                            // parent (paged out / deleted) → render "unavailable".
                            val replyParentId = message.replyTo?.messageId
                            val replyParent =
                                replyParentId?.let { pid ->
                                    messageMap[pid]
                                }
                            val replyParentName =
                                replyParent?.let {
                                    it.senderName ?: if (it.isOwn) "You" else it.senderDid.takeLast(12)
                                }
                            val replyParentPreview =
                                replyParent?.let {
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
                                },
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
                    modifier =
                        Modifier
                            .padding(8.dp)
                            .background(
                                MaterialTheme.colorScheme.errorContainer,
                                RoundedCornerShape(8.dp),
                            ).padding(horizontal = 12.dp, vertical = 6.dp),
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
                    modifier =
                        Modifier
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
            onDismiss = { showReportSheet = false },
        )
    }

    if (fullScreenImageBytes != null) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullScreenImageBytes = null },
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(androidx.compose.ui.graphics.Color.Black)
                        .clickable { fullScreenImageBytes = null },
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = fullScreenImageBytes,
                    contentDescription = "Full screen image",
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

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
    val senderColor =
        remember(message.senderDid) {
            senderColorForDid(message.senderDid)
        }
    var showReactionsPopup by remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val clipboardScope = rememberCoroutineScope()
    val copyableText = remember(message.parsedMessage) { mlsCopyableText(message.parsedMessage) }
    val highlightColor by animateColorAsState(
        targetValue =
            if (isHighlighted) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            } else {
                androidx.compose.ui.graphics.Color.Transparent
            },
        label = "replyHighlight",
    )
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
            isOwn -> SentBubble
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val bubbleBrush = if (isOwn && !isFailed) sentGradientBrush else null
    val grouped =
        remember(reactions, ownDid) {
            groupReactionsByEmoji(reactions, ownDid)
        }

    ChatMessageBubbleShell(
        isOwn = isOwn,
        maxWidth = maxWidth,
        bubbleBackgroundColor = normalBg,
        bubbleBackgroundBrush = bubbleBrush,
        rowHighlightColor = highlightColor,
        showSenderName = showSenderName,
        senderName = message.senderName ?: message.senderDid.takeLast(12),
        senderColor = senderColor,
        hasReplyRef = hasReplyRef,
        replyParentName = replyParentName,
        replyParentPreview = replyParentPreview,
        isReplyParentUnavailable = replyParentName == null,
        onQuotedParentClick = onQuotedParentClick,
        deliveryStatus = message.deliveryStatus,
        timestampMs = message.timestamp,
        onRetrySend = { onRetrySend(message.id) },
        onLongClick = { showReactionsPopup = true },
        overlayMenu = {
            DropdownMenu(
                expanded = showReactionsPopup,
                onDismissRequest = { showReactionsPopup = false },
                modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MLS_QUICK_REACTIONS.forEach { emoji ->
                        Box(
                            modifier =
                                Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(CircleShape)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "React with $emoji"
                                    }.clickable {
                                        onToggleReaction(emoji)
                                        showReactionsPopup = false
                                    }.padding(8.dp),
                            contentAlignment = Alignment.Center,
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
                copyableText?.let { text ->
                    DropdownMenuItem(
                        text = { Text("Copy text") },
                        leadingIcon = {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                        },
                        onClick = {
                            showReactionsPopup = false
                            clipboardScope.launch {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("message", text)))
                            }
                        },
                    )
                }
            }
        },
        reactions =
            if (grouped.isNotEmpty()) {
                {
                    Row(
                        modifier =
                            Modifier
                                .padding(top = 4.dp, start = if (isOwn) 0.dp else 8.dp, end = if (isOwn) 8.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        grouped.forEach { group ->
                            ReactionChip(
                                emoji = group.emoji,
                                count = group.count,
                                hasReacted = group.hasReacted,
                                onClick = { onToggleReaction(group.emoji) },
                            )
                        }
                    }
                }
            } else {
                null
            },
    ) {
        val bubbleTextColor =
            when {
                isFailed -> MaterialTheme.colorScheme.onErrorContainer
                isOwn -> sentTextColor
                else -> MaterialTheme.colorScheme.onSurface
            }
        when (val parsed = message.parsedMessage) {
            is ParsedMlsMessage.ImageMessage -> {
                DecryptedImageBubble(
                    embed = parsed.embed,
                    caption = parsed.caption,
                    captionColor = bubbleTextColor,
                    onImageClick = onImageClick,
                    loadImageBytes = loadImageBytes,
                )
            }
            is ParsedMlsMessage.PlainText -> {
                val displayText =
                    if (isOwn) {
                        val highlight = remember(bubbleTextColor) { sentBubbleHighlightStyle(bubbleTextColor) }
                        blue.catbird.ui.components
                            .rememberHighlightedPostText(parsed.text, highlight)
                    } else {
                        blue.catbird.ui.components
                            .rememberHighlightedPostText(parsed.text)
                    }
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = bubbleTextColor,
                )
            }
        }
    }
}

@Composable
internal fun ReactionChip(
    emoji: String,
    count: Int,
    hasReacted: Boolean,
    onClick: () -> Unit,
) {
    val containerColor =
        if (hasReacted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        }
    val contentColor =
        if (hasReacted) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    val stateDescription = if (hasReacted) ", reacted" else ""
    val semanticsDesc = "$emoji reaction, $count ${if (count == 1) "reaction" else "reactions"}$stateDescription"

    Row(
        modifier =
            Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(12.dp))
                .background(containerColor)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = semanticsDesc
                }.clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = emoji, style = MaterialTheme.typography.bodySmall)
        Text(text = count.toString(), style = MaterialTheme.typography.labelSmall, color = contentColor)
    }
}

/** Same seven quick reactions, in the same order, as the Bluesky DM actions sheet. */
internal val MLS_QUICK_REACTIONS = listOf("👍", "😆", "❤️", "😢", "😮", "🔥", "🎉")

/** Text the long-press "Copy text" action copies, or null when there is nothing to copy. */
internal fun mlsCopyableText(parsed: ParsedMlsMessage): String? =
    when (parsed) {
        is ParsedMlsMessage.PlainText -> parsed.text
        is ParsedMlsMessage.ImageMessage -> parsed.caption
    }.takeIf { it.isNotBlank() }

/**
 * Owns the draft text so a keystroke recomposes only the composer, never the screen root,
 * top bar or message list. Applies [draftRestored] (failed or blocked send) in place.
 */
@Composable
private fun MlsComposerSection(
    conversationId: String,
    initialDraft: () -> String,
    draftRestored: String?,
    onDraftRestoredConsumed: () -> Unit,
    onTextChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onAttachClick: () -> Unit,
    isSending: Boolean,
    isQuarantined: Boolean,
) {
    var inputText by rememberSaveable(conversationId) { mutableStateOf(initialDraft()) }
    LaunchedEffect(draftRestored) {
        draftRestored?.let { restored ->
            inputText = restored
            onDraftRestoredConsumed()
        }
    }
    MessageInputBar(
        text = inputText,
        onTextChange = {
            inputText = it
            onTextChange(it)
        },
        onSend = {
            onSend(inputText)
            inputText = ""
        },
        onAttachClick = onAttachClick,
        isSending = isSending,
        isQuarantined = isQuarantined,
    )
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
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(
            onClick = onAttachClick,
            enabled = !isQuarantined,
            modifier =
                Modifier
                    .size(48.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
        ) {
            Icon(
                Icons.Default.AttachFile,
                contentDescription = "Attach",
                tint =
                    if (isQuarantined) {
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
            colors =
                OutlinedTextFieldDefaults.colors(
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
                colors =
                    IconButtonDefaults.filledIconButtonColors(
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
        modifier =
            Modifier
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
                text =
                    quarantine.description +
                        " — sends are blocked until you reset the conversation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
            )
        }
    }
    Row(
        modifier =
            Modifier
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
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("pending_device_access_banner"),
    ) {
        Row(
            modifier =
                Modifier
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
                    text =
                        "Approve this device from an existing signed-in device or enter a 6-digit pairing " +
                            "code in Spaces & Backup settings to unlock encrypted messages.",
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
        modifier =
            Modifier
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
            modifier =
                Modifier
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
    captionColor: androidx.compose.ui.graphics.Color,
    onImageClick: (ByteArray) -> Unit,
    loadImageBytes: suspend (MLSImageEmbedData) -> ByteArray,
    modifier: Modifier = Modifier,
) {
    var imageBytes by remember(embed.blobId) { mutableStateOf<ByteArray?>(null) }
    var isLoading by remember(embed.blobId) { mutableStateOf(true) }
    var isError by remember(embed.blobId) { mutableStateOf(false) }
    val placeholderColor = MaterialTheme.colorScheme.surfaceVariant
    val errorColor = MaterialTheme.colorScheme.errorContainer

    val aspectRatio =
        if (embed.width > 0 && embed.height > 0) {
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
            modifier =
                Modifier
                    .sizeIn(maxWidth = 260.dp, maxHeight = 360.dp)
                    .aspectRatio(aspectRatio)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(enabled = imageBytes != null) {
                        imageBytes?.let { onImageClick(it) }
                    },
            contentAlignment = Alignment.Center,
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            } else if (isError) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Error loading image",
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Failed to load image",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                imageBytes?.let { bytes ->
                    val context = LocalContext.current
                    val request =
                        remember(bytes, embed.blobId) {
                            ImageRequest
                                .Builder(context)
                                .data(bytes)
                                .memoryCacheKey("mls_blob_${embed.blobId}")
                                .crossfade(true)
                                .build()
                        }
                    AsyncImage(
                        model = request,
                        contentDescription = embed.altText ?: "Image attachment",
                        placeholder =
                            remember(placeholderColor) {
                                ColorPainter(placeholderColor)
                            },
                        error =
                            remember(errorColor) {
                                ColorPainter(errorColor)
                            },
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        if (caption.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = caption,
                style = MaterialTheme.typography.bodyMedium,
                color = captionColor,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

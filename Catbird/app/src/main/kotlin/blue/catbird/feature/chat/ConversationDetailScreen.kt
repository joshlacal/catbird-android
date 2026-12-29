package blue.catbird.feature.chat

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.chat.components.ChatMessageActionsSheet
import blue.catbird.feature.chat.components.ChatMessageBubbleShell
import blue.catbird.feature.chat.components.ConversationLifecycleDraftEffect
import blue.catbird.feature.chat.components.DecryptedImageBubble
import blue.catbird.feature.chat.components.EncryptedChatPhoto
import blue.catbird.feature.chat.components.EncryptedChatPhotoViewer
import blue.catbird.feature.chat.components.IncomingMessageFeedbackEffect
import blue.catbird.feature.chat.components.PhotoReviewDialog
import blue.catbird.feature.chat.components.ReplyPreviewBar
import blue.catbird.feature.chat.components.ReverseListPaginationEffect
import blue.catbird.feature.chat.components.SystemMessage
import blue.catbird.feature.chat.components.TypingIndicatorBubble
import blue.catbird.feature.chat.components.formatMessageTimestamp
import blue.catbird.feature.chat.components.nestedScaffoldImePadding
import blue.catbird.feature.chat.components.rememberConversationViewModel
import blue.catbird.feature.chat.components.senderColorForDid
import blue.catbird.feature.chat.voice.MLSAudioEmbedData
import blue.catbird.feature.chat.voice.VoiceMessageBubble
import blue.catbird.feature.chat.voice.VoiceMessageRecorder
import blue.catbird.feature.chat.voice.VoicePlaybackState
import blue.catbird.feature.chat.voice.VoiceRecordButton
import blue.catbird.feature.chat.voice.VoiceRecorderBar
import blue.catbird.feature.chat.voice.VoiceRecorderErrorReason
import blue.catbird.feature.chat.voice.VoiceRecordingState
import blue.catbird.feature.chat.voice.parseVoiceEmbed
import blue.catbird.feature.chat.workspaces.ChannelArchiveScrollbackBar
import blue.catbird.feature.chat.workspaces.ChannelHeaderBadgesRow
import blue.catbird.feature.chat.workspaces.ChannelTranscriptBanners
import blue.catbird.feature.chat.workspaces.ChannelTranscriptContext
import blue.catbird.feature.chat.workspaces.CollapsedBlockedChannelMessageRow
import blue.catbird.feature.chat.workspaces.ReadOnlyChannelComposerNotice
import blue.catbird.feature.composer.BluemojiPickerViewModel
import blue.catbird.feature.moderation.ReportSheet
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.PeerRepinProposalInfo
import blue.catbird.mls.unsupportedAttachmentLabel
import blue.catbird.security.BiometricPromptHelper
import blue.catbird.security.findFragmentActivity
import blue.catbird.security.rememberBiometricAuthManager
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.SentBubble
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.adaptive.adaptiveDialogWidth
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailScreen(
    conversationId: String = "",
    showBackButton: Boolean = true,
    onBack: () -> Unit,
    onGroupDetailClick: (String) -> Unit = {},
    channelContext: ChannelTranscriptContext? = null,
    onRetryChannelHostSync: () -> Unit = {},
    onReconcileChannelDrift: () -> Unit = {},
    onOpenChannelMembers: (() -> Unit)? = null,
    onSignInApprovingMember: ((String) -> Unit)? = null,
    onLoadChannelScrollback: (() -> Unit)? = null,
    onRequestChannelEraRoll: (() -> Unit)? = null,
    onRefreshChannelAuthOutage: (() -> Unit)? = null,
    viewModel: ConversationDetailViewModel =
        rememberConversationViewModel(
            keyPrefix = "mls_",
            conversationId = conversationId,
            "conversationId" to conversationId,
        ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val effectiveChannelContext = channelContext ?: uiState.channelContext
    var revealedBlockedMessageIds by remember(conversationId) { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(channelContext) {
        viewModel.updateChannelContext(channelContext)
    }
    val voicePlaybackState by viewModel.voicePlaybackState.collectAsStateWithLifecycle()
    val listState = rememberSaveable(conversationId, saver = LazyListState.Saver) { LazyListState() }
    var showOverflow by rememberSaveable { mutableStateOf(false) }
    var showMuteSheet by rememberSaveable { mutableStateOf(false) }
    var showLeaveDialog by rememberSaveable { mutableStateOf(false) }
    var showLearnMoreDialog by rememberSaveable { mutableStateOf(false) }
    var showResetConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var showReportSheet by rememberSaveable { mutableStateOf(false) }
    var showBlockConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var selectedMessageForActionsId by remember { mutableStateOf<String?>(null) }
    val selectedMessageForActions =
        remember(uiState.messages, selectedMessageForActionsId) {
            selectedMessageForActionsId?.let { id -> uiState.messages.firstOrNull { it.id == id } }
        }
    val isMuted = isMutedNow(uiState.mutedUntil)

    val context = LocalContext.current
    val view = LocalView.current
    val feedback = rememberCatbirdFeedback()
    val coroutineScope = rememberCoroutineScope()
    val biometricAuthManager = rememberBiometricAuthManager()
    val isChatUnlocked by (biometricAuthManager?.isChatUnlocked ?: remember { MutableStateFlow(false) })
        .collectAsStateWithLifecycle()
    val isConversationLocked =
        !isChatUnlocked && biometricAuthManager?.isConversationLocked(conversationId, isMls = true) == true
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

    LaunchedEffect(isConversationLocked, conversationId) {
        if (isConversationLocked) {
            triggerChatUnlock()
        }
    }

    if (isConversationLocked) {
        AppLockOverlay(onUnlockClick = triggerChatUnlock)
        return
    }

    val voicePermissionDeniedText = stringResource(R.string.voice_permission_denied)
    val voiceTooShortText = stringResource(R.string.voice_recording_too_short)
    val voiceUnavailableText = stringResource(R.string.voice_recorder_unavailable)
    val voiceRecorder =
        remember(context, conversationId) {
            lateinit var recorder: VoiceMessageRecorder
            recorder =
                VoiceMessageRecorder(
                    context = context,
                    scope = coroutineScope,
                    onMaxDurationReached = { clip ->
                        viewModel.sendVoiceMessage(clip.pcmFile, clip.sampleRate) { ok ->
                            if (ok) {
                                feedback.play(FeedbackMoment.MESSAGE_SENT, view = view)
                                recorder.markSendComplete()
                            } else {
                                recorder.markSendFailed()
                            }
                        }
                    },
                )
            recorder
        }
    val voiceRecordingState by voiceRecorder.state.collectAsStateWithLifecycle()
    DisposableEffect(voiceRecorder) {
        onDispose { voiceRecorder.cancel() }
    }
    LaunchedEffect(voiceRecordingState) {
        val err = voiceRecordingState as? VoiceRecordingState.Error ?: return@LaunchedEffect
        val message =
            when (err.reason) {
                VoiceRecorderErrorReason.PERMISSION_DENIED -> voicePermissionDeniedText
                VoiceRecorderErrorReason.RECORDING_TOO_SHORT -> voiceTooShortText
                VoiceRecorderErrorReason.RECORDER_UNAVAILABLE -> voiceUnavailableText
                VoiceRecorderErrorReason.SEND_FAILED -> null
            }
        voiceRecorder.clearError()
        if (message != null) {
            snackbarHostState.showSnackbar(message)
        }
    }
    val recordAudioPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                voiceRecorder.start(locked = true)
            } else {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(voicePermissionDeniedText)
                }
            }
        }
    val startVoiceRecording: () -> Unit = {
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        if (granted) {
            voiceRecorder.start(locked = true)
        } else {
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    var selectedPhoto by remember(conversationId) { mutableStateOf<EncryptedChatPhoto?>(null) }
    // Message whose parent-reply chip was just tapped; briefly highlighted.
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }

    IncomingMessageFeedbackEffect(
        conversationId = conversationId,
        messages = uiState.messages,
        isLoading = uiState.isLoading,
        messageId = { it.id },
        messageTimestampMs = { it.timestamp },
        isIncomingAlertable = { !it.isOwn && !it.isSystem },
        feedback = feedback,
        view = view,
    )

    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            kotlinx.coroutines.delay(1500)
            highlightedMessageId = null
        }
    }

    val singlePhotoPickerLauncher =
        key(conversationId) {
            rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                uri?.let { viewModel.reviewPhoto(ChatPhotoSelection.Gallery(it)) }
            }
        }

    uiState.photoForReview?.let { selection ->
        PhotoReviewDialog(
            selection = selection,
            isSending = uiState.isSending,
            error = uiState.photoSendError,
            onDismiss = { viewModel.reviewPhoto(null) },
            onSend = { caption, alt ->
                viewModel.sendReviewedPhoto(context.contentResolver, alt.ifBlank { null }, caption)
            },
        )
    }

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
    ConversationLifecycleDraftEffect(
        onResume = viewModel::resume,
        onBackground = viewModel::background,
        getDraft = viewModel::getDraft,
    )

    uiState.activeRepinProposal?.let { proposal ->
        PeerRepinReviewDialog(
            proposal = proposal,
            isConfirming = uiState.isConfirmingRepin,
            onConfirm = {
                viewModel.confirmPeerRepin(proposal.did, proposal.offeredHeadHex)
            },
            onDismiss = viewModel::dismissPeerRepinReview,
        )
    }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            val semanticColors = LocalCatbirdSemanticColors.current
            Column {
                TopAppBar(
                    windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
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
                                    text =
                                        effectiveChannelContext?.let { "#${it.channelName}" }
                                            ?: uiState.conversationName,
                                    style = topBarInlineTitleStyle(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (effectiveChannelContext != null) {
                                ChannelHeaderBadgesRow(context = effectiveChannelContext)
                            } else if (uiState.isGroup && uiState.memberCount > 0) {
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
                        if (effectiveChannelContext != null && onOpenChannelMembers != null) {
                            val membersCd = stringResource(R.string.workspaces_channel_members_action)
                            IconButton(
                                onClick = onOpenChannelMembers,
                                modifier = Modifier.minimumInteractiveComponentSize().testTag("channel_members_drawer_button"),
                            ) {
                                Icon(Icons.Filled.Groups, contentDescription = membersCd)
                            }
                        }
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
                                if (effectiveChannelContext != null && onOpenChannelMembers != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.workspaces_channel_members_action)) },
                                        leadingIcon = { Icon(Icons.Filled.Groups, contentDescription = null) },
                                        onClick = {
                                            showOverflow = false
                                            onOpenChannelMembers()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.workspaces_channel_notif_action)) },
                                        leadingIcon = { Icon(Icons.Default.Notifications, contentDescription = null) },
                                        onClick = {
                                            showOverflow = false
                                            onOpenChannelMembers()
                                        },
                                    )
                                }
                                if (uiState.isGroup) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.chat_group_info)) },
                                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                        onClick = {
                                            showOverflow = false
                                            onGroupDetailClick(uiState.conversationId)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (isMuted) stringResource(R.string.lists_unmute) else stringResource(R.string.lists_mute),
                                        )
                                    },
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
                                        showLeaveDialog = true
                                    },
                                )
                                if (!uiState.isGroup && uiState.peerDid != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.chat_report_spam)) },
                                        leadingIcon = { Icon(Icons.Default.Warning, contentDescription = null) },
                                        onClick = {
                                            showOverflow = false
                                            showReportSheet = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.chat_block_sender),
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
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
                            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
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
                        text = stringResource(R.string.chat_end_to_end_encrypted),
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

                uiState.witnessAnomaly?.let {
                    WitnessAnomalyThreadBanner()
                }

                uiState.peerRepinAlertDids.firstOrNull()?.let { changedPeerDid ->
                    PeerSafetyKeyChangedBanner(
                        peerDid = changedPeerDid,
                        isLoadingProposal = uiState.isLoadingRepinProposal,
                        onReviewAndVerify = { viewModel.openPeerRepinReview(changedPeerDid) },
                    )
                }

                if (uiState.isPendingInvitation) {
                    InvitationBanner(
                        isAccepting = uiState.isAcceptingInvitation,
                        onAccept = { viewModel.acceptInvitation() },
                        onDecline = { viewModel.declineInvitation() },
                    )
                }

                effectiveChannelContext?.let { ctx ->
                    ChannelTranscriptBanners(
                        context = ctx,
                        onRetryHostSync = onRetryChannelHostSync,
                        onReconcileDrift = onReconcileChannelDrift,
                        onSignInApprovingMember = onSignInApprovingMember,
                        onOpenChannelMembers = onOpenChannelMembers,
                        onRefreshAuthOutage = onRefreshChannelAuthOutage,
                    )
                }
            }
        },
        bottomBar = {
            Column(
                modifier =
                    Modifier
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                        ).navigationBarsPadding(),
            ) {
                if (effectiveChannelContext != null && !effectiveChannelContext.canViewerPost) {
                    ReadOnlyChannelComposerNotice(context = effectiveChannelContext)
                } else if (uiState.isPendingInvitation) {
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
                        mentionStateFlow = viewModel.mentionState,
                        onValueChange = viewModel::onComposerValueChanged,
                        onMentionSelected = viewModel::onMentionSelected,
                        onDismissMentions = viewModel::dismissMentions,
                        onSend = { text ->
                            if (text.isNotBlank()) {
                                feedback.play(FeedbackMoment.MESSAGE_SENT, view = view)
                            }
                            viewModel.sendMessage(text)
                        },
                        attachmentButton = {
                            val owner = viewModel.currentUserDid
                            key(conversationId, owner) {
                                ChatAttachmentButton(
                                    enabled =
                                        owner.isNotBlank() &&
                                            !uiState.isSending &&
                                            !uiState.isPendingDeviceAccess &&
                                            uiState.quarantine == null,
                                    onPhoto = {
                                        singlePhotoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    },
                                ) { dismiss ->
                                    val catalog = hiltViewModel<BluemojiPickerViewModel>().catalog
                                    ChatBluemojiSheet(
                                        ownerDid = owner,
                                        search = catalog::search,
                                        imageData = catalog::imageData,
                                        onReview = viewModel::reviewPhoto,
                                        onDismiss = dismiss,
                                    )
                                }
                            }
                        },
                        isSending = uiState.isSending,
                        isQuarantined = uiState.quarantine != null,
                        voiceRecordingState = voiceRecordingState,
                        onRecordVoice =
                            startVoiceRecording.takeIf {
                                !uiState.isPendingDeviceAccess && viewModel.currentUserDid.isNotBlank()
                            },
                        onCancelVoiceRecording = voiceRecorder::cancel,
                        onSendVoiceRecording = {
                            coroutineScope.launch {
                                val clip = voiceRecorder.stopForSend() ?: return@launch
                                viewModel.sendVoiceMessage(clip.pcmFile, clip.sampleRate) { ok ->
                                    if (ok) {
                                        feedback.play(FeedbackMoment.MESSAGE_SENT, view = view)
                                        voiceRecorder.markSendComplete()
                                    } else {
                                        voiceRecorder.markSendFailed()
                                    }
                                }
                            }
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        modifier = Modifier.nestedScaffoldImePadding(),
    ) { padding ->
        if (uiState.isLoading) {
            Box(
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

                // Load older messages when the user scrolls near the start of
                // history. `reverseLayout = true` puts the oldest message at the
                // largest index, so the tail of visibleItemsInfo is the oldest.
                ReverseListPaginationEffect(
                    listState = listState,
                    onLoadOlder = {
                        viewModel.loadOlderMessages()
                        if (effectiveChannelContext?.scrollbackState?.hasMore == true) {
                            onLoadChannelScrollback?.invoke()
                        }
                    },
                )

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
                                        is ParsedMlsMessage.UnsupportedAttachment ->
                                            parsed.caption.ifBlank {
                                                unsupportedAttachmentLabel(parsed.embedType).substringBefore('\n')
                                            }
                                    }
                                }
                            val renderMessageBubble: @Composable () -> Unit = {
                                MessageBubble(
                                    message = message,
                                    maxWidth = maxBubbleWidth,
                                    isGroup = uiState.isGroup || effectiveChannelContext != null,
                                    showSenderName =
                                        (uiState.isGroup || effectiveChannelContext != null) &&
                                            !message.isOwn &&
                                            !isSameSenderAsPrev,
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
                                    onLongPress = {
                                        val canShowActions =
                                            message.deliveryStatus == MessageDeliveryStatus.DELIVERED ||
                                                mlsCopyableText(message.parsedMessage) != null
                                        if (canShowActions) {
                                            selectedMessageForActionsId = message.id
                                        }
                                    },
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
                                    onImageClick = { selectedPhoto = it },
                                    loadImageBytes = { embed ->
                                        viewModel.loadImageBytes(embed)
                                    },
                                    voicePlaybackState = voicePlaybackState,
                                    onToggleVoicePlayback = viewModel::toggleVoicePlayback,
                                    onSeekVoicePlayback = viewModel::seekVoicePlayback,
                                )
                            }
                            if (message.collapsedByLocalBlock) {
                                val isRevealed = message.id in revealedBlockedMessageIds
                                CollapsedBlockedChannelMessageRow(
                                    messageId = message.id,
                                    isRevealed = isRevealed,
                                    onToggleReveal = {
                                        revealedBlockedMessageIds =
                                            if (isRevealed) {
                                                revealedBlockedMessageIds - message.id
                                            } else {
                                                revealedBlockedMessageIds + message.id
                                            }
                                    },
                                    revealedContent = renderMessageBubble,
                                )
                            } else {
                                renderMessageBubble()
                            }
                        }

                        Spacer(Modifier.height(if (isSameSenderAsNext && !message.isSystem) 2.dp else 6.dp))
                    }
                    val scrollbackState = effectiveChannelContext?.scrollbackState
                    if (scrollbackState != null && onLoadChannelScrollback != null) {
                        item(key = "channel_archive_scrollback_bar", contentType = "archive_scrollback") {
                            ChannelArchiveScrollbackBar(
                                scrollbackState = scrollbackState,
                                canRollEra = effectiveChannelContext.canManageRoster,
                                onLoadOlderArchive = onLoadChannelScrollback,
                                onRequestEraRoll = { onRequestChannelEraRoll?.invoke() },
                            )
                        }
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
                Text(
                    if (uiState.isGroup) {
                        stringResource(
                            R.string.chat_leave_group_2,
                        )
                    } else {
                        stringResource(R.string.chat_leave_conversation_2)
                    },
                )
            },
            text = {
                Text(stringResource(R.string.chat_you_ll_no_longer_receive_messages))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLeaveDialog = false
                        viewModel.leaveConversation()
                    },
                ) {
                    Text(stringResource(R.string.chat_leave), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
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
            title = { Text(stringResource(R.string.chat_block_sender_2)) },
            text = {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                ) {
                    Text(stringResource(R.string.chat_they_will_not_be_able_to))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBlockConfirmDialog = false
                        uiState.peerDid?.let { viewModel.blockUser(it) }
                    },
                ) {
                    Text(stringResource(R.string.lists_block), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBlockConfirmDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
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

    selectedPhoto?.let { photo ->
        EncryptedChatPhotoViewer(photo, onDismiss = { selectedPhoto = null })
    }

    selectedMessageForActions?.let { msg ->
        val isSettled = msg.deliveryStatus == MessageDeliveryStatus.DELIVERED && !msg.isSystem
        ChatMessageActionsSheet(
            copyableText = mlsCopyableText(msg.parsedMessage),
            canReact = isSettled,
            canReply = isSettled,
            onDismiss = { selectedMessageForActionsId = null },
            onReact = { emoji -> viewModel.toggleReaction(msg.id, emoji) },
            onReply = { viewModel.setReplyTarget(msg.id) },
            onDeleteForSelf = null,
            onReport = null,
        )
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
    onLongPress: () -> Unit,
    onQuotedParentClick: () -> Unit,
    onImageClick: (EncryptedChatPhoto) -> Unit,
    loadImageBytes: suspend (MLSImageEmbedData) -> ByteArray,
    voicePlaybackState: VoicePlaybackState = VoicePlaybackState(),
    onToggleVoicePlayback: (String, MLSAudioEmbedData) -> Unit = { _, _ -> },
    onSeekVoicePlayback: (String, Float) -> Unit = { _, _ -> },
) {
    val isOwn = message.isOwn
    val isFailed = message.deliveryStatus.isFailed
    val senderColor =
        remember(message.senderDid) {
            senderColorForDid(message.senderDid)
        }
    val highlightColor by animateColorAsState(
        targetValue =
            if (isHighlighted) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            } else {
                androidx.compose.ui.graphics.Color.Transparent
            },
        animationSpec = CatbirdMotion.effectsFast(),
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
        onLongClick = onLongPress,
        reactions =
            if (grouped.isNotEmpty()) {
                {
                    FlowRow(
                        modifier =
                            Modifier
                                .padding(top = 4.dp, start = if (isOwn) 0.dp else 8.dp, end = if (isOwn) 8.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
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
                // MLS payloads carry no facets (wire format unchanged): detect locally at render.
                ChatBubbleText(text = parsed.text, ink = bubbleTextColor, isSentBubble = isOwn)
            }
            is ParsedMlsMessage.UnsupportedAttachment -> {
                val voiceEmbed =
                    if (parsed.embedType == "audio") {
                        remember(message.text) { parseVoiceEmbed(message.text) }
                    } else {
                        null
                    }
                if (voiceEmbed != null) {
                    VoiceMessageBubble(
                        embed = voiceEmbed,
                        playbackState = voicePlaybackState,
                        isActiveMessage = voicePlaybackState.activeMessageId == message.id,
                        isError = voicePlaybackState.errorMessageId == message.id,
                        contentColor = bubbleTextColor,
                        onTogglePlayPause = { onToggleVoicePlayback(message.id, voiceEmbed) },
                        onSeek = { progress -> onSeekVoicePlayback(message.id, progress) },
                    )
                } else {
                    Column {
                        if (parsed.caption.isNotBlank()) {
                            ChatBubbleText(text = parsed.caption, ink = bubbleTextColor, isSentBubble = isOwn)
                        }
                        Text(
                            text = unsupportedAttachmentLabel(parsed.embedType),
                            style = MaterialTheme.typography.bodySmall,
                            color = bubbleTextColor,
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
                .semantics(mergeDescendants = true) {
                    contentDescription = semanticsDesc
                }.clickable(role = Role.Button, onClick = onClick)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(12.dp))
                .background(containerColor)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = emoji, style = MaterialTheme.typography.bodySmall)
        Text(text = count.toString(), style = MaterialTheme.typography.labelSmall, color = contentColor)
    }
}

/** Text the long-press "Copy text" action copies, or null when there is nothing to copy. */
internal fun mlsCopyableText(parsed: ParsedMlsMessage): String? =
    when (parsed) {
        is ParsedMlsMessage.PlainText -> parsed.text
        is ParsedMlsMessage.ImageMessage -> parsed.caption
        is ParsedMlsMessage.UnsupportedAttachment -> parsed.caption
    }.takeIf { it.isNotBlank() }

/**
 * Owns the draft text and strictly-local mention popup state so a keystroke recomposes only
 * the composer, never the screen root, top bar or message list. Applies [draftRestored]
 * (failed or blocked send) in place.
 */
@Composable
internal fun MlsComposerSection(
    conversationId: String,
    initialDraft: () -> String,
    draftRestored: String?,
    onDraftRestoredConsumed: () -> Unit,
    mentionStateFlow: StateFlow<MentionSuggestionsState> = remember { MutableStateFlow(MentionSuggestionsState()) },
    onValueChange: (TextFieldValue) -> Unit,
    onMentionSelected: (TextFieldValue) -> Unit = {},
    onDismissMentions: () -> Unit = {},
    onSend: (String) -> Unit,
    attachmentButton: @Composable () -> Unit,
    isSending: Boolean,
    isQuarantined: Boolean,
    voiceRecordingState: VoiceRecordingState = VoiceRecordingState.Idle,
    onRecordVoice: (() -> Unit)? = null,
    onCancelVoiceRecording: () -> Unit = {},
    onSendVoiceRecording: () -> Unit = {},
) {
    val mentionState by mentionStateFlow.collectAsStateWithLifecycle()
    var inputValue by rememberSaveable(conversationId, stateSaver = TextFieldValue.Saver) {
        val draft = initialDraft()
        mutableStateOf(TextFieldValue(text = draft, selection = TextRange(draft.length)))
    }
    var selectedSuggestionIndex by remember(mentionState.suggestions) { mutableIntStateOf(0) }

    LaunchedEffect(draftRestored) {
        if (draftRestored != null) {
            val restored = initialDraft()
            inputValue = TextFieldValue(text = restored, selection = TextRange(restored.length))
            onDraftRestoredConsumed()
        }
    }
    LaunchedEffect(isQuarantined) {
        if (isQuarantined) {
            onDismissMentions()
        }
    }

    fun acceptSuggestion(suggestion: MentionSuggestion) {
        val token = mentionState.token ?: return
        val updated = applyMentionReplacement(inputValue, token, suggestion.handle)
        inputValue = updated
        onMentionSelected(updated)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (!isQuarantined && mentionState.isVisible) {
            MentionSuggestionsStrip(
                suggestions = mentionState.suggestions,
                isLoading = false,
                selectedIndex = selectedSuggestionIndex,
                showLocalBadge = false,
                onSelectMention = ::acceptSuggestion,
                testTagPrefix = "mls_mention_suggestions_strip",
            )
        }

        if (voiceRecordingState is VoiceRecordingState.Recording || voiceRecordingState is VoiceRecordingState.Processing) {
            VoiceRecorderBar(
                state = voiceRecordingState,
                onCancel = onCancelVoiceRecording,
                onSend = onSendVoiceRecording,
            )
        } else {
            MessageInputBar(
                value = inputValue,
                onValueChange = { next ->
                    inputValue = next
                    onValueChange(next)
                },
                onPreviewKeyEvent = { event ->
                    if (isQuarantined) {
                        false
                    } else {
                        handleMentionKeyEvent(
                            keyEvent = event,
                            mentionState = mentionState,
                            selectedIndex = selectedSuggestionIndex,
                            onSelectedIndexChange = { selectedSuggestionIndex = it },
                            onAccept = ::acceptSuggestion,
                            onDismiss = onDismissMentions,
                        )
                    }
                },
                onBlur = onDismissMentions,
                onSend = {
                    onSend(inputValue.text)
                    inputValue = TextFieldValue("")
                },
                attachmentButton = attachmentButton,
                isQuarantined = isQuarantined,
                onRecordVoice = onRecordVoice,
            )
        }
    }
}

@Composable
private fun MessageInputBar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onPreviewKeyEvent: (KeyEvent) -> Boolean = { false },
    onBlur: () -> Unit = {},
    onSend: () -> Unit,
    attachmentButton: @Composable () -> Unit,
    isQuarantined: Boolean = false,
    onRecordVoice: (() -> Unit)? = null,
) {
    var hadFocus by remember { mutableStateOf(false) }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        attachmentButton()

        OutlinedTextField(
            value = if (isQuarantined) TextFieldValue("") else value,
            onValueChange = onValueChange,
            placeholder = {
                Text(
                    if (isQuarantined) {
                        stringResource(
                            R.string.chat_conversation_paused_reset_to_continue,
                        )
                    } else {
                        stringResource(R.string.chat_message)
                    },
                )
            },
            modifier =
                Modifier
                    .weight(1f)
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
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                    unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                    disabledBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
            singleLine = false,
            maxLines = 4,
            enabled = !isQuarantined,
        )

        if (value.text.isBlank() && onRecordVoice != null && !isQuarantined) {
            VoiceRecordButton(
                enabled = true,
                onTapRecord = onRecordVoice,
            )
        } else {
            FilledIconButton(
                onClick = onSend,
                enabled = value.text.isNotBlank() && !isQuarantined,
                modifier = Modifier.size(48.dp).testTag("mls_send_button"),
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
                text = stringResource(R.string.chat_this_conversation_is_paused),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text =
                    quarantine.description +
                        stringResource(R.string.chat_sends_are_blocked_until_you_reset),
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
            Text(stringResource(R.string.chat_learn_more), color = MaterialTheme.colorScheme.onErrorContainer)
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
                stringResource(R.string.chat_reset_conversation),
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
                    text = stringResource(R.string.chat_device_waiting_for_approval),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text =
                        stringResource(R.string.chat_approve_this_device_from_an_existing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.88f),
                )
            }
        }
    }
}

@Composable
internal fun PeerSafetyKeyChangedBanner(
    peerDid: String,
    isLoadingProposal: Boolean,
    onReviewAndVerify: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(18.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("peer_identity_changed_banner"),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.chat_safety_key_changed),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = stringResource(R.string.chat_a_participant_s_encryption_identity_changed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f),
                )
            }
            OutlinedButton(
                onClick = onReviewAndVerify,
                enabled = !isLoadingProposal,
                shape = CircleShape,
                modifier = Modifier.testTag("peer_identity_review_button"),
            ) {
                if (isLoadingProposal) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.chat_verify))
                }
            }
        }
    }
}

@Composable
internal fun WitnessAnomalyThreadBanner() {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(18.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("conversation_witness_anomaly_banner"),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.chat_directory_integrity_warning),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text =
                        stringResource(R.string.chat_a_mismatch_was_detected_between_the),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                )
            }
        }
    }
}

@Composable
internal fun PeerRepinReviewDialog(
    proposal: PeerRepinProposalInfo,
    isConfirming: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val holdActive = proposal.holdRemainingMs > 0L
    val holdHours = ((proposal.holdRemainingMs + 3_599_999L) / 3_600_000L).coerceAtLeast(1L)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier =
            Modifier
                .adaptiveDialogWidth()
                .testTag("peer_repin_review_dialog"),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = { Icon(Icons.Default.VerifiedUser, contentDescription = null) },
        title = { Text(stringResource(R.string.chat_verify_new_safety_number), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.chat_compare_this_safety_number_out_of),
                    style = MaterialTheme.typography.bodySmall,
                )
                proposal.oldSafetyNumber?.let { oldNumber ->
                    Text(
                        text = stringResource(R.string.chat_previous_safety_number),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = oldNumber,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    text = stringResource(R.string.chat_new_safety_number),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = proposal.safetyNumber,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("peer_repin_safety_number"),
                )
                if (holdActive) {
                    Text(
                        text = stringResource(R.string.chat_safety_hold_active_re_pinning_unlocks, holdHours),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !holdActive && !isConfirming,
                shape = CircleShape,
                modifier = Modifier.testTag("peer_repin_confirm_button"),
            ) {
                if (isConfirming) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(R.string.chat_verify_re_pin))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = CircleShape) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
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
                    text = stringResource(R.string.chat_conversation_invitation),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = stringResource(R.string.chat_accept_this_invitation_to_join_the),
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
                Text(stringResource(R.string.chat_decline), color = MaterialTheme.colorScheme.onPrimaryContainer)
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
                Text(stringResource(R.string.chat_accept))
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
                Text(stringResource(R.string.chat_decline))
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
                Text(stringResource(R.string.chat_accept))
            }
        }
    }
}

@Composable
internal fun QuarantineLearnMoreDialog(
    quarantine: QuarantineState,
    onDismiss: () -> Unit,
) {
    var showTechnicalDetails by rememberSaveable { mutableStateOf(false) }
    val memberLabels =
        quarantine.suspectedMemberLabels.ifEmpty {
            if (quarantine.suspectedDids.isNotEmpty()) {
                listOf(EncryptedChatCopy.QUARANTINE_UNRECOGNIZED_DEVICE_LABEL)
            } else {
                emptyList()
            }
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_got_it)) }
        },
        title = { Text(stringResource(R.string.chat_why_is_this_conversation_paused)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.chat_catbird_detected_that_one_or_more),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(12.dp))
                Text(
                    stringResource(R.string.chat_reason, quarantine.description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                quarantine.sinceMs?.let {
                    Spacer(Modifier.size(4.dp))
                    Text(
                        stringResource(R.string.chat_paused_since, formatMessageTimestamp(it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (memberLabels.isNotEmpty()) {
                    Spacer(Modifier.size(12.dp))
                    Text(
                        stringResource(R.string.chat_suspected_devices),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.size(4.dp))
                    memberLabels.forEach { label ->
                        Text(
                            "• $label",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Spacer(Modifier.size(12.dp))
                    Text(
                        stringResource(R.string.chat_we_could_not_attribute_the_invalid),
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.size(12.dp))
                Text(
                    stringResource(R.string.chat_tap_reset_conversation_to_start_a),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { showTechnicalDetails = !showTechnicalDetails }
                            .testTag("quarantine_technical_details_toggle"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.chat_technical_details),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        imageVector =
                            if (showTechnicalDetails) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.ExpandMore
                            },
                        contentDescription =
                            if (showTechnicalDetails) {
                                "Collapse Technical details"
                            } else {
                                "Expand Technical details"
                            },
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (showTechnicalDetails) {
                    Text(
                        text =
                            EncryptedChatCopy.quarantineDiagnosticsSummary(
                                reasonTag = quarantine.reasonTag,
                                suspectedDids = quarantine.suspectedDids,
                            ),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("quarantine_technical_details_content"),
                    )
                }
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
        shape = RoundedCornerShape(28.dp),
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) {
                Text(stringResource(R.string.chat_reset), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
        title = { Text(stringResource(R.string.chat_reset_conversation_2)) },
        text = {
            Text(stringResource(R.string.chat_this_rebuilds_the_mls_group_for))
        },
    )
}

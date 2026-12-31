package blue.catbird.feature.chat

import android.os.Parcelable
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.chat.TypingIndicatorManager
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.chat.components.ChatMessageTranslationController
import blue.catbird.feature.chat.voice.MLSAudioEmbedData
import blue.catbird.feature.chat.voice.RecordedVoiceClip
import blue.catbird.feature.chat.voice.StaleVoiceClipOwnerException
import blue.catbird.feature.chat.voice.VoiceMessagePlayer
import blue.catbird.feature.chat.voice.VoicePlaybackState
import blue.catbird.feature.chat.voice.VoiceRecordingState
import blue.catbird.feature.chat.voice.VoiceSendController
import blue.catbird.feature.chat.voice.VoiceSendOutcome
import blue.catbird.feature.chat.voice.resolveActiveVoiceAccountDid
import blue.catbird.feature.chat.voice.sendVoiceMessageResult
import blue.catbird.feature.chat.workspaces.ChannelTranscriptContext
import blue.catbird.feature.chat.workspaces.applyChannelMemberNames
import blue.catbird.feature.chat.workspaces.mergeLiveAndArchivedChannelMessages
import blue.catbird.mls.ConversationSecurityNotice
import blue.catbird.mls.EncryptedChatCopy
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MLSReplyRef
import blue.catbird.mls.MlsException
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.MlsOd1cBridge
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.OwnDeviceLifecycleState
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.PeerRepinProposalInfo
import blue.catbird.mls.attributedStatusLine
import blue.catbird.mls.parseMlsPayload
import blue.catbird.mls.unsupportedAttachmentLabel
import blue.catbird.services.translation.TranslationService
import blue.catbird.ui.components.LocalMentionController
import blue.catbird.ui.components.MentionSuggestionsState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class ChatMessageItem(
    val id: String,
    val senderDid: String,
    val senderName: String? = null,
    val text: String,
    val timestamp: Long,
    val isOwn: Boolean,
    val isDelivered: Boolean,
    val deliveryStatus: MessageDeliveryStatus =
        if (!isDelivered &&
            isOwn
        ) {
            MessageDeliveryStatus.PENDING
        } else {
            MessageDeliveryStatus.DELIVERED
        },
    val errorMessage: String? = null,
    val isSystem: Boolean = false,
    val isPlaintextUnavailable: Boolean = false,
    val parsedMessage: ParsedMlsMessage = ParsedMlsMessage.PlainText(text),
    val replyTo: MLSReplyRef? = null,
    val collapsedByLocalBlock: Boolean = false,
)

@Parcelize
data class ReplyTarget(
    val messageId: String,
    val senderName: String,
    val textPreview: String,
) : Parcelable

data class QuarantineState(
    val reasonTag: String,
    val sinceMs: Long?,
    val suspectedDids: List<String>,
    val suspectedMemberLabels: List<String> = emptyList(),
) {
    val description: String
        get() =
            when (reasonTag) {
                "peer_bad_commit" -> "A security check paused this chat after an invalid group update"
                "framing_error" -> "A security check paused this chat after unreadable messages"
                "equivocation" -> "A security check paused this chat after conflicting message records"
                else -> "This conversation is paused"
            }

    companion object {
        internal fun buildMemberLabelMap(members: List<MemberEntity>): Map<String, String> =
            buildMap {
                for (member in members) {
                    val canonicalDid = MlsSdkManager.stripDidFragment(member.did).trim().lowercase()
                    if (canonicalDid.isBlank()) continue
                    formatMemberLabel(member.displayName, member.handle)?.let { label ->
                        put(canonicalDid, label)
                    }
                }
            }

        internal fun formatMemberLabel(
            displayName: String?,
            handle: String?,
        ): String? {
            val cleanDisplayName =
                displayName
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && !it.startsWith("did:", ignoreCase = true) }
            val cleanHandle =
                handle
                    ?.trim()
                    ?.removePrefix("@")
                    ?.takeIf { it.isNotBlank() && !it.startsWith("did:", ignoreCase = true) }
            return when {
                cleanDisplayName != null && cleanHandle != null -> {
                    if (cleanDisplayName.equals(cleanHandle, ignoreCase = true) ||
                        cleanDisplayName.equals("@$cleanHandle", ignoreCase = true)
                    ) {
                        "@$cleanHandle"
                    } else {
                        "$cleanDisplayName (@$cleanHandle)"
                    }
                }
                cleanDisplayName != null -> cleanDisplayName
                cleanHandle != null -> "@$cleanHandle"
                else -> null
            }
        }

        internal fun resolveSuspectedMemberLabels(
            suspectedDids: List<String>,
            memberLabels: Map<String, String>,
        ): List<String> =
            suspectedDids
                .map { rawDid ->
                    val canonicalDid = MlsSdkManager.stripDidFragment(rawDid).trim().lowercase()
                    memberLabels[canonicalDid] ?: EncryptedChatCopy.QUARANTINE_UNRECOGNIZED_DEVICE_LABEL
                }.distinct()
    }
}

data class ConversationDetailUiState(
    val conversationName: String = "",
    val messages: List<ChatMessageItem> = emptyList(),
    val isLoading: Boolean = true,
    val isSending: Boolean = false,
    val error: String? = null,
    val isGroup: Boolean = false,
    val memberCount: Int = 0,
    val conversationId: String = "",
    val mutedUntil: Long? = null,
    val didLeave: Boolean = false,
    val quarantine: QuarantineState? = null,
    val isResettingQuarantine: Boolean = false,
    val reactions: Map<String, List<ReactionEntity>> = emptyMap(),
    val peerDid: String? = null,
    val blockSuccess: Boolean = false,
    val reportSuccess: Boolean = false,
    val replyTarget: ReplyTarget? = null,
    val typingState: TypingIndicatorState = TypingIndicatorState.None,
    val isPendingInvitation: Boolean = false,
    val isAcceptingInvitation: Boolean = false,
    val isPendingDeviceAccess: Boolean = false,
    val peerRepinAlertDids: List<String> = emptyList(),
    val activeRepinProposal: PeerRepinProposalInfo? = null,
    val isLoadingRepinProposal: Boolean = false,
    val isConfirmingRepin: Boolean = false,
    val witnessAnomaly: String? = null,
    val draftRestored: String? = null,
    val photoForReview: ChatPhotoSelection? = null,
    val photoSendError: String? = null,
    val members: List<MemberEntity> = emptyList(),
    val channelContext: ChannelTranscriptContext? = null,
)

// Pre-existing large ViewModel; voice encoding, upload, and playback live in feature/chat/voice/.
@Suppress("LargeClass")
@HiltViewModel
class ConversationDetailViewModel
    @Inject
    constructor(
        private val savedStateHandle: SavedStateHandle,
        private val mlsSdkManager: MlsSdkManager,
        private val sessionManager: SessionManager,
        private val messageProcessor: MLSMessageProcessor,
        private val mlsClient: MLSClient,
        private val mlsImageSender: MLSImageSender,
        private val mlsImageCache: MLSImageCache,
        private val blockCoordinator: MLSBlockCoordinator,
        private val moderationRepository: ModerationRepository,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
        private val draftStore: MessageDraftStore? = null,
        private val typingIndicatorManager: TypingIndicatorManager? = null,
        private val translationService: TranslationService? = null,
    ) : ViewModel() {
        companion object {
            private const val KEY_DRAFT_TEXT = "draft_text"
            private const val KEY_REPLY_TARGET = "reply_target"

            const val INITIAL_MESSAGE_LIMIT = 50
            const val MESSAGE_PAGE_SIZE = 50

            fun cleanErrorMessage(e: Throwable): String = cleanErrorMessageImpl(e)

            fun cleanErrorMessage(message: String?): String = cleanErrorMessageString(message)
        }

        private val conversationId: String = savedStateHandle["conversationId"] ?: ""

        /** Failed messages the user retried; hidden from the timeline (see [retryMessage]). */
        private val retriedFailedIds = MutableStateFlow<Set<String>>(emptySet())
        private val pendingSendsFlow = MutableStateFlow<List<PendingMlsSend>>(emptyList())
        private val pendingTempIdSeq = AtomicLong(0L)
        private val sendQueueLock = Any()
        private var isSendWorkerRunning = false
        private var sendWorkerJob: Job? = null

        @Volatile
        private var lastObservedMessageIds: Set<String> = emptySet()

        private val restoredReplyTarget: ReplyTarget? = savedStateHandle[KEY_REPLY_TARGET]

        private val _uiState =
            MutableStateFlow(
                ConversationDetailUiState(
                    conversationId = conversationId,
                    replyTarget = restoredReplyTarget,
                ),
            )
        val uiState: StateFlow<ConversationDetailUiState> = _uiState

        private fun effectiveMlsActorDid(): String? {
            val session = sessionManager.getSession() ?: return null
            return session.approvingMemberDid?.takeIf { it.isNotBlank() } ?: session.did.takeIf { it.isNotBlank() }
        }

        val currentUserDid: String get() = effectiveMlsActorDid().orEmpty()
        val activeVoiceAccountDid: String
            get() =
                resolveActiveVoiceAccountDid(
                    sessionDid = effectiveMlsActorDid(),
                    chatClientDid = mlsSdkManager.currentDidOrNull(),
                )
        private val mentionController = LocalMentionController(selfDidProvider = ::currentUserDid)
        val mentionState: StateFlow<MentionSuggestionsState> = mentionController.state
        private val translationController =
            ChatMessageTranslationController(
                keyPrefix = "mls_dm",
                accountDid = currentUserDid,
                conversationId = conversationId,
                translationService = translationService,
                scope = viewModelScope,
            )

        private val senderNames = mutableMapOf<String, String>()
        private val memberLabels = mutableMapOf<String, String>()
        internal var payloadParseCache: MlsPayloadParseCache = MlsPayloadParseCache()
        private val memberDids = MutableStateFlow<Set<String>>(emptySet())
        private val messageLimit = MutableStateFlow(INITIAL_MESSAGE_LIMIT)
        private val channelContextFlow = MutableStateFlow<ChannelTranscriptContext?>(null)
        private var lastComposerText: String = ""
        private val voicePlayer by lazy {
            VoiceMessagePlayer(mlsSdkManager, mlsImageCache, viewModelScope, ioDispatcher)
        }
        val voicePlaybackState: StateFlow<VoicePlaybackState> get() = voicePlayer.state
        private val voiceSendController =
            VoiceSendController(
                scope = viewModelScope,
                conversationId = conversationId,
                currentAccountDid = ::activeVoiceAccountDid,
                performSend = ::executeVoiceSend,
            )
        val voiceSendState: StateFlow<VoiceRecordingState> get() = voiceSendController.state
        val voiceMessageSentCount: StateFlow<Long> get() = voiceSendController.sentCount

        @Volatile
        private var lastLoadedCount = 0

        init {
            loadConversationInfo()
            observeMessages()
            observeConversation()
            observeSecurityAlerts()
            observeReactions()
            observeTyping()
            markAsRead()
            checkPendingInvitation()
        }

        private fun observeMessages() {
            val userDid = effectiveMlsActorDid() ?: return
            viewModelScope.launch {
                val baseStream =
                    combine(
                        messageLimit,
                        mlsSdkManager.observeMessages(conversationId),
                        retriedFailedIds,
                        mlsSdkManager.observeConversationSecurityNotices(conversationId).onStart { emit(emptyList()) },
                        pendingSendsFlow,
                    ) { limit, entities, retried, securityNotices, pendingSends ->
                        // The Rust store returns the newest sequences first. The timeline consumes oldest first.
                        val bounded = entities.take(limit).asReversed()
                        lastLoadedCount = bounded.size
                        val observedIds = entities.mapTo(HashSet(entities.size)) { it.messageID }
                        lastObservedMessageIds = observedIds
                        val activeCacheIds =
                            bounded.mapNotNullTo(HashSet(bounded.size)) { entity ->
                                if (entity.plaintextExpired || entity.statusLine != null) null else entity.messageID
                            }
                        payloadParseCache.retainOnly(activeCacheIds)
                        val baseItems =
                            bounded
                                .map { it.toChatItem(userDid, senderNames, payloadParseCache) }
                                .filterNot { it.id in retried && it.deliveryStatus.isFailed }
                        val pendingItems =
                            pendingSends
                                .filterNot { it.deliveredMessageId != null && it.deliveredMessageId in observedIds }
                                .map { it.toChatItem(userDid, senderNames) }
                        (mergeMessagesWithSecurityNotices(baseItems, securityNotices) + pendingItems) to observedIds
                    }
                combine(
                    baseStream,
                    mlsSdkManager.localBlockedDidsFlow.onStart { emit(emptySet()) },
                    channelContextFlow,
                ) { (items, observedIds), localBlockedDids, activeChannelCtx ->
                    annotateChannelTimelineItems(items, localBlockedDids, activeChannelCtx, userDid) to observedIds
                }.flowOn(ioDispatcher)
                    .collect { (items, observedIds) ->
                        pruneReconciledPendingSends(observedIds)
                        translationController.syncActiveMessages(
                            buildMap {
                                for (item in items) {
                                    if (!item.isSystem && !item.isPlaintextUnavailable) {
                                        mlsCopyableText(item.parsedMessage)?.let { text -> put(item.id, text) }
                                    }
                                }
                            },
                        )
                        _uiState.update { it.copy(messages = items, isLoading = false) }
                    }
            }
        }

        private fun annotateChannelTimelineItems(
            items: List<ChatMessageItem>,
            localBlockedDids: Set<String>,
            activeChannelCtx: ChannelTranscriptContext?,
            userDid: String,
        ): List<ChatMessageItem> {
            val isChannel = activeChannelCtx != null || mlsSdkManager.isWorkspaceChannel(conversationId)
            val archivedMessages = activeChannelCtx?.scrollbackState?.archivedMessages.orEmpty()
            val combinedItems =
                if (isChannel && archivedMessages.isNotEmpty()) {
                    mergeLiveAndArchivedChannelMessages(
                        liveItems = items,
                        archivedMessages = archivedMessages,
                        currentUserDid = userDid,
                        senderNames = senderNames,
                    )
                } else {
                    items
                }
            val mergedItems = applyChannelMemberNames(combinedItems, activeChannelCtx?.memberNames.orEmpty())
            return if (!isChannel || localBlockedDids.isEmpty()) {
                mergedItems
            } else {
                mergedItems.map { item ->
                    val senderCanonical = MlsSdkManager.normalizeAccountDid(item.senderDid)
                    val collapsed = !item.isSystem && !item.isOwn && senderCanonical in localBlockedDids
                    if (collapsed != item.collapsedByLocalBlock) {
                        item.copy(collapsedByLocalBlock = collapsed)
                    } else {
                        item
                    }
                }
            }
        }

        fun updateChannelContext(context: ChannelTranscriptContext?) {
            channelContextFlow.value = context
            _uiState.update { it.copy(channelContext = context) }
        }

        private fun pruneReconciledPendingSends(observedIds: Set<String>) {
            if (pendingSendsFlow.value.none { it.deliveredMessageId != null && it.deliveredMessageId in observedIds }) {
                return
            }
            pendingSendsFlow.update { list ->
                list.filterNot { it.deliveredMessageId != null && it.deliveredMessageId in observedIds }
            }
        }

        private fun observeSecurityAlerts() {
            viewModelScope.launch {
                combine(
                    mlsSdkManager.observePeerRepinAlerts(),
                    memberDids,
                ) { alertedDids, members ->
                    if (members.isEmpty()) {
                        alertedDids.sorted()
                    } else {
                        alertedDids.filter { it in members }.sorted()
                    }
                }.collect { relevant ->
                    _uiState.update { it.copy(peerRepinAlertDids = relevant) }
                }
            }
            viewModelScope.launch {
                mlsSdkManager.observeWitnessAnomaly().collect { anomaly ->
                    _uiState.update { it.copy(witnessAnomaly = anomaly) }
                }
            }
        }

        fun openPeerRepinReview(peerDid: String) {
            viewModelScope.launch(ioDispatcher) {
                _uiState.update { it.copy(isLoadingRepinProposal = true, error = null) }
                runCatching { mlsSdkManager.proposePeerRepin(peerDid) }
                    .onSuccess { proposal ->
                        _uiState.update {
                            it.copy(
                                isLoadingRepinProposal = false,
                                activeRepinProposal = proposal,
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update {
                            it.copy(
                                isLoadingRepinProposal = false,
                                error = cleanErrorMessage(err),
                            )
                        }
                    }
            }
        }

        fun confirmPeerRepin(
            peerDid: String,
            offeredHeadHex: String,
        ) {
            viewModelScope.launch(ioDispatcher) {
                _uiState.update { it.copy(isConfirmingRepin = true, error = null) }
                runCatching { mlsSdkManager.repinPeerHex(peerDid, offeredHeadHex) }
                    .onSuccess {
                        _uiState.update {
                            it.copy(
                                isConfirmingRepin = false,
                                activeRepinProposal = null,
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update {
                            it.copy(
                                isConfirmingRepin = false,
                                error = cleanErrorMessage(err),
                            )
                        }
                    }
            }
        }

        fun dismissPeerRepinReview() {
            _uiState.update { it.copy(activeRepinProposal = null) }
        }

        fun loadOlderMessages() {
            if (lastLoadedCount < messageLimit.value) return
            messageLimit.update { it + MESSAGE_PAGE_SIZE }
        }

        private fun observeConversation() {
            viewModelScope.launch {
                mlsSdkManager.observeConversation(conversationId).collect { entity ->
                    if (entity != null) {
                        _uiState.update { current ->
                            current.copy(
                                mutedUntil = entity.mutedUntil,
                                quarantine = entity.toQuarantineState(memberLabels),
                            )
                        }
                    }
                }
            }
            viewModelScope.launch {
                var observed = false
                mlsSdkManager.observeMembers(conversationId).collect { members ->
                    if (members.isNotEmpty() || observed) {
                        observed = true
                        updateMemberLabels(members)
                        mentionController.updateMlsMembers(members)
                    }
                }
            }
        }

        private fun loadConversationInfo() {
            viewModelScope.launch {
                val activeMembers =
                    withContext(ioDispatcher) {
                        mlsSdkManager.getActiveMembersSnapshot(conversationId)
                    }
                if (activeMembers.isNotEmpty()) {
                    updateMemberLabels(activeMembers)
                    mentionController.updateMlsMembers(activeMembers)
                }
                mlsSdkManager.getConversationSnapshot(conversationId)?.let { convo ->
                    val header = resolveConversationHeaderInfo(convo, activeMembers, effectiveMlsActorDid())
                    memberDids.value = header.otherMemberDids
                    senderNames.putAll(header.groupSenderNames)
                    _uiState.update { current ->
                        current.copy(
                            conversationName = header.title,
                            isGroup = header.isGroup,
                            memberCount = header.memberCount,
                            mutedUntil = header.mutedUntil,
                            peerDid = header.peerDid,
                        )
                    }
                }
                launch(ioDispatcher) {
                    val pendingDevice =
                        runCatching {
                            mlsSdkManager
                                .fetchOwnDeviceInventory()
                                .any { it.isCurrentDevice && it.status == OwnDeviceLifecycleState.PENDING_APPROVAL }
                        }.getOrDefault(false)
                    if (pendingDevice) {
                        _uiState.update { it.copy(isPendingDeviceAccess = true) }
                    }
                }
            }
        }

        private fun updateMemberLabels(members: List<MemberEntity>) {
            if (members.isEmpty()) return
            memberLabels.putAll(QuarantineState.buildMemberLabelMap(members))
            _uiState.update { current ->
                val updatedQuarantine =
                    current.quarantine?.let { quarantine ->
                        quarantine.copy(
                            suspectedMemberLabels =
                                QuarantineState.resolveSuspectedMemberLabels(quarantine.suspectedDids, memberLabels),
                        )
                    }
                current.copy(
                    members = members,
                    quarantine = updatedQuarantine,
                )
            }
        }

        private fun observeTyping() {
            viewModelScope.launch {
                typingIndicatorManager?.observeTypingUsers(conversationId)?.collect { dids ->
                    val nameResolver: (String) -> String = { did ->
                        val bare = MlsSdkManager.stripDidFragment(did)
                        senderNames[bare] ?: senderNames[did] ?: bare.takeLast(12)
                    }
                    val state = TypingIndicatorManager.formatTypingState(dids, nameResolver)
                    _uiState.update { it.copy(typingState = state) }
                }
            }
        }

        fun markAsRead() {
            viewModelScope.launch(ioDispatcher) {
                try {
                    mlsSdkManager.markConversationRead(conversationId)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to mark all as read for $conversationId")
                }
            }
        }

        fun resume() {
            markAsRead()
            if (!mlsClient.isInitialized) return
            viewModelScope.launch(ioDispatcher) {
                try {
                    mlsClient.syncNow()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Foreground MLS sync failed")
                }
            }
        }

        private fun persistDraft(text: String) {
            savedStateHandle["draft_$conversationId"] = text
            savedStateHandle[KEY_DRAFT_TEXT] = text
            draftStore?.set(conversationId, text)
        }

        private fun clearPersistedDraft() {
            savedStateHandle.remove<String>("draft_$conversationId")
            savedStateHandle.remove<String>(KEY_DRAFT_TEXT)
            savedStateHandle.remove<ReplyTarget>(KEY_REPLY_TARGET)
            draftStore?.clear(conversationId)
        }

        fun background(currentText: String? = null) {
            currentText?.let(::persistDraft)
            markAsRead()
            typingIndicatorManager?.onLocalMessageSent { }
            mentionController.clear()
        }

        fun getDraft(): String =
            savedStateHandle["draft_$conversationId"]
                ?: savedStateHandle[KEY_DRAFT_TEXT]
                ?: draftStore?.get(conversationId).orEmpty()

        fun onComposerTextChanged(text: String) = onComposerValueChanged(TextFieldValue(text = text, selection = TextRange(text.length)))

        /** Updates draft persistence and strictly-local MLS mention suggestions (zero network calls). */
        fun onComposerValueChanged(value: TextFieldValue) {
            recordComposerText(value.text)
            mentionController.onValueChanged(value)
        }

        fun onMentionSelected(updatedValue: TextFieldValue) {
            mentionController.reset()
            recordComposerText(updatedValue.text)
        }

        fun dismissMentions() = mentionController.dismiss()

        private fun recordComposerText(text: String) {
            if (text != lastComposerText) {
                lastComposerText = text
                persistDraft(text)
                typingIndicatorManager?.onLocalUserTyping(conversationId, text) { }
            }
        }

        /**
         * Resends a failed message in place: the failed row is hidden before the resend so the
         * timeline shows one copy, not the failed original plus the new send. A second tap on
         * the same row is ignored. The row stays hidden for this screen's lifetime only; the
         * failed record itself is owned by the Rust store.
         */
        fun retryMessage(messageId: String) {
            val state = _uiState.value
            if (state.isPendingInvitation || state.quarantine != null || state.isPendingDeviceAccess) return
            if (!retryQueuedSend(messageId)) {
                retryPersistedFailedMessage(messageId, state)
            }
        }

        private fun retryQueuedSend(messageId: String): Boolean {
            val entry = pendingSendsFlow.value.firstOrNull { it.tempId == messageId } ?: return false
            if (entry.status.isFailed) {
                pendingSendsFlow.update { list ->
                    list.map { item ->
                        if (item.tempId == messageId && item.status.isFailed) {
                            item.copy(status = MessageDeliveryStatus.PENDING, errorMessage = null)
                        } else {
                            item
                        }
                    }
                }
                _uiState.update { it.copy(error = null) }
                ensureSendWorkerRunning()
            }
            return true
        }

        private fun retryPersistedFailedMessage(
            messageId: String,
            state: ConversationDetailUiState,
        ) {
            val targetMessage =
                state.messages.firstOrNull { it.id == messageId && it.isOwn && it.deliveryStatus.isFailed }
            if (targetMessage == null || messageId in retriedFailedIds.value) return
            retriedFailedIds.update { it + messageId }
            _uiState.update { current -> current.copy(messages = current.messages.filterNot { it.id == messageId }) }
            viewModelScope.launch {
                try {
                    withContext(ioDispatcher) {
                        when (val parsed = targetMessage.parsedMessage) {
                            is ParsedMlsMessage.PlainText ->
                                messageProcessor.sendMessage(conversationId, parsed.text, targetMessage.replyTo)
                            is ParsedMlsMessage.ImageMessage,
                            is ParsedMlsMessage.UnsupportedAttachment,
                            ->
                                mlsClient.sendPayloadJson(conversationId, targetMessage.text)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    retriedFailedIds.update { it - messageId }
                    _uiState.update { it.copy(error = userFriendlySendError(e)) }
                }
            }
        }

        fun checkPendingInvitation() {
            viewModelScope.launch(ioDispatcher) {
                try {
                    val isPending = mlsClient.isConversationPendingInvitation(conversationId)
                    _uiState.update { it.copy(isPendingInvitation = isPending) }
                } catch (e: Exception) {
                    Timber.w(e, "Failed to check pending invitation for $conversationId")
                }
            }
        }

        fun acceptInvitation() {
            viewModelScope.launch(ioDispatcher) {
                _uiState.update { it.copy(isAcceptingInvitation = true, error = null) }
                try {
                    mlsClient.acceptConversation(conversationId)
                    _uiState.update {
                        it.copy(
                            isAcceptingInvitation = false,
                            isPendingInvitation = false,
                        )
                    }
                    loadConversationInfo()
                } catch (e: Exception) {
                    Timber.e(e, "Failed to accept conversation invitation for $conversationId")
                    val pendingAccess = MlsSdkManager.isPendingDeviceAccessError(e)
                    _uiState.update {
                        it.copy(
                            isAcceptingInvitation = false,
                            isPendingDeviceAccess = if (pendingAccess) true else it.isPendingDeviceAccess,
                            error = cleanErrorMessage(e),
                        )
                    }
                }
            }
        }

        fun declineInvitation() {
            leaveConversation()
        }

        fun clearDraftRestored() {
            _uiState.update { it.copy(draftRestored = null) }
        }

        fun sendMessage(text: String) {
            if (text.isBlank()) return

            // If an invitation is pending, block sending and preserve draft
            if (_uiState.value.isPendingInvitation) {
                persistDraft(text)
                _uiState.update {
                    it.copy(error = "Accept this invitation before sending messages.", draftRestored = text)
                }
                return
            }

            // Defense in depth: composer is hidden when quarantined, but the
            // user could still hit Send via voice command / accessibility before
            // recomposition. Surface the same UX as the orchestrator's preflight.
            if (_uiState.value.quarantine != null) {
                persistDraft(text)
                _uiState.update {
                    it.copy(error = "Conversation paused. Reset to continue.", draftRestored = text)
                }
                return
            }

            val activeChannel = _uiState.value.channelContext
            if (activeChannel != null && !activeChannel.canViewerPost) {
                persistDraft(text)
                _uiState.update {
                    it.copy(error = "Posting is restricted in #${activeChannel.channelName}.", draftRestored = text)
                }
                return
            }

            // Snapshot + clear the reply target up-front so the composer bar
            // disappears immediately and the next message starts with a clean slate.
            val replyTarget = _uiState.value.replyTarget
            typingIndicatorManager?.onLocalMessageSent { }

            clearPersistedDraft()
            lastComposerText = ""
            mentionController.reset()

            val entry =
                PendingMlsSend(
                    tempId = nextPendingTempId(),
                    text = text,
                    replyTo = replyTarget?.let { MLSReplyRef(it.messageId) },
                    createdAtMs = System.currentTimeMillis(),
                )
            pendingSendsFlow.update { it + entry }
            _uiState.update { it.copy(error = null, replyTarget = null, draftRestored = null) }
            ensureSendWorkerRunning()
        }

        private fun nextPendingTempId(): String = "pending_${System.currentTimeMillis()}_${pendingTempIdSeq.incrementAndGet()}"

        private fun hasPendingQueuedSends(): Boolean =
            pendingSendsFlow.value.any { it.status == MessageDeliveryStatus.PENDING && it.deliveredMessageId == null }

        private fun ensureSendWorkerRunning() {
            synchronized(sendQueueLock) {
                if (isSendWorkerRunning) return
                isSendWorkerRunning = true
            }
            sendWorkerJob =
                viewModelScope.launch(ioDispatcher) {
                    try {
                        drainSendQueue()
                    } finally {
                        val shouldRestart =
                            synchronized(sendQueueLock) {
                                isSendWorkerRunning = false
                                hasPendingQueuedSends()
                            }
                        if (shouldRestart) {
                            ensureSendWorkerRunning()
                        }
                    }
                }
        }

        private fun nextPendingQueuedSend(): PendingMlsSend? =
            pendingSendsFlow.value.firstOrNull {
                it.status == MessageDeliveryStatus.PENDING && it.deliveredMessageId == null
            }

        private suspend fun drainSendQueue() {
            var next = nextPendingQueuedSend()
            var keepDraining = true
            while (next != null && keepDraining) {
                val current = next
                try {
                    val entity =
                        messageProcessor.sendMessage(
                            conversationId,
                            current.text,
                            replyTo = current.replyTo,
                        )
                    markPendingSendDelivered(current.tempId, entity.messageID)
                    next = nextPendingQueuedSend()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handleQueuedSendFailure(current, e)
                    keepDraining = false
                }
            }
        }

        private fun markPendingSendDelivered(
            tempId: String,
            messageId: String,
        ) {
            val observed = lastObservedMessageIds
            pendingSendsFlow.update { list ->
                if (messageId.isBlank() || messageId in observed) {
                    list.filterNot { it.tempId == tempId }
                } else {
                    list.map { item ->
                        if (item.tempId == tempId) {
                            item.copy(
                                status = MessageDeliveryStatus.DELIVERED,
                                errorMessage = null,
                                deliveredMessageId = messageId,
                            )
                        } else {
                            item
                        }
                    }
                }
            }
        }

        private fun handleQueuedSendFailure(
            entry: PendingMlsSend,
            e: Exception,
        ) {
            val errString = e.message.orEmpty()
            val isInvitationPending =
                errString.contains("Accept this invitation") ||
                    (e is MlsException.InvalidArgument && errString.contains("Accept this invitation"))
            val pendingAccess = MlsSdkManager.isPendingDeviceAccessError(e)
            val friendlyError = userFriendlySendError(e)

            if (isInvitationPending) {
                pendingSendsFlow.update { list -> list.filterNot { it.tempId == entry.tempId } }
                val nextDraft = getDraft()
                val restored = if (nextDraft.isEmpty()) entry.text else "${entry.text}\n$nextDraft"
                persistDraft(restored)
                val restoredTarget =
                    _uiState.value.replyTarget
                        ?: entry.replyTo?.let { buildReplyTarget(it.messageId, _uiState.value.messages) }
                if (restoredTarget != null) {
                    savedStateHandle[KEY_REPLY_TARGET] = restoredTarget
                }
                _uiState.update {
                    it.copy(
                        error = friendlyError,
                        draftRestored = restored,
                        replyTarget = restoredTarget,
                        isPendingInvitation = true,
                        isPendingDeviceAccess = if (pendingAccess) true else it.isPendingDeviceAccess,
                    )
                }
                return
            }

            pendingSendsFlow.update { list ->
                list.map { item ->
                    if (item.tempId == entry.tempId ||
                        (item.status == MessageDeliveryStatus.PENDING && item.deliveredMessageId == null)
                    ) {
                        item.copy(
                            status = MessageDeliveryStatus.FAILED_RETRYABLE,
                            errorMessage = friendlyError,
                        )
                    } else {
                        item
                    }
                }
            }
            _uiState.update {
                it.copy(
                    error = friendlyError,
                    isPendingDeviceAccess = if (pendingAccess) true else it.isPendingDeviceAccess,
                )
            }
        }

        /**
         * Set the active reply target from a loaded message. The parent's sender
         * name and a short text preview are resolved here so the composer bar can
         * render without re-querying.
         */
        fun setReplyTarget(messageId: String) {
            val targetObj = buildReplyTarget(messageId, _uiState.value.messages) ?: return
            savedStateHandle[KEY_REPLY_TARGET] = targetObj
            _uiState.value = _uiState.value.copy(replyTarget = targetObj)
        }

        fun clearReplyTarget() {
            savedStateHandle.remove<ReplyTarget>(KEY_REPLY_TARGET)
            _uiState.value = _uiState.value.copy(replyTarget = null)
        }

        fun reviewPhoto(selection: ChatPhotoSelection?) {
            _uiState.update { it.reviewingPhoto(selection, currentUserDid) }
        }

        fun sendReviewedPhoto(
            contentResolver: android.content.ContentResolver,
            altText: String?,
            caption: String,
        ) {
            val selection = _uiState.beginPhotoSend(currentUserDid) ?: return
            viewModelScope.launch(ioDispatcher) {
                try {
                    check(selection.belongsTo(currentUserDid))
                    mlsImageSender.sendReviewedAttachment(selection, conversationId, contentResolver, altText, caption)
                    _uiState.update { it.copy(isSending = false, photoForReview = null) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val pendingAccess = MlsSdkManager.isPendingDeviceAccessError(e)
                    _uiState.update {
                        it.copy(
                            isSending = false,
                            isPendingDeviceAccess = pendingAccess || it.isPendingDeviceAccess,
                            photoSendError = userFriendlySendError(e),
                        )
                    }
                }
            }
        }

        suspend fun loadImageBytes(embed: MLSImageEmbedData): ByteArray =
            withContext(ioDispatcher) {
                val keyBytes = MLSBlobCrypto.base64Decode(embed.key)
                val ivBytes = MLSBlobCrypto.base64Decode(embed.iv)
                mlsImageCache.getImageBytes(embed.blobId, keyBytes, ivBytes, embed.sha256)
            }

        fun retainedFailedVoiceClip(): RecordedVoiceClip? = voiceSendController.retainedClip()

        fun sendVoiceMessage(clip: RecordedVoiceClip) {
            voiceSendController.send(clip)
        }

        fun retryFailedVoiceMessage() {
            voiceSendController.retry()
        }

        fun discardFailedVoiceMessage() {
            voiceSendController.discard()
        }

        fun discardStaleVoiceMessage() {
            voiceSendController.discardIfOwnerChanged()
        }

        fun clearVoiceSendError() {
            voiceSendController.clearError()
        }

        private suspend fun executeVoiceSend(clip: RecordedVoiceClip): VoiceSendOutcome {
            val s = _uiState.value
            val blocked =
                when {
                    s.isPendingInvitation -> "Accept this invitation before sending messages."
                    s.quarantine != null -> "Conversation paused. Reset to continue."
                    else -> null
                }
            return when {
                !clip.belongsTo(activeVoiceAccountDid, conversationId) -> VoiceSendOutcome.Discarded
                blocked != null -> {
                    _uiState.update { it.copy(error = blocked) }
                    VoiceSendOutcome.Blocked
                }
                else -> performOwnedVoiceSend(clip, s.replyTarget)
            }
        }

        private suspend fun performOwnedVoiceSend(
            clip: RecordedVoiceClip,
            reply: ReplyTarget?,
        ): VoiceSendOutcome {
            _uiState.update { it.copy(isSending = true, error = null, replyTarget = null) }
            val res =
                try {
                    sendVoiceMessageResult(
                        sdkManager = mlsSdkManager,
                        mlsClient = mlsClient,
                        conversationId = conversationId,
                        clip = clip,
                        replyTo = reply?.let { MLSReplyRef(it.messageId) },
                        ioDispatcher = ioDispatcher,
                        verifyActiveOwner = { clip.belongsTo(activeVoiceAccountDid, conversationId) },
                    )
                } catch (cancel: CancellationException) {
                    _uiState.update { it.copy(isSending = false) }
                    throw cancel
                }
            return res.fold(
                onSuccess = {
                    _uiState.update { it.copy(isSending = false) }
                    VoiceSendOutcome.Sent
                },
                onFailure = { e ->
                    if (e is StaleVoiceClipOwnerException || !clip.belongsTo(activeVoiceAccountDid, conversationId)) {
                        _uiState.update { it.copy(isSending = false) }
                        VoiceSendOutcome.Discarded
                    } else {
                        val pa = MlsSdkManager.isPendingDeviceAccessError(e)
                        val errorMessage = userFriendlySendError(e)
                        _uiState.update {
                            it.copy(
                                isSending = false,
                                replyTarget = it.replyTarget ?: reply,
                                isPendingDeviceAccess = pa || it.isPendingDeviceAccess,
                            )
                        }
                        VoiceSendOutcome.Failed(errorMessage)
                    }
                },
            )
        }

        fun toggleVoicePlayback(
            messageId: String,
            embed: MLSAudioEmbedData,
        ) {
            voicePlayer.togglePlayPause(messageId, embed)
        }

        fun seekVoicePlayback(
            messageId: String,
            embed: MLSAudioEmbedData,
            progress: Float,
        ) {
            voicePlayer.seekTo(messageId, progress, embed)
        }

        /**
         * User-confirmed manual reset: refreshes group state via the unified SDK.
         */
        fun userConfirmedManualReset() {
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(isResettingQuarantine = true, error = null)
                try {
                    mlsClient.syncNow()
                    _uiState.value = _uiState.value.copy(isResettingQuarantine = false, quarantine = null)
                } catch (e: MlsFfiPanicException) {
                    _uiState.value =
                        _uiState.value.copy(
                            isResettingQuarantine = false,
                            error = "Secure messaging engine error",
                        )
                } catch (e: Exception) {
                    _uiState.value =
                        _uiState.value.copy(
                            isResettingQuarantine = false,
                            error = userFriendlySendError(e),
                        )
                }
            }
        }

        /** Reset the transient error banner — banner is dismissable. */
        fun clearError() {
            _uiState.value = _uiState.value.copy(error = null)
        }

        /** Leave the conversation via the unified MLS client. */
        fun leaveConversation() {
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null)
                try {
                    mlsClient.leaveConversation(conversationId)
                    _uiState.value = _uiState.value.copy(didLeave = true)
                } catch (e: MlsFfiPanicException) {
                    _uiState.value =
                        _uiState.value.copy(
                            error = "Secure messaging engine error",
                        )
                } catch (e: Exception) {
                    _uiState.value =
                        _uiState.value.copy(
                            error = cleanErrorMessage(e).ifBlank { "Failed to leave conversation" },
                        )
                }
            }
        }

        fun setMuted(mutedUntil: Long?) {
            // applicationScope so the write survives sheet-dismiss + screen pop / process backgrounding.
            applicationScope.launch(ioDispatcher) {
                try {
                    mlsSdkManager.updateMutedUntil(conversationId, mutedUntil)
                } catch (e: Exception) {
                    _uiState.value =
                        _uiState.value.copy(
                            error = cleanErrorMessage(e).ifBlank { "Failed to update mute state" },
                        )
                }
            }
        }

        fun blockUser(did: String) {
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null, blockSuccess = false)
                try {
                    blockCoordinator.block(did)
                    _uiState.value = _uiState.value.copy(blockSuccess = true)
                } catch (e: Exception) {
                    _uiState.value = _uiState.value.copy(error = cleanErrorMessage(e).ifBlank { "Failed to block user" })
                }
            }
        }

        fun reportSpam(did: String) {
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null, reportSuccess = false)
                moderationRepository
                    .createReport(
                        reasonType = "com.atproto.moderation.defs#reasonSpam",
                        subject = ReportSubject.ConvoMessage(convoId = conversationId, messageId = "", senderDid = did),
                        reason = ModerationRepository.CATBIRD_CHAT_REPORT_REASON,
                        labelerDid = ModerationRepository.CATBIRD_FIRST_PARTY_LABELER_DID,
                    ).fold(
                        onSuccess = {
                            _uiState.value = _uiState.value.copy(reportSuccess = true)
                        },
                        onFailure = { e ->
                            _uiState.value = _uiState.value.copy(error = cleanErrorMessage(e).ifBlank { "Failed to report spam" })
                        },
                    )
            }
        }

        fun clearBlockSuccess() {
            _uiState.value = _uiState.value.copy(blockSuccess = false)
        }

        fun clearReportSuccess() {
            _uiState.value = _uiState.value.copy(reportSuccess = false)
        }

        fun observeMessageTranslation(messageId: String): Flow<TranslationService.TranslationState> =
            translationController.observe(messageId)

        fun translateMessage(
            messageId: String,
            text: String,
        ) = translationController.translate(messageId, text)

        fun clearMessageTranslation(messageId: String) = translationController.clear(messageId)

        override fun onCleared() {
            super.onCleared()
            translationController.dispose()
            payloadParseCache.close()
            voicePlayer.release()
            voiceSendController.clear()
            typingIndicatorManager?.clearConversation(conversationId)
        }

        private fun observeReactions() {
            viewModelScope.launch {
                mlsSdkManager.observeReactions(conversationId).collect { list ->
                    val grouped = groupReactions(list)
                    _uiState.value = _uiState.value.copy(reactions = grouped)
                }
            }
        }

        fun toggleReaction(
            messageId: String,
            emoji: String,
        ) {
            val userDid = effectiveMlsActorDid() ?: return
            viewModelScope.launch(ioDispatcher) {
                val existing = _uiState.value.reactions[messageId].orEmpty()
                val ownReaction =
                    existing.find {
                        MlsSdkManager.canonicalDidEquals(it.senderDid, userDid) && it.emoji == emoji
                    }
                val remove = ownReaction != null
                try {
                    mlsSdkManager.sendReaction(
                        conversationId = conversationId,
                        messageId = messageId,
                        emoji = emoji,
                        remove = remove,
                    )
                } catch (e: MlsFfiPanicException) {
                    _uiState.value =
                        _uiState.value.copy(
                            error = "Secure messaging engine error",
                        )
                } catch (e: Exception) {
                    Timber.w(e, "sendReaction failed for $messageId (remove=$remove)")
                    _uiState.value =
                        _uiState.value.copy(
                            error = cleanErrorMessage(e).ifBlank { "Failed to update reaction" },
                        )
                }
            }
        }
    }

private data class PendingMlsSend(
    val tempId: String,
    val text: String,
    val replyTo: MLSReplyRef?,
    val createdAtMs: Long,
    val status: MessageDeliveryStatus = MessageDeliveryStatus.PENDING,
    val errorMessage: String? = null,
    val deliveredMessageId: String? = null,
)

private fun PendingMlsSend.toChatItem(
    userDid: String,
    senderNames: Map<String, String>,
): ChatMessageItem {
    val bareSender = MlsSdkManager.stripDidFragment(userDid)
    return ChatMessageItem(
        id = deliveredMessageId ?: tempId,
        senderDid = bareSender,
        senderName = senderNames[bareSender] ?: senderNames[userDid],
        text = text,
        timestamp = createdAtMs,
        isOwn = true,
        isDelivered = status == MessageDeliveryStatus.DELIVERED,
        deliveryStatus = status,
        errorMessage = errorMessage,
        isSystem = false,
        parsedMessage = ParsedMlsMessage.PlainText(text),
        replyTo = replyTo,
    )
}

private data class ConversationHeaderInfo(
    val title: String,
    val isGroup: Boolean,
    val memberCount: Int,
    val mutedUntil: Long?,
    val peerDid: String?,
    val otherMemberDids: Set<String>,
    val groupSenderNames: Map<String, String>,
)

private fun cleanErrorMessageImpl(e: Throwable): String {
    MlsOd1cBridge.userMessageForOd1cError(e)?.let { return it }
    val raw =
        when (e) {
            is MlsFfiPanicException -> "Secure messaging engine error"
            is MlsException -> e.message.orEmpty()
            else -> e.message.orEmpty()
        }
    return when {
        MlsSdkManager.isPendingDeviceAccessMessage(raw) ->
            "This device is waiting for approval. Pair it from an existing device " +
                "in Encrypted Devices & Backup settings."
        raw.contains("ConversationQuarantined", ignoreCase = true) ->
            "Conversation paused. Reset to continue."
        else -> cleanErrorMessageString(raw)
    }
}

private fun cleanErrorMessageString(message: String?): String {
    var cleaned = message?.trim().orEmpty()
    while (cleaned.startsWith("message=", ignoreCase = true)) {
        cleaned = cleaned.substring("message=".length).trim()
    }
    return cleaned.ifBlank { "An error occurred" }
}

private fun mergeMessagesWithSecurityNotices(
    baseItems: List<ChatMessageItem>,
    securityNotices: List<ConversationSecurityNotice>,
): List<ChatMessageItem> {
    if (securityNotices.isEmpty()) return baseItems
    val noticeItems =
        securityNotices.map { notice ->
            ChatMessageItem(
                id = notice.id,
                senderDid = "",
                senderName = null,
                text = notice.text,
                timestamp = notice.timestampMs,
                isOwn = false,
                isDelivered = true,
                isSystem = true,
                parsedMessage = ParsedMlsMessage.PlainText(notice.text),
            )
        }
    return (baseItems + noticeItems).sortedBy { it.timestamp }
}

private fun ConversationEntity.toQuarantineState(memberLabels: Map<String, String>): QuarantineState? =
    if (isQuarantined) {
        val suspectedDids =
            quarantineSuspectedDids
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                ?: emptyList()
        QuarantineState(
            reasonTag = quarantineReasonTag ?: "unknown",
            sinceMs = quarantineSinceMs,
            suspectedDids = suspectedDids,
            suspectedMemberLabels = QuarantineState.resolveSuspectedMemberLabels(suspectedDids, memberLabels),
        )
    } else {
        null
    }

private fun resolveConversationHeaderInfo(
    convo: ConversationEntity,
    activeMembers: List<MemberEntity>,
    userDid: String?,
): ConversationHeaderInfo {
    val memberCount = activeMembers.size
    val isGroup = memberCount > 2
    val peerDid =
        if (!isGroup) {
            activeMembers
                .firstOrNull { !MlsSdkManager.canonicalDidEquals(it.did, userDid) }
                ?.did
                ?.let { MlsSdkManager.stripDidFragment(it) }
        } else {
            null
        }
    val otherMemberDids =
        activeMembers
            .filter { !MlsSdkManager.canonicalDidEquals(it.did, userDid) }
            .map { MlsSdkManager.stripDidFragment(it.did).lowercase() }
            .toSet()
    val groupSenderNames =
        if (isGroup) {
            activeMembers.associate { member ->
                val canonicalDid = MlsSdkManager.stripDidFragment(member.did)
                canonicalDid to (member.displayName ?: member.handle ?: canonicalDid)
            }
        } else {
            emptyMap()
        }
    return ConversationHeaderInfo(
        title = convo.title ?: "Conversation",
        isGroup = isGroup,
        memberCount = memberCount,
        mutedUntil = convo.mutedUntil,
        peerDid = peerDid,
        otherMemberDids = otherMemberDids,
        groupSenderNames = groupSenderNames,
    )
}

private fun buildReplyTarget(
    messageId: String,
    messages: List<ChatMessageItem>,
): ReplyTarget? {
    val target = messages.firstOrNull { it.id == messageId } ?: return null
    val senderName =
        target.senderName
            ?: if (target.isOwn) "You" else target.senderDid.takeLast(12)
    val preview =
        when (val parsed = target.parsedMessage) {
            is ParsedMlsMessage.ImageMessage -> parsed.caption.ifBlank { "Photo" }
            is ParsedMlsMessage.PlainText -> parsed.text
            is ParsedMlsMessage.UnsupportedAttachment ->
                parsed.caption.ifBlank { unsupportedAttachmentLabel(parsed.embedType).substringBefore('\n') }
        }
    return ReplyTarget(
        messageId = messageId,
        senderName = senderName,
        textPreview = preview,
    )
}

data class EmojiReactionGroup(
    val emoji: String,
    val count: Int,
    val hasReacted: Boolean,
)

internal fun groupReactions(list: List<ReactionEntity>): Map<String, List<ReactionEntity>> {
    return list.groupBy { it.messageId }
}

internal fun groupReactionsByEmoji(
    reactions: List<ReactionEntity>,
    ownDid: String,
): List<EmojiReactionGroup> {
    return reactions.groupBy { it.emoji }.map { (emoji, list) ->
        val deduped = list.distinctBy { MlsSdkManager.stripDidFragment(it.senderDid).lowercase() }
        EmojiReactionGroup(
            emoji = emoji,
            count = deduped.size,
            hasReacted = deduped.any { MlsSdkManager.canonicalDidEquals(it.senderDid, ownDid) },
        )
    }
}

private fun userFriendlySendError(e: Throwable): String {
    MlsOd1cBridge.userMessageForOd1cError(e)?.let { return it }
    val body = e.message.orEmpty()
    return when {
        MlsSdkManager.isPendingDeviceAccessMessage(body) ->
            "This device is waiting for approval. Pair it from an existing device " +
                "in Encrypted Devices & Backup settings."
        body.contains("ConversationQuarantined", ignoreCase = true) ->
            "Conversation paused. Reset to continue."
        body.contains("NoKeyPackagesPublished") ->
            "Your device hasn't published its keys yet. Please wait a few seconds and try again."
        body.contains("GroupFrozen") -> {
            val retryAfterSeconds =
                Regex(""""retryAfterSeconds"\s*:\s*(\d+)""")
                    .find(body)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toLongOrNull()
            if (retryAfterSeconds != null) {
                "This conversation is being repaired. Try again in ${retryAfterSeconds}s."
            } else {
                "This conversation is being repaired. Try again in a few minutes."
            }
        }
        body.contains("RateLimited") -> {
            val isPerDevice = body.contains("\"device-convo\"")
            if (isPerDevice) {
                "Your device just rejoined this conversation. Wait a minute and try again."
            } else {
                "Conversation is busy. Try again shortly."
            }
        }
        else -> ConversationDetailViewModel.cleanErrorMessage(e).ifBlank { "Failed to send message" }
    }
}

internal fun MessageEntity.toChatItem(
    userDid: String,
    senderNames: Map<String, String>,
    payloadParseCache: MlsPayloadParseCache? = null,
): ChatMessageItem {
    val rawText = displayText
    val bareSender = MlsSdkManager.stripDidFragment(senderDID)
    val isOwnMessage = isSent || (bareSender.isNotEmpty() && bareSender == MlsSdkManager.stripDidFragment(userDid))
    val knownSenderName = senderNames[bareSender] ?: senderNames[senderDID]
    val attributedStatus = statusLine?.let { attributedStatusLine(it, isOwnMessage, knownSenderName, bareSender) }
    val parsedPayload =
        when {
            attributedStatus != null || plaintextExpired -> {
                payloadParseCache?.remove(messageID)
                null
            }
            else -> payloadParseCache?.getOrParse(messageID, rawText) ?: parseMlsPayload(rawText)
        }
    val finalText = attributedStatus ?: rawText
    val status = resolveDeliveryStatus(isOwnMessage)
    return ChatMessageItem(
        id = messageID,
        senderDid = bareSender,
        senderName = knownSenderName,
        text = finalText,
        timestamp = sentAt.time,
        isOwn = isOwnMessage,
        isDelivered = isDelivered,
        deliveryStatus = status,
        errorMessage = error,
        isSystem = attributedStatus != null,
        isPlaintextUnavailable = !hasPlaintext || isTombstone != 0 || deletedAt != null,
        parsedMessage = parsedPayload?.message ?: ParsedMlsMessage.PlainText(finalText),
        replyTo = parsedPayload?.replyTo,
    )
}

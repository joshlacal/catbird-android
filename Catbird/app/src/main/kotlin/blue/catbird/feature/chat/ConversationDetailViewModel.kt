package blue.catbird.feature.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Parcelable
import androidx.core.graphics.scale
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.chat.TypingIndicatorManager
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.domain.model.ReportSubject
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
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.OwnDeviceLifecycleState
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.mlsSystemMessageDisplayText
import blue.catbird.mls.mlsSystemMessageKeyFromText
import blue.catbird.mls.parseMlsPayload
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import timber.log.Timber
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
    val parsedMessage: ParsedMlsMessage = ParsedMlsMessage.PlainText(text),
    val replyTo: MLSReplyRef? = null,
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
) {
    val description: String
        get() =
            when (reasonTag) {
                "peer_bad_commit" -> "A security check paused this chat after an invalid group update"
                "framing_error" -> "A security check paused this chat after unreadable messages"
                "equivocation" -> "A security check paused this chat after conflicting message records"
                else -> "This conversation is paused"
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
    val draftRestored: String? = null,
)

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
    ) : ViewModel() {
        companion object {
            private const val KEY_DRAFT_TEXT = "draft_text"
            private const val KEY_REPLY_TARGET = "reply_target"

            const val INITIAL_MESSAGE_LIMIT = 50
            const val MESSAGE_PAGE_SIZE = 50

            fun cleanErrorMessage(e: Throwable): String {
                val raw =
                    when (e) {
                        is MlsFfiPanicException -> "Secure messaging engine error"
                        is MlsException -> e.message.orEmpty()
                        else -> e.message.orEmpty()
                    }
                if (MlsSdkManager.isPendingDeviceAccessMessage(raw)) {
                    return "This device is waiting for approval. Enter a 6-digit pairing code " +
                        "from an existing device in Spaces & Backup settings."
                }
                if (raw.contains("ConversationQuarantined", ignoreCase = true)) {
                    return "Conversation paused. Reset to continue."
                }
                return cleanErrorMessage(raw)
            }

            fun cleanErrorMessage(message: String?): String {
                if (message.isNullOrBlank()) return "An error occurred"
                var cleaned = message.trim()
                while (cleaned.startsWith("message=", ignoreCase = true)) {
                    cleaned = cleaned.substring("message=".length).trim()
                }
                return cleaned.ifBlank { "An error occurred" }
            }
        }

        private val conversationId: String = savedStateHandle["conversationId"] ?: ""

        /** Failed messages the user retried; hidden from the timeline (see [retryMessage]). */
        private val retriedFailedIds = MutableStateFlow<Set<String>>(emptySet())
        private val restoredReplyTarget: ReplyTarget? = savedStateHandle[KEY_REPLY_TARGET]

        private val _uiState =
            MutableStateFlow(
                ConversationDetailUiState(
                    conversationId = conversationId,
                    replyTarget = restoredReplyTarget,
                ),
            )
        val uiState: StateFlow<ConversationDetailUiState> = _uiState

        val currentUserDid: String get() = sessionManager.getSession()?.did.orEmpty()

        private val senderNames = mutableMapOf<String, String>()
        private val messageLimit = MutableStateFlow(INITIAL_MESSAGE_LIMIT)

        @Volatile
        private var lastLoadedCount = 0

        init {
            loadConversationInfo()
            observeMessages()
            observeConversation()
            observeReactions()
            observeTyping()
            markAsRead()
            checkPendingInvitation()
        }

        private fun observeMessages() {
            val userDid = sessionManager.getSession()?.did ?: return
            viewModelScope.launch {
                combine(
                    messageLimit,
                    mlsSdkManager.observeMessages(conversationId),
                    retriedFailedIds,
                ) { limit, entities, retried ->
                    // The Rust store returns the newest sequences first. The timeline consumes oldest first.
                    val bounded = entities.take(limit).asReversed()
                    lastLoadedCount = bounded.size
                    bounded
                        .map { it.toChatItem(userDid, senderNames) }
                        .filterNot { it.id in retried && it.deliveryStatus.isFailed }
                }.flowOn(ioDispatcher)
                    .collect { items ->
                        _uiState.update { it.copy(messages = items, isLoading = false) }
                    }
            }
        }

        fun loadOlderMessages() {
            if (lastLoadedCount < messageLimit.value) return
            messageLimit.update { it + MESSAGE_PAGE_SIZE }
        }

        private fun observeConversation() {
            viewModelScope.launch {
                mlsSdkManager.observeConversation(conversationId).collect { entity ->
                    if (entity != null) {
                        val quarantine =
                            if (entity.isQuarantined) {
                                QuarantineState(
                                    reasonTag = entity.quarantineReasonTag ?: "unknown",
                                    sinceMs = entity.quarantineSinceMs,
                                    suspectedDids =
                                        entity.quarantineSuspectedDids
                                            ?.split(',')
                                            ?.filter { it.isNotBlank() }
                                            ?: emptyList(),
                                )
                            } else {
                                null
                            }
                        _uiState.value =
                            _uiState.value.copy(
                                mutedUntil = entity.mutedUntil,
                                quarantine = quarantine,
                            )
                    }
                }
            }
        }

        private fun loadConversationInfo() {
            viewModelScope.launch {
                mlsSdkManager.getConversationSnapshot(conversationId)?.let { convo ->
                    val activeMembers = mlsSdkManager.getActiveMembersSnapshot(conversationId)
                    val memberCount = activeMembers.size
                    val isGroup = memberCount > 2
                    val userDid = sessionManager.getSession()?.did
                    val peerDid =
                        if (!isGroup) {
                            activeMembers
                                .firstOrNull { !MlsSdkManager.canonicalDidEquals(it.did, userDid) }
                                ?.did
                                ?.let { MlsSdkManager.stripDidFragment(it) }
                        } else {
                            null
                        }

                    if (isGroup) {
                        activeMembers.forEach { member ->
                            val canonicalDid = MlsSdkManager.stripDidFragment(member.did)
                            val name = member.displayName ?: member.handle ?: canonicalDid
                            senderNames[canonicalDid] = name
                        }
                    }

                    _uiState.value =
                        _uiState.value.copy(
                            conversationName = convo.title ?: "Conversation",
                            isGroup = isGroup,
                            memberCount = memberCount,
                            mutedUntil = convo.mutedUntil,
                            peerDid = peerDid,
                        )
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

        fun background(currentText: String? = null) {
            currentText?.let {
                savedStateHandle["draft_$conversationId"] = it
                savedStateHandle[KEY_DRAFT_TEXT] = it
                draftStore?.set(conversationId, it)
            }
            markAsRead()
            typingIndicatorManager?.onLocalMessageSent { }
        }

        fun getDraft(): String =
            savedStateHandle["draft_$conversationId"]
                ?: savedStateHandle[KEY_DRAFT_TEXT]
                ?: draftStore?.get(conversationId).orEmpty()

        fun onComposerTextChanged(text: String) {
            savedStateHandle["draft_$conversationId"] = text
            savedStateHandle[KEY_DRAFT_TEXT] = text
            draftStore?.set(conversationId, text)
            typingIndicatorManager?.onLocalUserTyping(conversationId, text) { }
        }

        /**
         * Resends a failed message in place: the failed row is hidden before the resend so the
         * timeline shows one copy, not the failed original plus the new send. A second tap on
         * the same row is ignored. The row stays hidden for this screen's lifetime only; the
         * failed record itself is owned by the Rust store.
         */
        fun retryMessage(messageId: String) {
            val targetMessage = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
            if (!targetMessage.deliveryStatus.isFailed || messageId in retriedFailedIds.value) return
            retriedFailedIds.update { it + messageId }
            _uiState.update { state -> state.copy(messages = state.messages.filterNot { it.id == messageId }) }
            sendMessage(targetMessage.text)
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
                savedStateHandle["draft_$conversationId"] = text
                savedStateHandle[KEY_DRAFT_TEXT] = text
                draftStore?.set(conversationId, text)
                _uiState.update {
                    it.copy(
                        error = "Accept this invitation before sending messages.",
                        draftRestored = text,
                    )
                }
                return
            }

            // Defense in depth: composer is hidden when quarantined, but the
            // user could still hit Send via voice command / accessibility before
            // recomposition. Surface the same UX as the orchestrator's preflight.
            if (_uiState.value.quarantine != null) {
                savedStateHandle["draft_$conversationId"] = text
                savedStateHandle[KEY_DRAFT_TEXT] = text
                draftStore?.set(conversationId, text)
                _uiState.update {
                    it.copy(
                        error = "Conversation paused. Reset to continue.",
                        draftRestored = text,
                    )
                }
                return
            }

            // Snapshot + clear the reply target up-front so the composer bar
            // disappears immediately and a failed send doesn't silently re-target.
            // If send fails, replyTarget is restored alongside the draft.
            val replyTarget = _uiState.value.replyTarget
            typingIndicatorManager?.onLocalMessageSent { }

            // Clear saved draft and reply target up-front so that in-flight messages
            // immediately clear the composer draft state. If send fails in the coroutine
            // below, the draft and reply target are restored in the catch block.
            savedStateHandle.remove<String>("draft_$conversationId")
            savedStateHandle.remove<String>(KEY_DRAFT_TEXT)
            savedStateHandle.remove<ReplyTarget>(KEY_REPLY_TARGET)
            draftStore?.clear(conversationId)

            // P0-1: messageProcessor.sendMessage() suspends but its body calls
            // bridge.sendMessage() synchronously, which goes through
            // MLSPlatformLayer's runBlocking HTTP callback. Dispatch off Main.
            viewModelScope.launch(ioDispatcher) {
                _uiState.update { it.copy(isSending = true, error = null, replyTarget = null) }
                try {
                    messageProcessor.sendMessage(
                        conversationId,
                        text,
                        replyTo = replyTarget?.let { MLSReplyRef(it.messageId) },
                    )
                    // Only clear saved draft and reply target after success
                    savedStateHandle.remove<String>("draft_$conversationId")
                    savedStateHandle.remove<String>(KEY_DRAFT_TEXT)
                    savedStateHandle.remove<ReplyTarget>(KEY_REPLY_TARGET)
                    draftStore?.clear(conversationId)
                    _uiState.update { it.copy(isSending = false) }
                } catch (e: Exception) {
                    // Retain draft across send failure / rejection
                    savedStateHandle["draft_$conversationId"] = text
                    savedStateHandle[KEY_DRAFT_TEXT] = text
                    draftStore?.set(conversationId, text)

                    val errString = e.message.orEmpty()
                    val isInvitationPending =
                        errString.contains("Accept this invitation") ||
                            (e is MlsException.InvalidArgument && errString.contains("Accept this invitation"))
                    val pendingAccess = MlsSdkManager.isPendingDeviceAccessError(e)

                    _uiState.update {
                        it.copy(
                            isSending = false,
                            error = userFriendlySendError(e),
                            draftRestored = text,
                            replyTarget = replyTarget,
                            isPendingInvitation = if (isInvitationPending) true else it.isPendingInvitation,
                            isPendingDeviceAccess = if (pendingAccess) true else it.isPendingDeviceAccess,
                        )
                    }
                }
            }
        }

        /**
         * Set the active reply target from a loaded message. The parent's sender
         * name and a short text preview are resolved here so the composer bar can
         * render without re-querying.
         */
        fun setReplyTarget(messageId: String) {
            val target = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
            val senderName =
                target.senderName
                    ?: if (target.isOwn) "You" else target.senderDid.takeLast(12)
            val preview =
                when (val parsed = target.parsedMessage) {
                    is ParsedMlsMessage.ImageMessage ->
                        parsed.caption.ifBlank { "Photo" }
                    is ParsedMlsMessage.PlainText -> parsed.text
                }
            val targetObj =
                ReplyTarget(
                    messageId = messageId,
                    senderName = senderName,
                    textPreview = preview,
                )
            savedStateHandle[KEY_REPLY_TARGET] = targetObj
            _uiState.value = _uiState.value.copy(replyTarget = targetObj)
        }

        fun clearReplyTarget() {
            savedStateHandle.remove<ReplyTarget>(KEY_REPLY_TARGET)
            _uiState.value = _uiState.value.copy(replyTarget = null)
        }

        fun sendImageMessage(
            uri: android.net.Uri,
            contentResolver: android.content.ContentResolver,
            altText: String?,
            caption: String,
        ) {
            if (_uiState.value.quarantine != null) {
                _uiState.value =
                    _uiState.value.copy(
                        error = "Conversation paused. Reset to continue.",
                    )
                return
            }

            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(isSending = true, error = null)
                try {
                    val options =
                        BitmapFactory.Options().apply {
                            inJustDecodeBounds = true
                        }
                    contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }

                    val srcWidth = options.outWidth
                    val srcHeight = options.outHeight
                    if (srcWidth <= 0 || srcHeight <= 0) {
                        throw IllegalArgumentException("Invalid image dimensions")
                    }

                    val longestEdge = maxOf(srcWidth, srcHeight)
                    val maxEdge = 2048
                    var sampleSize = 1
                    while (longestEdge / sampleSize > maxEdge) {
                        sampleSize *= 2
                    }

                    val decodeOptions =
                        BitmapFactory.Options().apply {
                            inSampleSize = sampleSize
                        }
                    val bitmap =
                        contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, decodeOptions)
                        } ?: throw IllegalArgumentException("Could not decode image bitmap")

                    val currentWidth = bitmap.width
                    val currentHeight = bitmap.height
                    val scaledBitmap =
                        if (currentWidth > maxEdge || currentHeight > maxEdge) {
                            val ratio = currentWidth.toFloat() / currentHeight.toFloat()
                            val (targetWidth, targetHeight) =
                                if (currentWidth > currentHeight) {
                                    maxEdge to (maxEdge / ratio).toInt().coerceAtLeast(1)
                                } else {
                                    (maxEdge * ratio).toInt().coerceAtLeast(1) to maxEdge
                                }
                            bitmap.scale(targetWidth, targetHeight).also {
                                if (it !== bitmap) {
                                    bitmap.recycle()
                                }
                            }
                        } else {
                            bitmap
                        }

                    val finalWidth = scaledBitmap.width
                    val finalHeight = scaledBitmap.height

                    var quality = 90
                    var compressedBytes: ByteArray? = null
                    while (quality >= 0) {
                        val bos = java.io.ByteArrayOutputStream()
                        scaledBitmap.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                        val bytes = bos.toByteArray()
                        if (bytes.size <= 1_000_000) {
                            compressedBytes = bytes
                            break
                        }
                        quality -= 10
                    }
                    scaledBitmap.recycle()

                    val finalBytes = compressedBytes ?: throw IllegalArgumentException("Failed to compress image to <= 1MB")

                    mlsImageSender.sendImage(
                        conversationId = conversationId,
                        imageBytes = finalBytes,
                        width = finalWidth,
                        height = finalHeight,
                        altText = altText,
                        caption = caption,
                    )

                    _uiState.value = _uiState.value.copy(isSending = false)
                } catch (e: Exception) {
                    val pendingAccess = MlsSdkManager.isPendingDeviceAccessError(e)
                    _uiState.value =
                        _uiState.value.copy(
                            isSending = false,
                            isPendingDeviceAccess = if (pendingAccess) true else _uiState.value.isPendingDeviceAccess,
                            error = userFriendlySendError(e),
                        )
                }
            }
        }

        suspend fun loadImageBytes(embed: MLSImageEmbedData): ByteArray =
            withContext(ioDispatcher) {
                val keyBytes = MLSBlobCrypto.base64Decode(embed.key)
                val ivBytes = MLSBlobCrypto.base64Decode(embed.iv)
                mlsImageCache.getImageBytes(embed.blobId, keyBytes, ivBytes, embed.sha256)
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
                        subject = ReportSubject.Account(did),
                        reason = "Spam reported from chat conversation",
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

        override fun onCleared() {
            super.onCleared()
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
            val userDid = sessionManager.getSession()?.did ?: return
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
    val body = e.message.orEmpty()
    return when {
        MlsSdkManager.isPendingDeviceAccessMessage(body) ->
            "This device is waiting for approval. Enter a 6-digit pairing code " +
                "from an existing device in Spaces & Backup settings."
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

private fun MessageEntity.toChatItem(
    userDid: String,
    senderNames: Map<String, String>,
): ChatMessageItem {
    val rawText = displayText
    val resolvedSystemType = systemMessageType ?: mlsSystemMessageKeyFromText(rawText)
    val finalText = mlsSystemMessageDisplayText(resolvedSystemType, rawText)
    val parsedPayload =
        if (resolvedSystemType == null) {
            parseMlsPayload(rawText)
        } else {
            null
        }
    val bareSender = MlsSdkManager.stripDidFragment(senderDID)
    val isOwnMessage = MlsSdkManager.canonicalDidEquals(senderDID, userDid) || isSent
    val isRetryableFailure =
        processingState == "failed" ||
            processingState == "failed_retryable" ||
            error != null
    val status =
        when {
            processingState == "failed_terminal" -> MessageDeliveryStatus.FAILED_TERMINAL
            isRetryableFailure -> MessageDeliveryStatus.FAILED_RETRYABLE
            !isDelivered && isOwnMessage -> MessageDeliveryStatus.PENDING
            else -> MessageDeliveryStatus.DELIVERED
        }
    return ChatMessageItem(
        id = messageID,
        senderDid = bareSender,
        senderName = senderNames[bareSender] ?: senderNames[senderDID],
        text = finalText,
        timestamp = sentAt.time,
        isOwn = isOwnMessage,
        isDelivered = isDelivered,
        deliveryStatus = status,
        errorMessage = error,
        isSystem = resolvedSystemType != null,
        parsedMessage = parsedPayload?.message ?: ParsedMlsMessage.PlainText(finalText),
        replyTo = parsedPayload?.replyTo,
    )
}

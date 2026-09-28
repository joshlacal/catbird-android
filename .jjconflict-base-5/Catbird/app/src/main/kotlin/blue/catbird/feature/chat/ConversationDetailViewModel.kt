package blue.catbird.feature.chat

import android.os.Parcelable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.MessageDraftStore
import kotlinx.parcelize.Parcelize
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.FfiQuarantineReason
import blue.catbird.mls.MLSClient
import blue.catbird.mls.DirectRequestRepository
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.OrchestratorBridgeException
import blue.catbird.mls.describe
import blue.catbird.mls.mlsSystemMessageDisplayText
import blue.catbird.mls.mlsSystemMessageKeyFromText
import blue.catbird.mls.parseGroupFrozenException
import blue.catbird.mls.reasonTagToFfi
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.ReportSubject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MLSReplyRef
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.mls.parseMlsPayload

import blue.catbird.data.chat.TypingIndicatorManager
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.domain.model.MessageDeliveryStatus

data class ChatMessageItem(
    val id: String,
    val senderDid: String,
    val senderName: String? = null,
    val text: String,
    val timestamp: Long,
    val isOwn: Boolean,
    val isDelivered: Boolean,
    val deliveryStatus: MessageDeliveryStatus = if (!isDelivered && isOwn) MessageDeliveryStatus.PENDING else MessageDeliveryStatus.DELIVERED,
    val errorMessage: String? = null,
    val isSystem: Boolean = false,
    val parsedMessage: ParsedMlsMessage = ParsedMlsMessage.PlainText(text),
    /**
     * Non-null when this message is a reply. Carries the id of the parent
     * message; the parent's sender/preview are resolved from the loaded
     * message list at render time (or shown as "unavailable" if not loaded).
     */
    val replyTo: MLSReplyRef? = null,
)

/**
 * Active reply composition target, driven by long-press → "Reply". Held in
 * UI state so the composer can show a "Replying to …" bar and stamp the
 * outgoing payload's `replyTo` field.
 */
@Parcelize
data class ReplyTarget(
    val messageId: String,
    val senderName: String,
    val textPreview: String,
) : Parcelable

data class QuarantineState(
    val reason: FfiQuarantineReason?,
    val reasonTag: String,
    val sinceMs: Long?,
    val suspectedDids: List<String>,
) {
    val description: String
        get() = reason?.describe() ?: "This conversation is paused"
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
    /**
     * Layer 3 quarantine state. Non-null when the conversation has been
     * paused by the orchestrator due to repeated peer-bad commits or framing
     * failures. Drives the persistent banner + disabled composer.
     */
    val quarantine: QuarantineState? = null,
    /** Set while the user-confirmed manual reset is in flight. */
    val isResettingQuarantine: Boolean = false,
    val reactions: Map<String, List<ReactionEntity>> = emptyMap(),
    val peerDid: String? = null,
    val blockSuccess: Boolean = false,
    val reportSuccess: Boolean = false,
    /** Active reply target set via long-press → "Reply"; null = normal send. */
    val replyTarget: ReplyTarget? = null,
    val typingState: TypingIndicatorState = TypingIndicatorState.None,
    val directRequest: DirectRequestEntity? = null,
    val requestPolicyLoaded: Boolean = false,
    val ordinaryMessagingAllowed: Boolean = false,
    val isAcceptingRequest: Boolean = false,
    val pendingGroupInvitation: Boolean = false,
    val isScreenOwner: Boolean = true,
) {
    val canSend: Boolean get() = isScreenOwner && requestPolicyLoaded && (directRequest?.canSend ?: ordinaryMessagingAllowed)
    val canEmitReceipts: Boolean get() = isScreenOwner && requestPolicyLoaded && (directRequest?.canEmitReceipts ?: ordinaryMessagingAllowed)
    val canAdminister: Boolean get() = isScreenOwner && requestPolicyLoaded && (directRequest?.canAdminister ?: ordinaryMessagingAllowed)
    val canAcceptRequest: Boolean get() = isScreenOwner && requestPolicyLoaded && !isAcceptingRequest && (directRequest?.canAccept == true)
    val canCloseRequest: Boolean get() = isScreenOwner && requestPolicyLoaded && !isAcceptingRequest && (directRequest?.canClose == true)
}

@HiltViewModel
class ConversationDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val messageDao: MessageDao,
    private val conversationDao: ConversationDao,
    private val memberDao: MemberDao,
    private val reactionDao: ReactionDao,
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
    private val directRequests: DirectRequestRepository,
) : ViewModel() {

    companion object {
        private const val KEY_DRAFT_TEXT = "draft_text"
        private const val KEY_REPLY_TARGET = "reply_target"

        /** Most-recent messages loaded when a conversation is first opened. */
        const val INITIAL_MESSAGE_LIMIT = 50

        /** Additional messages loaded per [loadOlderMessages] call. */
        const val MESSAGE_PAGE_SIZE = 50

        /** Max decrypted-plaintext entries retained across Room re-emissions. */
        const val PLAINTEXT_CACHE_MAX = 500
    }

    private val conversationId: String = savedStateHandle["conversationId"] ?: ""
    private val restoredReplyTarget: ReplyTarget? = savedStateHandle[KEY_REPLY_TARGET]
    private var detailOwner: String? = runCatching { directRequests.owner() }.getOrNull()
    private val currentOwner: String get() = detailOwner ?: directRequests.owner()
    private fun ownsScreen(): Boolean {
        val current = runCatching { directRequests.owner() }.getOrNull() ?: return false
        val expected = detailOwner ?: current.also { detailOwner = it }
        return current == expected
    }
    private val requestHint: Boolean = savedStateHandle["requestHint"] ?: false

    private val _uiState = MutableStateFlow(
        ConversationDetailUiState(
            conversationId = conversationId,
            replyTarget = restoredReplyTarget,
        )
    )
    val uiState: StateFlow<ConversationDetailUiState> = _uiState

    val currentUserDid: String get() = sessionManager.getSession()?.did.orEmpty()

    // Cache sender DID -> display name
    private val senderNames = mutableMapOf<String, String>()

    /**
     * How many most-recent messages the bounded Room query loads. Grown by
     * [loadOlderMessages]; [lastLoadedCount] guards against unbounded growth
     * once we've paged past the start of history.
     */
    private val messageLimit = MutableStateFlow(INITIAL_MESSAGE_LIMIT)

    @Volatile
    private var lastLoadedCount = 0

    /**
     * LRU cache of decrypted plaintext keyed by message id. The encrypted
     * payload is immutable once persisted, so a hit is always valid — this
     * avoids re-running the FFI decrypt on every Room emission (typing,
     * reactions, read-receipts all re-emit the whole list).
     */
    private val plaintextCache = object : LinkedHashMap<String, String>(
        /* initialCapacity = */ 128,
        /* loadFactor = */ 0.75f,
        /* accessOrder = */ true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > PLAINTEXT_CACHE_MAX
    }

    init {
        loadConversationInfo()
        observeMessages()
        observeConversation()
        observeReactions()
        observeTyping()
        markAsRead()
        observeDirectRequest()
    }

    private fun observeDirectRequest() {
        viewModelScope.launch(ioDispatcher) {
            directRequests.observeOwner().collect { owner ->
                if (detailOwner == null && owner != null) {
                    detailOwner = owner
                }
                if (owner != detailOwner) {
                    plaintextCache.clear()
                    senderNames.clear()
                    _uiState.value = ConversationDetailUiState(conversationId = conversationId, isLoading = false,
                        isScreenOwner = false,
                        error = "Your account changed. Open Chats again to view this conversation.")
                } else if (owner != null) {
                    _uiState.update { it.copy(isScreenOwner = true) }
                    refreshDirectRequest()
                }
            }
        }
        viewModelScope.launch(ioDispatcher) {
            directRequests.observe(conversationId).collect { request ->
                if (!ownsScreen()) return@collect
                val prevRequest = _uiState.value.directRequest
                _uiState.update { it.copy(directRequest = request, isScreenOwner = true) }
                if (prevRequest != null && prevRequest.canAccept != request?.canAccept) {
                    refreshDirectRequest()
                }
            }
        }
    }

    fun refreshDirectRequest() {
        if (!ownsScreen()) return
        val owner = detailOwner ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                if (!ownsScreen()) return@launch
                val requests = directRequests.hydrate(expectedOwner = owner)
                val knownRequest = requestHint || requests.any { it.conversationId == conversationId }
                val ordinaryAllowed = if (knownRequest) {
                    directRequests.refresh(conversationId, expectedOwner = owner).capabilities.canSend
                } else directRequests.ordinarySendAllowed(conversationId, expectedOwner = owner)
                val groupPending = !knownRequest && !ordinaryAllowed &&
                    directRequests.pendingGroupInvitation(conversationId, expectedOwner = owner)
                if (!ownsScreen()) return@launch
                _uiState.update { it.copy(requestPolicyLoaded = true, ordinaryMessagingAllowed = ordinaryAllowed,
                    pendingGroupInvitation = groupPending, isScreenOwner = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (!ownsScreen()) return@launch
                _uiState.update { it.copy(error = "Message status could not be verified. Try again.") }
            }
        }
    }

    fun acceptGroupInvitation() {
        val state = _uiState.value
        if (!state.requestPolicyLoaded || !state.pendingGroupInvitation || state.isAcceptingRequest) return
        _uiState.update { it.copy(isAcceptingRequest = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                directRequests.acceptGroupInvitation(conversationId, expectedOwner = currentOwner)
                if (ownsScreen()) refreshDirectRequest()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (ownsScreen()) _uiState.update { it.copy(error = "Group acceptance could not be confirmed. Refresh to check.") }
            } finally { if (ownsScreen()) _uiState.update { it.copy(isAcceptingRequest = false) } }
        }
    }

    fun acceptDirectRequest() {
        if (!ownsScreen()) {
            _uiState.update { it.copy(error = "Your account changed. Open Chats again to view this conversation.") }
            return
        }
        if (!_uiState.value.canAcceptRequest) {
            if (!_uiState.value.requestPolicyLoaded) {
                _uiState.update { it.copy(error = "Message status is still loading. Try again.") }
            } else if (_uiState.value.directRequest?.canAccept != true) {
                _uiState.update { it.copy(error = "This request cannot be accepted.") }
            }
            return
        }
        _uiState.update { it.copy(isAcceptingRequest = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                directRequests.accept(conversationId, expectedOwner = currentOwner)
                if (ownsScreen()) refreshDirectRequest()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (!ownsScreen()) return@launch
                _uiState.update { it.copy(error = "Acceptance could not be confirmed. Try again.") }
            } finally { _uiState.update { it.copy(isAcceptingRequest = false) } }
        }
    }

    fun closeDirectRequest() {
        if (!ownsScreen()) {
            _uiState.update { it.copy(error = "Your account changed. Open Chats again to view this conversation.") }
            return
        }
        if (!_uiState.value.canCloseRequest) {
            if (!_uiState.value.requestPolicyLoaded) {
                _uiState.update { it.copy(error = "Message status is still loading. Try again.") }
            } else if (_uiState.value.directRequest?.canClose != true) {
                _uiState.update { it.copy(error = "This request cannot be closed.") }
            }
            return
        }
        _uiState.update { it.copy(isAcceptingRequest = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                directRequests.close(conversationId, expectedOwner = currentOwner)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (!ownsScreen()) return@launch
                _uiState.update { it.copy(error = "Closing this request could not be confirmed. Try again.") }
            } finally { _uiState.update { it.copy(isAcceptingRequest = false) } }
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeMessages() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            messageLimit
                .flatMapLatest { limit -> messageDao.getRecentMessages(conversationId, limit) }
                .map { entities ->
                    lastLoadedCount = entities.size
                    // Field-level encryption (Task 14): decrypt payload_encrypted
                    // for each row. The Rust context already has the content root
                    // key installed by MLSClient.ensureContext. Bounded query is
                    // newest-first; reverse to chronological for display.
                    val ctx = runCatching { mlsClient.getContext() }.getOrNull()
                    entities.asReversed().map { it.toChatItem(userDid, ctx) }
                }
                // Move the map + FFI decrypt off the Main-collected Room flow.
                .flowOn(ioDispatcher)
                .collect { items ->
                if (!ownsScreen()) return@collect
                    _uiState.update { it.copy(messages = items, isLoading = false) }
                }
        }
    }

    /**
     * Grow the bounded message window by one page. No-op once we've loaded
     * fewer rows than the current limit (i.e. we've reached the start of
     * history), so repeated scroll-to-top does not inflate the query forever.
     */
    fun loadOlderMessages() {
        if (lastLoadedCount < messageLimit.value) return
        messageLimit.update { it + MESSAGE_PAGE_SIZE }
    }

    private fun observeConversation() {
        viewModelScope.launch {
            conversationDao.observeConversation(conversationId).collect { entity ->
                if (!ownsScreen()) return@collect
                if (entity != null) {
                    val quarantine = if (entity.isQuarantined) {
                        QuarantineState(
                            reason = reasonTagToFfi(entity.quarantineReasonTag),
                            reasonTag = entity.quarantineReasonTag ?: "unknown",
                            sinceMs = entity.quarantineSinceMs,
                            suspectedDids = entity.quarantineSuspectedDids
                                ?.split(',')
                                ?.filter { it.isNotBlank() }
                                ?: emptyList(),
                        )
                    } else null
                    _uiState.value = _uiState.value.copy(
                        mutedUntil = entity.mutedUntil,
                        quarantine = quarantine,
                    )
                }
            }
        }
    }

    private fun loadConversationInfo() {
        viewModelScope.launch {
            conversationDao.getConversation(conversationId)?.let { convo ->
                val activeMembers = memberDao.getActiveMembersList(conversationId)
                if (!ownsScreen()) return@launch
                val memberCount = activeMembers.size
                val isGroup = memberCount > 2
                val userDid = sessionManager.getSession()?.did
                val peerDid = if (!isGroup) {
                    activeMembers.firstOrNull { it.did != userDid }?.did
                } else null

                // Pre-load sender names for group chats
                if (isGroup) {
                    activeMembers.forEach { member ->
                        val name = member.displayName ?: member.handle ?: member.did
                        senderNames[member.did] = name
                    }
                }

                _uiState.value = _uiState.value.copy(
                    conversationName = convo.title ?: "Conversation",
                    isGroup = isGroup,
                    memberCount = memberCount,
                    mutedUntil = convo.mutedUntil,
                    peerDid = peerDid,
                )
            }
        }
    }

    private fun observeTyping() {
        viewModelScope.launch {
            typingIndicatorManager?.observeTypingUsers(conversationId)?.collect { dids ->
                if (!ownsScreen()) return@collect
                val nameResolver: (String) -> String = { did ->
                    senderNames[did] ?: did.takeLast(12)
                }
                val state = TypingIndicatorManager.formatTypingState(dids, nameResolver)
                _uiState.update { it.copy(typingState = state) }
            }
        }
    }

    fun markAsRead() {
        if (!ownsScreen() || !_uiState.value.canEmitReceipts) return
        val operation = runCatching { mlsClient.captureAccountOperation(currentOwner) }.getOrNull() ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                if (!ownsScreen() || !_uiState.value.canEmitReceipts) return@launch
                operation.run { messageDao.markAllAsRead(conversationId) }
            } catch (e: Exception) {
                Timber.w(e, "Failed to mark all as read for $conversationId")
            }
        }
    }

    fun resume() {
        refreshDirectRequest()
        markAsRead()
    }

    fun background(currentText: String? = null) {
        currentText?.let {
            savedStateHandle["draft_$conversationId"] = it
            savedStateHandle[KEY_DRAFT_TEXT] = it
            draftStore?.set(conversationId, it)
        }
        markAsRead()
        if (ownsScreen() && _uiState.value.canSend) typingIndicatorManager?.onLocalMessageSent { }
    }

    fun getDraft(): String =
        savedStateHandle["draft_$conversationId"]
            ?: savedStateHandle[KEY_DRAFT_TEXT]
            ?: draftStore?.get(conversationId).orEmpty()

    fun onComposerTextChanged(text: String) {
        if (!ownsScreen() || !_uiState.value.canSend) return
        savedStateHandle["draft_$conversationId"] = text
        savedStateHandle[KEY_DRAFT_TEXT] = text
        draftStore?.set(conversationId, text)
        typingIndicatorManager?.onLocalUserTyping(conversationId, text) { }
    }

    fun retryMessage(messageId: String) {
        val targetMessage = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
        sendMessage(targetMessage.text)
    }

    fun sendMessage(text: String) {
        if (!ownsScreen() || !_uiState.value.canSend) return
        if (text.isBlank()) return
        savedStateHandle.remove<String>("draft_$conversationId")
        savedStateHandle.remove<String>(KEY_DRAFT_TEXT)
        savedStateHandle.remove<ReplyTarget>(KEY_REPLY_TARGET)
        draftStore?.clear(conversationId)
        typingIndicatorManager?.onLocalMessageSent { }
        // Defense in depth: composer is hidden when quarantined, but the
        // user could still hit Send via voice command / accessibility before
        // recomposition. Surface the same UX as the orchestrator's preflight.
        if (_uiState.value.quarantine != null) {
            _uiState.value = _uiState.value.copy(
                error = "Conversation paused. Reset to continue.",
            )
            return
        }
        // Snapshot + clear the reply target up-front so the composer bar
        // disappears immediately and a failed send doesn't silently re-target.
        val replyTarget = _uiState.value.replyTarget
        val operation = runCatching { mlsClient.captureAccountOperation(currentOwner) }.getOrNull() ?: return
        // P0-1: messageProcessor.sendMessage() suspends but its body calls
        // bridge.sendMessage() synchronously, which goes through
        // MLSPlatformLayer's runBlocking HTTP callback. Dispatch off Main.
        viewModelScope.launch(ioDispatcher) {
            if (!ownsScreen() || !_uiState.value.canSend) return@launch
            _uiState.value = _uiState.value.copy(isSending = true, error = null, replyTarget = null)
            try {
                operation.run {
                    messageProcessor.sendMessageFor(currentOwner, conversationId, text,
                        replyTo = replyTarget?.let { MLSReplyRef(it.messageId) })
                }
                _uiState.value = _uiState.value.copy(isSending = false)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSending = false,
                    error = userFriendlySendError(e),
                )
            }
        }
    }

    /**
     * Set the active reply target from a loaded message. The parent's sender
     * name and a short text preview are resolved here so the composer bar can
     * render without re-querying.
     */
    fun setReplyTarget(messageId: String) {
        if (!ownsScreen() || !_uiState.value.canSend) return
        val target = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
        val senderName = target.senderName
            ?: if (target.isOwn) "You" else target.senderDid.takeLast(12)
        val preview = when (val parsed = target.parsedMessage) {
            is ParsedMlsMessage.ImageMessage ->
                parsed.caption.ifBlank { "Photo" }
            is ParsedMlsMessage.PlainText -> parsed.text
        }
        val targetObj = ReplyTarget(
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
        caption: String
    ) {
        if (!ownsScreen() || !_uiState.value.canSend) return
        if (_uiState.value.quarantine != null) {
            _uiState.value = _uiState.value.copy(
                error = "Conversation paused. Reset to continue.",
            )
            return
        }

        val operation = runCatching { mlsClient.captureAccountOperation(currentOwner) }.getOrNull() ?: return
        viewModelScope.launch(ioDispatcher) {
            if (!ownsScreen() || !_uiState.value.canSend) return@launch
            _uiState.value = _uiState.value.copy(isSending = true, error = null)
            try {
                val options = BitmapFactory.Options().apply {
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

                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                }
                val bitmap = contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOptions)
                } ?: throw IllegalArgumentException("Could not decode image bitmap")

                val currentWidth = bitmap.width
                val currentHeight = bitmap.height
                val scaledBitmap = if (currentWidth > maxEdge || currentHeight > maxEdge) {
                    val ratio = currentWidth.toFloat() / currentHeight.toFloat()
                    val (targetWidth, targetHeight) = if (currentWidth > currentHeight) {
                        maxEdge to (maxEdge / ratio).toInt().coerceAtLeast(1)
                    } else {
                        (maxEdge * ratio).toInt().coerceAtLeast(1) to maxEdge
                    }
                    Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true).also {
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

                check(ownsScreen() && _uiState.value.canSend)
                operation.run { mlsImageSender.sendImageFor(
                    owner = currentOwner,
                    conversationId = conversationId,
                    imageBytes = finalBytes,
                    width = finalWidth,
                    height = finalHeight,
                    altText = altText,
                    caption = caption
                ) }

                _uiState.value = _uiState.value.copy(isSending = false)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSending = false,
                    error = userFriendlySendError(e),
                )
            }
        }
    }

    suspend fun loadImageBytes(embed: MLSImageEmbedData): ByteArray = mlsClient.captureAccountOperation(currentOwner).run {
        withContext(ioDispatcher) {
            check(ownsScreen() && _uiState.value.canSend) { "Accept the message request before loading attachments" }
            val keyBytes = MLSBlobCrypto.base64Decode(embed.key)
            val ivBytes = MLSBlobCrypto.base64Decode(embed.iv)
            mlsImageCache.getImageBytes(embed.blobId, keyBytes, ivBytes, embed.sha256)
        }
    }

    /**
     * User-confirmed manual reset (Layer 3 quarantine exit path #3).
     *
     * Calls into the Rust orchestrator's `user_confirmed_manual_reset`, which
     * (a) reports a `user_initiated_quarantine` failure to the server's
     * reset-vote pyramid, (b) clears in-memory tracker state, (c) emits
     * `on_conversation_quarantine_cleared(via=UserConfirmedReset)` so the
     * MLSQuarantineObserver clears the persisted columns. The UI banner
     * unwinds via the Room flow.
     */
    fun userConfirmedManualReset() {
        if (!ownsScreen() || !_uiState.value.canAdminister) return
        val operation = runCatching { mlsClient.captureAccountOperation(currentOwner) }.getOrNull() ?: return
        viewModelScope.launch(ioDispatcher) {
            if (!ownsScreen() || !_uiState.value.canAdminister) return@launch
            _uiState.value = _uiState.value.copy(isResettingQuarantine = true, error = null)
            try {
                operation.run {
                    guardFfi("Orchestrator.userConfirmedManualReset") {
                        orchestrator.userConfirmedManualReset(conversationId)
                    }
                }
                _uiState.value = _uiState.value.copy(isResettingQuarantine = false)
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    isResettingQuarantine = false,
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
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

    /**
     * Map orchestrator/server errors to user-facing copy. Covers the three
     * Layer 1 typed errors that the mls-ds robustness work added to
     * `BlueCatbirdChatSubmitTransitionError`:
     *   * `NoKeyPackagesPublished` (HTTP 412)
     *   * `GroupFrozen` (HTTP 423)
     *   * `RateLimited` (HTTP 429) — both `convo` (30s) and `device-convo` (60s) scopes
     *
     * `OrchestratorBridgeException.ConversationQuarantined` is also mapped
     * here for the rare case the orchestrator preflight beats the UI gate.
     */
    private fun userFriendlySendError(e: Throwable): String {
        // Quarantine preflight from orchestrator
        if (e is OrchestratorBridgeException.ConversationQuarantined) {
            return "Conversation paused. Reset to continue."
        }
        // Server-typed errors — body / message carry the lexicon error name.
        val (status, body) = when (e) {
            is OrchestratorBridgeException.ServerException -> e.status.toInt() to e.body
            else -> -1 to (e.message.orEmpty())
        }
        return when {
            status == 412 || body.contains("NoKeyPackagesPublished") ->
                "Your device hasn't published its keys yet. Please wait a few seconds and try again."
            status == 423 || body.contains("GroupFrozen") -> {
                val retryAfterSeconds = parseGroupFrozenException(body)?.retryAfterSeconds
                if (retryAfterSeconds != null) {
                    "This conversation is being repaired. Try again in ${retryAfterSeconds}s."
                } else {
                    "This conversation is being repaired. Try again in a few minutes."
                }
            }
            status == 429 || body.contains("RateLimited") -> {
                val isPerDevice = body.contains("\"device-convo\"")
                if (isPerDevice) {
                    "Your device just rejoined this conversation. Wait a minute and try again."
                } else {
                    "Conversation is busy. Try again shortly."
                }
            }
            else -> e.message ?: "Failed to send message"
        }
    }

    /** Leave the conversation. Same FFI call for 1:1 and group (a 1:1 is a 2-member group). */
    fun leaveConversation() {
        if (!ownsScreen() || !_uiState.value.canAdminister) return
        val operation = runCatching { mlsClient.captureAccountOperation(currentOwner) }.getOrNull() ?: return
        viewModelScope.launch(ioDispatcher) {
            if (!ownsScreen() || !_uiState.value.canAdminister) return@launch
            _uiState.value = _uiState.value.copy(error = null)
            try {
                operation.run {
                    guardFfi("CatbirdClientBridge.leaveConversation") { client.leaveConversation(conversationId) }
                }
                _uiState.value = _uiState.value.copy(didLeave = true)
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to leave conversation",
                )
            }
        }
    }

    fun setMuted(mutedUntil: Long?) {
        if (!ownsScreen()) return
        val operation = runCatching { mlsClient.captureAccountOperation(currentOwner) }.getOrNull() ?: return
        // applicationScope so the write survives sheet-dismiss + screen pop / process backgrounding.
        applicationScope.launch(ioDispatcher) {
            try {
                operation.run { conversationDao.updateMutedUntil(conversationId, mutedUntil) }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to update mute state",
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
                _uiState.value = _uiState.value.copy(error = e.message ?: "Failed to block user")
            }
        }
    }

    fun reportSpam(did: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null, reportSuccess = false)
            moderationRepository.createReport(
                reasonType = "com.atproto.moderation.defs#reasonSpam",
                subject = ReportSubject.Account(did),
                reason = "Spam reported from chat conversation"
            ).fold(
                onSuccess = {
                    _uiState.value = _uiState.value.copy(reportSuccess = true)
                },
                onFailure = { e ->
                    _uiState.value = _uiState.value.copy(error = e.message ?: "Failed to report spam")
                }
            )
        }
    }

    fun clearBlockSuccess() {
        _uiState.value = _uiState.value.copy(blockSuccess = false)
    }

    fun clearReportSuccess() {
        _uiState.value = _uiState.value.copy(reportSuccess = false)
    }

    private fun MessageEntity.toChatItem(
        userDid: String,
        ctx: blue.catbird.mls.MlsContext?,
    ): ChatMessageItem {
        val displayText = decryptedDisplayText(ctx)
        val resolvedSystemType = systemMessageType ?: mlsSystemMessageKeyFromText(displayText)
        val finalText = mlsSystemMessageDisplayText(resolvedSystemType, displayText)
        val parsedPayload = if (resolvedSystemType == null) {
            parseMlsPayload(displayText)
        } else {
            null
        }
        val isOwnMessage = senderDID == userDid || isSent
        val status = when {
            processingState == "failed_terminal" -> MessageDeliveryStatus.FAILED_TERMINAL
            processingState == "failed" || processingState == "failed_retryable" || error != null -> MessageDeliveryStatus.FAILED_RETRYABLE
            !isDelivered && isOwnMessage -> MessageDeliveryStatus.PENDING
            else -> MessageDeliveryStatus.DELIVERED
        }
        return ChatMessageItem(
            id = messageID,
            senderDid = senderDID,
            senderName = senderNames[senderDID],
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

    override fun onCleared() {
        super.onCleared()
        typingIndicatorManager?.clearConversation(conversationId)
    }

    private fun observeReactions() {
        viewModelScope.launch {
            reactionDao.getReactionsForConversation(conversationId).collect { list ->
                if (!ownsScreen()) return@collect
                val grouped = groupReactions(list)
                _uiState.value = _uiState.value.copy(reactions = grouped)
            }
        }
    }

    fun toggleReaction(messageId: String, emoji: String) {
        if (!ownsScreen() || !_uiState.value.canSend) return
        val operation = runCatching { mlsClient.captureAccountOperation(currentOwner) }.getOrNull() ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                operation.run {
                    check(ownsScreen() && _uiState.value.canSend)
                    val reactions = reactionDao.getReactionsForMessageSnapshot(messageId)
                    check()
                    check(ownsScreen() && _uiState.value.canSend)
                    val ownReaction = reactions.find { it.senderDid == owner && it.emoji == emoji }
                    val action = if (ownReaction != null) "remove" else "add"
                    guardFfi("Orchestrator.sendReaction") {
                        orchestrator.sendReaction(conversationId, messageId, emoji, action)
                    }
                    check()
                    // Publish local presentation only after send succeeds. Never compensate
                    // through a dynamically selected account after a suspended operation fails.
                    if (action == "add") {
                        reactionDao.insertReaction(ReactionEntity(messageId = messageId, conversationId = conversationId,
                            senderDid = owner, emoji = emoji, action = action, createdAt = java.util.Date()))
                    } else {
                        reactionDao.deleteReaction(messageId, owner, emoji)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                if (ownsScreen()) _uiState.update { it.copy(error = userFriendlySendError(error)) }
            }
        }
    }

    /**
     * Prefer field-encrypted payload (Task 14) over legacy plaintext column.
     * Returns the same fallback strings as [MessageEntity.displayText] when
     * decrypt is impossible.
     */
    private fun MessageEntity.decryptedDisplayText(ctx: blue.catbird.mls.MlsContext?): String {
        if (plaintextExpired) return "🔒 Message expired (forward secrecy)"
        val encrypted = payloadEncrypted
        if (ctx != null && encrypted != null && encrypted.isNotEmpty()) {
            synchronized(plaintextCache) { plaintextCache[messageID] }?.let { return it }
            try {
                val decoded = guardFfi("MlsContext.decryptMessagePayload") {
                    ctx.decryptMessagePayload(cryptoBindingConversationID ?: conversationID, encrypted)
                }.toString(Charsets.UTF_8)
                synchronized(plaintextCache) { plaintextCache[messageID] = decoded }
                return decoded
            } catch (t: Throwable) {
                // Fall through to legacy plaintext / [Encrypted]
            }
        }
        return plaintext ?: "[Encrypted]"
    }
}

data class EmojiReactionGroup(
    val emoji: String,
    val count: Int,
    val hasReacted: Boolean
)

internal fun groupReactions(list: List<ReactionEntity>): Map<String, List<ReactionEntity>> {
    return list.groupBy { it.messageId }
}

internal fun groupReactionsByEmoji(reactions: List<ReactionEntity>, ownDid: String): List<EmojiReactionGroup> {
    return reactions.groupBy { it.emoji }.map { (emoji, list) ->
        EmojiReactionGroup(
            emoji = emoji,
            count = list.size,
            hasReacted = list.any { it.senderDid == ownDid }
        )
    }
}

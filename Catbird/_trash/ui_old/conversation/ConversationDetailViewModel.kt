package blue.catbird.ui.conversation

import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.domain.model.Message
import blue.catbird.services.mls.DeliveryStatus
import blue.catbird.services.mls.LinkPreview
import blue.catbird.services.mls.LinkPreviewService
import blue.catbird.services.mls.MLSAPIClient
import blue.catbird.services.mls.MLSEventStreamManager
import blue.catbird.petrel.client.MlsChatMessageEvent
import blue.catbird.petrel.client.MlsChatReactionEvent
import blue.catbird.petrel.client.MlsChatTypingEvent
import blue.catbird.petrel.client.MlsChatInfoEvent
import blue.catbird.petrel.client.MlsChatReadEvent
import blue.catbird.services.mls.MLSImageCache
import blue.catbird.services.mls.MLSImageSender
import blue.catbird.services.mls.MLSSyncEngine
import blue.catbird.services.mls.PostEmbed
import blue.catbird.services.mls.OptimisticMessage
import blue.catbird.services.mls.ReactionSummary
import blue.catbird.services.mls.SystemMessageType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import java.util.Date

/**
 * ViewModel for the conversation detail screen
 *
 * Manages conversation state, message loading, sending, and real-time updates via SSE.
 * Uses Hilt for dependency injection and SavedStateHandle for conversation ID.
 *
 * Architecture:
 * - Reactive UI state via StateFlow
 * - Message repository for persistence
 * - MLSEventStreamManager for real-time message delivery
 * - Automatic message decryption and caching
 * - Pagination support for message history
 *
 * @param savedStateHandle Navigation arguments containing conversationId
 * @param messageRepository Repository for message operations
 * @param conversationRepository Repository for conversation operations
 * @param eventStreamManager SSE manager for real-time updates
 */
@HiltViewModel
class ConversationDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val messagingRepository: blue.catbird.data.messaging.MessagingRepository,
    private val profileRepository: blue.catbird.data.repository.ProfileRepository,
    private val eventStreamManager: MLSEventStreamManager,
    private val authRepository: AuthRepository,
    private val imageSender: MLSImageSender,
    private val databaseProvider: blue.catbird.di.DatabaseProvider,
    val imageCache: MLSImageCache,
    private val linkPreviewService: LinkPreviewService,
    private val mlsApiClient: MLSAPIClient,
    private val syncEngine: MLSSyncEngine
) : ViewModel() {

    companion object {
        private const val TAG = "ConversationDetailVM"
        private const val MESSAGES_PAGE_SIZE = 50
        private const val TYPING_START_DEBOUNCE_MS = 3000L  // was 400L
        private const val TYPING_IDLE_TIMEOUT_MS = 3000L
        private const val TYPING_INDICATOR_TIMEOUT_MS = 5000L
        private const val OPTIMISTIC_ECHO_WINDOW_MS = 30_000L
    }

    // Extract conversation ID from navigation arguments
    private val conversationId: String = savedStateHandle.get<String>("conversationId")
        ?: throw IllegalArgumentException("conversationId is required")

    // UI state
    private val _uiState = MutableStateFlow(ConversationDetailUiState(conversationId = conversationId))


    val uiState: StateFlow<ConversationDetailUiState> = _uiState.asStateFlow()

    // Helper to get current DID safely
    private val currentUserDid: String?
        get() = (authRepository.authState.value as? AuthState.Authenticated)?.did
    private var latestConversation: blue.catbird.data.local.db.entity.ConversationEntity? = null

    // Typing indicator tracking
    private val typingUsers = mutableMapOf<String, Job>()
    private var typingStartDebounceJob: Job? = null
    private var typingIdleTimeoutJob: Job? = null
    private var hasActiveTypingIndicator = false
    private var lastTypingSentAt: Long = 0L
    private var messageLoadJob: Job? = null
    private var realtimeSubscribed = false
    private var hasLoadedReadyConversationMessages = false

    // SSE subscription
    private var sseSubscription: Job? = null

    // Link preview cache (messageId -> LinkPreview)
    private val _linkPreviews = MutableStateFlow<Map<String, LinkPreview>>(emptyMap())
    val linkPreviews: StateFlow<Map<String, LinkPreview>> = _linkPreviews.asStateFlow()
    private val linkPreviewFetchedUrls = mutableSetOf<String>()

    // Read receipt debounce
    private var readReceiptJob: Job? = null
    private val READ_RECEIPT_DEBOUNCE_MS = 1000L
    init {
        Log.i(TAG, "ConversationDetailViewModel initialized for conversation: $conversationId")
        _uiState.update { it.copy(currentUserDid = currentUserDid) }
        observeConversation()
        loadMembers()
        subscribeToReactions()
        scheduleReadReceipt()
    }

    // MARK: - Public Actions

    /**
     * Observe conversation metadata so title stays fresh.
     */
    private fun observeConversation() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }

            val did = currentUserDid ?: return@launch
            databaseProvider.getDatabase(did)
                .conversationDao()
                .observeConversation(conversationId)
                .catch { e ->
                    Log.e(TAG, "Failed to observe conversation: ${e.message}", e)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = ErrorState.Generic(e.message ?: "Failed to load conversation")
                        )
                    }
                }
                .collect { conversation ->
                    if (conversation == null) {
                        Log.e(TAG, "Conversation not found: $conversationId")
                        latestConversation = null
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                error = ErrorState.ConversationNotFound
                            )
                        }
                        clearUnavailableConversationState()
                    } else {
                        applyConversationState(conversation)
                    }
                }
        }
    }

    /**
     * Load conversation details on demand.
     */
    fun loadConversation() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true, error = null) }

                val did = currentUserDid ?: return@launch
                val conversation = messagingRepository.getConversation(did, conversationId)

                if (conversation == null) {
                    Log.e(TAG, "Conversation not found: $conversationId")
                    latestConversation = null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = ErrorState.ConversationNotFound
                        )
                    }
                    clearUnavailableConversationState()
                    return@launch
                }

                applyConversationState(conversation)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load conversation: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = ErrorState.Generic(e.message ?: "Failed to load conversation")
                    )
                }
            }
        }
    }

    private fun applyConversationState(
        conversation: blue.catbird.data.local.db.entity.ConversationEntity
    ) {
        latestConversation = conversation
        _uiState.update { current ->
            current.copy(
                conversationTitle = conversation.title ?: "",
                isLoading = false,
                error = when (current.error) {
                    is ErrorState.ConversationNotFound,
                    is ErrorState.LoadMessagesFailed -> null
                    else -> current.error
                }
            )
        }
        Log.d(TAG, "Loaded conversation: ${conversation.title}")
        if (!conversation.isActive) {
            clearUnavailableConversationState()
            return
        }

        if (!hasLoadedReadyConversationMessages) {
            hasLoadedReadyConversationMessages = true
            loadMessages()
        }

        if (!realtimeSubscribed) {
            realtimeSubscribed = true
            viewModelScope.launch {
                val initialCursor = primeRealtimeCursor()
                Log.d(TAG, "Starting realtime subscription for $conversationId with cursor ${initialCursor ?: "nil"}")
                subscribeToRealtimeEvents(initialCursor)
            }
        }
    }

    // Pagination state
    private val messageLimit = MutableStateFlow(MESSAGES_PAGE_SIZE)

    /**
     * Load messages for the conversation using a paged snapshot.
     */
    fun loadMessages() {
        messageLoadJob?.cancel()
        messageLoadJob = viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true, error = null) }
                val did = currentUserDid
                if (did == null) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            error = ErrorState.LoadMessagesFailed("Authentication required")
                        )
                    }
                    return@launch
                }

                val conversation = latestConversation ?: messagingRepository.getConversation(
                    userDID = did,
                    conversationId = conversationId
                )
                latestConversation = conversation

                if (conversation == null) {
                    Log.w(TAG, "Skipping message load until conversation is available: $conversationId")
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            error = ErrorState.ConversationNotFound
                        )
                    }
                    clearUnavailableConversationState()
                    return@launch
                }

                if (!conversation.isActive) {
                    Log.i(TAG, "Skipping message load for inactive conversation $conversationId")
                    hasLoadedReadyConversationMessages = false
                    clearUnavailableConversationState()
                    return@launch
                }

                hasLoadedReadyConversationMessages = true
                val limit = messageLimit.value
                val messages = messagingRepository.getMessagesSnapshot(
                    userDID = did,
                    conversationId = conversationId,
                    limit = limit
                )
                Log.d(TAG, "Loaded ${messages.size} messages (limit=$limit)")
                presentMessages(messages, limit)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load messages flow: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        error = ErrorState.LoadMessagesFailed(
                            e.message ?: "Failed to load messages"
                        )
                    )
                }
            }
        }
    }

    /**
     * Refresh messages without setting isLoading — used for incoming WebSocket messages
     * to avoid resetting the UI (which dismisses the keyboard).
     */
    private suspend fun refreshMessagesQuietly() {
        val did = currentUserDid ?: return
        try {
            val limit = messageLimit.value
            val messages = messagingRepository.getMessagesSnapshot(
                userDID = did,
                conversationId = conversationId,
                limit = limit
            )
            presentMessages(messages, limit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to refresh messages quietly: ${e.message}")
        }
    }

    private fun clearUnavailableConversationState() {
        hasLoadedReadyConversationMessages = false
        messageLoadJob?.cancel()
        messageLoadJob = null
        messageLimit.value = MESSAGES_PAGE_SIZE
        teardownRealtimeSubscription()
        _uiState.update {
            it.copy(
                messageGroups = emptyList(),
                isLoading = false,
                isLoadingMore = false,
                hasMoreMessages = false,
                connectionState = ConnectionState.Disconnected
            )
        }
    }

    private fun teardownRealtimeSubscription() {
        sseSubscription?.cancel()
        sseSubscription = null
        eventStreamManager.stop(conversationId)
        realtimeSubscribed = false
    }

    private suspend fun primeRealtimeCursor(): String? {
        val did = currentUserDid ?: return null
        val database = databaseProvider.getDatabase(did)
        val conversationDao = database.conversationDao()
        val conversation = conversationDao.getConversation(conversationId) ?: return null
        val existingCursor = conversation.lastSyncedSeq.takeIf { it > 0 }?.toString()

        val latestLocalMessages = messagingRepository.getMessagesSnapshot(
            userDID = did,
            conversationId = conversationId,
            limit = 1
        )
        if (latestLocalMessages.isNotEmpty()) {
            return existingCursor
        }

        val (_, serverTailSeq, _) = mlsApiClient.getMessages(
            convoId = conversationId,
            limit = 1,
            sinceSeq = null,
            type = "all"
        )
        val serverTailCursor = serverTailSeq?.takeIf { it > conversation.lastSyncedSeq }?.toLong()
            ?: return existingCursor

        val now = Date()
        conversationDao.updateLastSyncedSeq(conversationId, serverTailCursor, now)
        Log.i(
            TAG,
            "Primed realtime cursor for healthy conversation $conversationId to live tail $serverTailCursor"
        )
        return serverTailCursor.toString()
    }

    /**
     * Load more messages (pagination)
     */
    fun loadMoreMessages() {
        val state = _uiState.value
        if (state.isLoadingMore || !state.hasMoreMessages) {
            return
        }
        
        Log.d(TAG, "Loading more messages (increasing limit)")
        _uiState.update { it.copy(isLoadingMore = true) }
        
        // Increase limit and reload the most recent snapshot
        messageLimit.value += MESSAGES_PAGE_SIZE
        loadMessages()
    }

    private fun presentMessages(messages: List<MessageEntity>, limit: Int) {
        // Reconcile optimistic messages with server-confirmed ones
        reconcileOptimisticMessages(messages)

        // Convert Entity messages to UI models
        val currentMembers = _uiState.value.members
        val messageUiModels = messages.map { message ->
            val text = message.displayText

            val senderName = message.senderDID.take(8) // Simplification
            val isOwn = message.currentUserDID == message.senderDID
            val status = when {
                !message.isSent -> MessageStatus.Sending
                isOwn && message.readByCount > 0 -> MessageStatus.Read
                message.isDelivered -> MessageStatus.Delivered
                else -> MessageStatus.Sent
            }

            val sysType = message.systemMessageType?.let {
                SystemMessageType.fromValue(it)
            }
            val actorName = message.actorDid?.let { did ->
                currentMembers.find { it.did == did }?.effectiveDisplayName ?: did.take(8)
            }
            val targetName = message.targetDid?.let { did ->
                currentMembers.find { it.did == did }?.effectiveDisplayName ?: did.take(8)
            }

            val imageEmbed = blue.catbird.data.messaging.MessagingRepository.parseImageEmbed(message.embedDataJSON)
            val postEmbed = blue.catbird.data.messaging.MessagingRepository.parsePostEmbed(message.embedDataJSON)

            MessageUiModel(
                messageId = message.messageID,
                conversationId = message.conversationID,
                senderDid = message.senderDID,
                senderName = senderName,
                text = text,
                timestamp = message.sentAt,
                status = status,
                isFromCurrentUser = isOwn,
                needsDecryption = !message.hasPlaintext,
                systemMessageType = sysType,
                actorDisplayName = actorName,
                targetDisplayName = targetName,
                imageEmbed = imageEmbed,
                postEmbed = postEmbed,
                readByCount = message.readByCount
            )
        }

        val optimisticUiModels = _uiState.value.optimisticMessages.map { opt ->
            MessageUiModel(
                messageId = opt.localId,
                conversationId = conversationId,
                senderDid = opt.senderDid,
                senderName = "You",
                text = opt.text,
                timestamp = opt.timestamp,
                status = when (opt.status) {
                    DeliveryStatus.SENDING -> MessageStatus.Sending
                    DeliveryStatus.SENT -> MessageStatus.Sent
                    DeliveryStatus.DELIVERED -> MessageStatus.Delivered
                    DeliveryStatus.FAILED -> MessageStatus.Failed
                },
                isFromCurrentUser = true,
                isOptimistic = true,
                optimisticLocalId = opt.localId,
                isErrored = opt.status == DeliveryStatus.FAILED,
                errorMessage = opt.errorMessage,
                imageEmbed = opt.imageEmbed
            )
        }

        val allMessages = messageUiModels + optimisticUiModels
        val messageGroups = allMessages.groupByDate()

        _uiState.update {
            it.copy(
                messageGroups = messageGroups,
                isLoading = false,
                isLoadingMore = false,
                hasMoreMessages = messages.size >= limit
            )
        }

        viewModelScope.launch {
            decryptPendingMessages()
        }
        fetchLinkPreviews(allMessages)
    }

    // MARK: - Image Attachment

    fun onImageSelected(uri: Uri) {
        _uiState.update { it.copy(selectedImageUri = uri) }
    }

    fun clearSelectedImage() {
        _uiState.update { it.copy(selectedImageUri = null) }
    }

    // MARK: - Post Embed

    fun onPostEmbedSelected(post: PostEmbed) {
        _uiState.update { it.copy(selectedPostEmbed = post) }
    }

    fun clearPostEmbed() {
        _uiState.update { it.copy(selectedPostEmbed = null) }
    }

    suspend fun searchPosts(query: String): List<PostEmbed> {
        // Search not available via standard Bluesky API without app.bsky.feed.searchPosts
        // For now return empty; user can paste URLs
        return emptyList()
    }

    suspend fun resolvePostUrl(url: String): PostEmbed? {
        return mlsApiClient.resolvePostUrl(url).getOrNull()
    }

    /**
     * Send a new message, optionally with an image attachment.
     * Creates an optimistic message immediately for instant UI feedback.
     */
    fun sendMessage(text: String) {
        val state = _uiState.value
        if ((text.isBlank() && state.selectedImageUri == null && state.selectedPostEmbed == null) || state.isSending) {
            return
        }

        val did = currentUserDid ?: return

        // Determine the message text early for the optimistic message
        val messageText = text.ifBlank { "[image]" }

        // Create optimistic message immediately
        val optimistic = OptimisticMessage(
            text = messageText,
            senderDid = did,
            status = DeliveryStatus.SENDING
        )

        _uiState.update {
            it.copy(
                optimisticMessages = it.optimisticMessages + optimistic,
                messageInput = "",
                selectedImageUri = null,
                selectedPostEmbed = null,
                isSending = true,
                error = null
            )
        }

        viewModelScope.launch {
            try {
                // If image is selected, upload it first
                val imageUri = state.selectedImageUri
                var imageEmbed: blue.catbird.services.mls.MLSImageEmbed? = null
                if (imageUri != null) {
                    _uiState.update { it.copy(isUploadingImage = true) }
                    val uploadResult = imageSender.processAndUpload(imageUri, conversationId)
                    _uiState.update { it.copy(isUploadingImage = false) }

                    if (uploadResult.isFailure) {
                        val error = uploadResult.exceptionOrNull()
                        Log.e(TAG, "Failed to upload image: ${error?.message}", error)
                        markOptimisticFailed(optimistic.localId, error?.message ?: "Failed to upload image")
                        _uiState.update { it.copy(isSending = false) }
                        return@launch
                    }
                    imageEmbed = uploadResult.getOrNull()
                }

                val postEmbed = state.selectedPostEmbed
                val finalText = if (imageEmbed != null && text.isBlank()) "[image]" else text

                Log.i(
                    TAG,
                    "Sending message [chars=${finalText.length}, image=${imageEmbed != null}, post=${postEmbed != null}]"
                )

                val result = messagingRepository.sendMessage(
                    userDID = did,
                    conversationId = conversationId,
                    text = finalText,
                    imageEmbed = imageEmbed,
                    postEmbed = postEmbed
                )

                if (result.isSuccess) {
                    Log.i(TAG, "Message sent successfully: ${result.getOrNull()}")
                    stopTypingIfNeeded()

                    // Mark optimistic as SENT (will be removed when SSE echo arrives)
                    updateOptimisticStatus(optimistic.localId, DeliveryStatus.SENT)
                    _uiState.update { it.copy(isSending = false) }

                    markAllAsRead()
                    loadMessages()
                } else {
                    val error = result.exceptionOrNull()
                    Log.e(TAG, "Failed to send message: ${error?.message}", error)
                    markOptimisticFailed(optimistic.localId, error?.message ?: "Failed to send message")
                    _uiState.update { it.copy(isSending = false) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send message: ${e.message}", e)
                markOptimisticFailed(optimistic.localId, e.message ?: "Failed to send message")
                _uiState.update { it.copy(isSending = false) }
            }
        }
    }

    /**
     * Retry sending a failed optimistic message.
     */
    fun retryOptimisticMessage(localId: String) {
        val optimistic = _uiState.value.optimisticMessages.find { it.localId == localId } ?: return
        // Remove the failed one and re-send
        _uiState.update {
            it.copy(optimisticMessages = it.optimisticMessages.filter { msg -> msg.localId != localId })
        }
        // Re-send with the original text
        _uiState.update { it.copy(messageInput = optimistic.text) }
        sendMessage(optimistic.text)
    }

    /**
     * Dismiss a failed optimistic message.
     */
    fun dismissFailedMessage(localId: String) {
        _uiState.update {
            it.copy(optimisticMessages = it.optimisticMessages.filter { msg -> msg.localId != localId })
        }
    }

    private fun updateOptimisticStatus(localId: String, status: DeliveryStatus) {
        _uiState.update { state ->
            state.copy(
                optimisticMessages = state.optimisticMessages.map { msg ->
                    if (msg.localId == localId) msg.copy(status = status) else msg
                }
            )
        }
    }

    private fun markOptimisticFailed(localId: String, errorMessage: String) {
        _uiState.update { state ->
            state.copy(
                optimisticMessages = state.optimisticMessages.map { msg ->
                    if (msg.localId == localId) msg.copy(
                        status = DeliveryStatus.FAILED,
                        errorMessage = errorMessage
                    ) else msg
                }
            )
        }
    }

    /**
     * Check if a newly received message matches an optimistic message (SSE echo).
     * If so, remove the optimistic message since the real one is now in the list.
     */
    private fun reconcileOptimisticMessages(messages: List<blue.catbird.data.local.db.entity.MessageEntity>) {
        val optimistics = _uiState.value.optimisticMessages
        if (optimistics.isEmpty()) return

        val now = System.currentTimeMillis()
        val toRemove = mutableSetOf<String>()

        for (opt in optimistics) {
            if (opt.status == DeliveryStatus.FAILED) continue
            val optTime = opt.timestamp.time

            // Match: same sender + similar text within echo window
            val matched = messages.any { msg ->
                msg.senderDID == opt.senderDid &&
                    msg.displayText == opt.text &&
                    kotlin.math.abs(msg.sentAt.time - optTime) < OPTIMISTIC_ECHO_WINDOW_MS
            }
            if (matched) {
                toRemove.add(opt.localId)
            }
        }

        if (toRemove.isNotEmpty()) {
            _uiState.update { state ->
                state.copy(
                    optimisticMessages = state.optimisticMessages.filter { it.localId !in toRemove }
                )
            }
        }
    }

    /**
     * Update message input text
     */
    fun updateMessageInput(text: String) {
        _uiState.update { it.copy(messageInput = text) }

        if (text.isBlank()) {
            typingStartDebounceJob?.cancel()
            typingStartDebounceJob = null
            typingIdleTimeoutJob?.cancel()
            typingIdleTimeoutJob = null
            viewModelScope.launch { stopTypingIfNeeded() }
            return
        }

        scheduleTypingStartIfNeeded()
        scheduleTypingIdleTimeout()
    }

    /**
     * Retry sending a failed message
     */
    fun retryFailedMessage(messageId: String) {
        viewModelScope.launch {
            try {
                val did = currentUserDid
                if (did == null) {
                    Log.e(TAG, "Cannot retry message: not authenticated")
                    return@launch
                }

                Log.i(TAG, "Retrying failed message: $messageId")

                val result = messagingRepository.retryMessage(did, messageId)

                if (result.isSuccess) {
                    Log.i(TAG, "Message retry succeeded: $messageId")
                    loadMessages()
                } else {
                    val error = result.exceptionOrNull()
                    Log.e(TAG, "Failed to retry message: ${error?.message}", error)

                    _uiState.update {
                        it.copy(
                            error = ErrorState.SendMessageFailed(
                                error?.message ?: "Failed to retry message"
                            )
                        )
                    }
                    loadMessages()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to retry message: ${e.message}", e)
            }
        }
    }

    /**
     * Refresh conversation and messages
     */
    fun refresh() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isRefreshing = true) }

                // Sync messages from server
                messagingRepository.syncMessages(conversationId)
                loadMessages()

                _uiState.update { it.copy(isRefreshing = false) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to refresh: ${e.message}", e)
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    /**
     * Manually reconnect the real-time event stream after connection failure.
     */
    fun reconnectEventStream() {
        Log.i(TAG, "Manual reconnect requested for: $conversationId")
        eventStreamManager.reconnect(conversationId, viewModelScope)
    }

    /**
     * Clear error state
     */
    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    /**
     * Fetch link previews for URLs found in messages.
     * Only fetches for the first URL in each message, and only once per URL.
     */
    private fun fetchLinkPreviews(messages: List<MessageUiModel>) {
        for (message in messages) {
            if (message.isSystemMessage || message.text.isBlank()) continue
            val urls = linkPreviewService.extractUrls(message.text)
            val firstUrl = urls.firstOrNull() ?: continue

            if (firstUrl in linkPreviewFetchedUrls) continue
            linkPreviewFetchedUrls.add(firstUrl)

            viewModelScope.launch(Dispatchers.IO) {
                val result = linkPreviewService.fetchPreview(firstUrl)
                result.onSuccess { preview ->
                    if (preview.title != null || preview.description != null) {
                        _linkPreviews.update { map -> map + (message.messageId to preview) }
                    }
                }
            }
        }
    }

    /**
     * Detail: Add members to the conversation
     */
    fun addMembers(dids: List<String>) {
        if (dids.isEmpty() || _uiState.value.isAddingMember) return

        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isAddingMember = true, error = null) }
                Log.i(TAG, "Adding members: $dids")

                val did = currentUserDid ?: return@launch
                
                val result = messagingRepository.addMembers(
                    userDID = did,
                    conversationId = conversationId,
                    memberDIDs = dids
                )

                if (result.isSuccess) {
                    Log.i(TAG, "Members added successfully")
                    // Insert system messages for each added member
                    for (memberDid in dids) {
                        messagingRepository.insertSystemMessage(
                            userDID = did,
                            conversationId = conversationId,
                            systemMessageType = SystemMessageType.MEMBER_JOINED.value,
                            actorDid = did,
                            targetDid = memberDid
                        )
                    }
                    // Refresh conversation to show new members
                    loadConversation()
                    _uiState.update { it.copy(isAddingMember = false) }
                } else {
                    val error = result.exceptionOrNull()
                    Log.e(TAG, "Failed to add members: ${error?.message}", error)
                    _uiState.update {
                        it.copy(
                            isAddingMember = false,
                            error = ErrorState.AddMemberFailed(error?.message ?: "Failed to add members")
                        )
                    }
                }
            } catch (e: Exception) {
                 Log.e(TAG, "Failed to add members: ${e.message}", e)
                 _uiState.update {
                    it.copy(
                        isAddingMember = false,
                        error = ErrorState.AddMemberFailed(e.message ?: "Failed to add members")
                    )
                 }
            }
        }
    }

    // MARK: - Reactions

    fun toggleReaction(messageId: String, emoji: String) {
        viewModelScope.launch {
            val did = currentUserDid ?: return@launch
            val result = messagingRepository.toggleReaction(
                userDID = did,
                conversationId = conversationId,
                messageId = messageId,
                emoji = emoji
            )
            if (result.isFailure) {
                Log.e(TAG, "Failed to toggle reaction: ${result.exceptionOrNull()?.message}")
            }
        }
    }

    private fun subscribeToReactions() {
        viewModelScope.launch {
            val did = currentUserDid ?: return@launch
            messagingRepository.getReactionsForConversation(did, conversationId)
                .catch { e ->
                    Log.e(TAG, "Failed to observe reactions: ${e.message}", e)
                }
                .collect { reactionEntities ->
                    // Group by messageId, then by emoji, aggregate into ReactionSummary
                    val reactionsMap = reactionEntities
                        .groupBy { it.messageId }
                        .mapValues { (_, reactions) ->
                            reactions
                                .groupBy { it.emoji }
                                .map { (emoji, emojiReactions) ->
                                    ReactionSummary(
                                        emoji = emoji,
                                        count = emojiReactions.size,
                                        reactors = emojiReactions.map { it.senderDid },
                                        didCurrentUserReact = emojiReactions.any { it.senderDid == did }
                                    )
                                }
                                .sortedByDescending { it.count }
                        }

                    _uiState.update { it.copy(reactionsMap = reactionsMap) }
                }
        }
    }

    // MARK: - Private Methods

    private fun loadMembers() {
        viewModelScope.launch {
            val did = currentUserDid ?: return@launch
            messagingRepository.getMembersFlow(did, conversationId)
                .collect { entityList ->
                    val domainMembers = entityList.map { entity ->
                         blue.catbird.domain.model.Member(
                            memberID = entity.memberID,
                            conversationID = entity.conversationID,
                            did = entity.did,
                            handle = entity.handle,
                            displayName = entity.displayName,
                            avatarURL = entity.avatar,
                            leafIndex = entity.leafIndex,
                            credentialData = entity.credentialData,
                            signaturePublicKey = entity.signaturePublicKey,
                            role = entity.role,
                            addedAt = entity.addedAt,
                            updatedAt = entity.updatedAt,
                            isActive = entity.isActive,
                            removedAt = entity.removedAt,
                            capabilitiesJSON = entity.capabilitiesJSON
                        )
                    }

                    _uiState.update { it.copy(members = domainMembers) }

                    // Fetch profiles for members with missing info
                    val missingDids = domainMembers
                        .filter { it.displayName.isNullOrEmpty() || it.handle.isNullOrEmpty() }
                        .map { it.did }
                        .distinct()

                    if (missingDids.isNotEmpty()) {
                        launch(kotlinx.coroutines.Dispatchers.IO) {
                            try {
                                profileRepository.fetchProfiles(missingDids)
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to fetch profiles", e)
                            }
                        }
                    }
                }
        }
    }

    /**
     * Subscribe to real-time SSE events for this conversation
     */
    private fun subscribeToRealtimeEvents(initialCursor: String? = null) {
        Log.i(TAG, "Subscribing to real-time events for conversation: $conversationId")

        val handler = MLSEventStreamManager.EventHandler(
            onMessage = { event ->
                handleRealtimeMessage(event)
            },
            onReaction = { event ->
                handleReactionEvent(event)
            },
            onTyping = { event ->
                handleTypingIndicator(event)
            },
            onInfo = { event ->
                handleInfoEvent(event)
            },
            onReadReceipt = { event ->
                handleReadReceiptEvent(event)
            },
            onError = { error ->
                Log.e(TAG, "SSE error: ${error.message}", error)
                _uiState.update {
                    it.copy(connectionState = ConnectionState.Error)
                }
            },
            onReconnected = {
                Log.i(TAG, "SSE reconnected, syncing messages...")
                refresh()
            }
        )

        eventStreamManager.subscribe(
            convoId = conversationId,
            cursor = initialCursor,
            handler = handler,
            scope = viewModelScope
        )

        // Update connection state
        sseSubscription?.cancel()
        sseSubscription = viewModelScope.launch {
            eventStreamManager.connectionState.collect { states ->
                val connectionState = states[conversationId]
                _uiState.update {
                    it.copy(
                        connectionState = when (connectionState) {
                            is MLSEventStreamManager.ConnectionState.Connected -> ConnectionState.Connected
                            is MLSEventStreamManager.ConnectionState.Connecting -> ConnectionState.Connecting
                            is MLSEventStreamManager.ConnectionState.Reconnecting -> ConnectionState.Reconnecting
                            is MLSEventStreamManager.ConnectionState.Error -> ConnectionState.Error
                            is MLSEventStreamManager.ConnectionState.Disconnected,
                            null -> ConnectionState.Disconnected
                        }
                    )
                }
            }
        }
    }

    /**
     * Handle real-time message event from SSE
     */
    private suspend fun handleRealtimeMessage(event: MlsChatMessageEvent) {
        Log.d(TAG, "Received real-time message: ${event.message.id} (epoch: ${event.message.epoch}, seq: ${event.message.seq})")

        // Decrypt directly from WebSocket event — no HTTP re-fetch needed
        val did = currentUserDid ?: return
        try {
            messagingRepository.processIncomingMessage(
                userDID = did,
                conversationId = conversationId,
                messageId = event.message.id,
                ciphertext = event.message.ciphertext.data,
                epoch = event.message.epoch,
                seq = event.message.seq,
                messageType = event.message.messageType
            )
            // Refresh message list WITHOUT setting isLoading (avoids keyboard dismiss)
            refreshMessagesQuietly()
            markAllAsRead()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to process WebSocket message ${event.message.id}: ${e.message}")
            // Fallback: try sync from server
            messagingRepository.syncMessages(conversationId)
            refreshMessagesQuietly()
        }
    }

    /**
     * Handle reaction event from SSE
     */
    private suspend fun handleReactionEvent(event: MlsChatReactionEvent) {
        Log.d(TAG, "Received reaction event: ${event.action} ${event.reaction} on ${event.messageId}")
        val did = currentUserDid ?: return
        messagingRepository.handleReactionEvent(
            userDID = did,
            conversationId = conversationId,
            messageId = event.messageId,
            senderDid = event.did.toString(),
            emoji = event.reaction,
            action = event.action
        )
    }

    /**
     * Handle info event from SSE (system messages)
     */
    private suspend fun handleInfoEvent(event: MlsChatInfoEvent) {
        Log.d(TAG, "Received info event: ${event.info}")
        val did = currentUserDid ?: return
        messagingRepository.insertSystemMessage(
            userDID = did,
            conversationId = conversationId,
            systemMessageType = SystemMessageType.INFO_MESSAGE.value,
            infoText = event.info
        )
    }

    /**
     * Handle read receipt event from SSE
     */
    private suspend fun handleReadReceiptEvent(event: MlsChatReadEvent) {
        Log.d(TAG, "Read receipt from ${event.did} for message ${event.messageId}")
        val did = currentUserDid ?: return
        if (event.messageId != null) {
            databaseProvider.getDatabase(did).messageDao().incrementReadByCount(event.messageId!!)
        }
    }

    /**
     * Schedule a debounced read receipt when conversation is opened
     */
    private fun scheduleReadReceipt() {
        readReceiptJob?.cancel()
        readReceiptJob = viewModelScope.launch {
            delay(READ_RECEIPT_DEBOUNCE_MS)
            sendReadReceiptForLatestMessage()
        }
    }

    /**
     * Send a read receipt for the latest visible message
     */
    private suspend fun sendReadReceiptForLatestMessage() {
        val did = currentUserDid ?: return
        try {
            val latestMessage = databaseProvider.getDatabase(did)
                .messageDao().getLatestMessage(conversationId)
            if (latestMessage != null && latestMessage.senderDID != did) {
                messagingRepository.sendReadReceipt(did, conversationId, latestMessage.messageID)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send read receipt: ${e.message}", e)
        }
    }

    /**
     * Handle typing indicator event from SSE
     */
    private suspend fun handleTypingIndicator(event: MlsChatTypingEvent) {
        val senderDid = event.did.toString()

        val myDid = currentUserDid
        // Don't show typing indicator for current user
        if (senderDid == myDid) {
            return
        }

        if (event.isTyping) {
            // Add/update typing user
            val existingJob = typingUsers[senderDid]
            existingJob?.cancel()

            // Find member name
            val member = _uiState.value.members.find { it.did == senderDid }
            val userName = member?.effectiveDisplayName ?: senderDid.take(8)

            // Set timeout to remove typing indicator
            val timeoutJob = viewModelScope.launch {
                kotlinx.coroutines.delay(TYPING_INDICATOR_TIMEOUT_MS)
                typingUsers.remove(senderDid)
                updateTypingIndicator()
            }

            typingUsers[senderDid] = timeoutJob
        } else {
            // Remove typing user
            typingUsers[senderDid]?.cancel()
            typingUsers.remove(senderDid)
        }

        updateTypingIndicator()
    }

    /**
     * Update typing indicator state based on current typing users
     */
    private fun updateTypingIndicator() {
        val typingUserNames = typingUsers.keys.map { did ->
            _uiState.value.members.find { it.did == did }?.effectiveDisplayName
                ?: did.take(16)
        }

        val indicator = when (typingUserNames.size) {
            0 -> TypingIndicatorState.None
            1 -> TypingIndicatorState.SingleUser(typingUserNames[0])
            else -> TypingIndicatorState.MultipleUsers(typingUserNames)
        }

        _uiState.update { it.copy(typingIndicator = indicator) }
    }

    private fun scheduleTypingStartIfNeeded() {
        if (hasActiveTypingIndicator || typingStartDebounceJob != null) {
            return
        }

        typingStartDebounceJob = viewModelScope.launch {
            delay(TYPING_START_DEBOUNCE_MS)
            typingStartDebounceJob = null

            if (_uiState.value.messageInput.isBlank() || hasActiveTypingIndicator) {
                return@launch
            }

            val result = sendTypingIndicator(isTyping = true)
            if (result.isSuccess) {
                hasActiveTypingIndicator = true
            }
        }
    }

    private fun scheduleTypingIdleTimeout() {
        typingIdleTimeoutJob?.cancel()
        typingIdleTimeoutJob = viewModelScope.launch {
            delay(TYPING_IDLE_TIMEOUT_MS)
            stopTypingIfNeeded()
        }
    }

    private suspend fun stopTypingIfNeeded() {
        typingStartDebounceJob?.cancel()
        typingStartDebounceJob = null
        typingIdleTimeoutJob?.cancel()
        typingIdleTimeoutJob = null

        if (!hasActiveTypingIndicator) {
            return
        }

        hasActiveTypingIndicator = false
        sendTypingIndicator(isTyping = false)
    }

    private suspend fun sendTypingIndicator(isTyping: Boolean): Result<Unit> {
        // Rate limit: at most one typing indicator every 5 seconds
        val now = System.currentTimeMillis()
        if (isTyping && now - lastTypingSentAt < 5000L) {
            return Result.success(Unit) // Silently skip
        }

        val did = currentUserDid ?: run {
            Log.w(TAG, "Skipping typing indicator (not authenticated)")
            return Result.failure(IllegalStateException("Not authenticated"))
        }

        val result = messagingRepository.sendTypingIndicator(
            userDID = did,
            conversationId = conversationId,
            isTyping = isTyping
        )

        if (result.isSuccess) {
            lastTypingSentAt = now
        }

        if (result.isFailure) {
            Log.w(
                TAG,
                "Typing indicator send failed (conversation: $conversationId, isTyping: $isTyping): ${result.exceptionOrNull()?.message}"
            )
        }

        return result
    }

    /**
     * Decrypt pending messages that are missing plaintext
     */
    private suspend fun decryptPendingMessages() {
        try {
            val result = messagingRepository.decryptPendingMessages(conversationId)

            if (result.isSuccess) {
                val count = result.getOrNull() ?: 0
                if (count > 0) {
                    Log.i(TAG, "Decrypted $count messages")
                }
            } else {
                Log.e(TAG, "Failed to decrypt pending messages: ${result.exceptionOrNull()?.message}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt pending messages: ${e.message}", e)
        }
    }

    /**
     * Mark all messages in conversation as read
     */
    private suspend fun markAllAsRead() {
        try {
            val did = currentUserDid ?: return
            messagingRepository.markAllAsRead(did, conversationId)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to mark messages as read: ${e.message}", e)
        }
    }

    override fun onCleared() {
        Log.i(TAG, "ConversationDetailViewModel cleared")

        val did = currentUserDid
        if (hasActiveTypingIndicator && did != null) {
            CoroutineScope(Dispatchers.IO).launch {
                val result = messagingRepository.sendTypingIndicator(
                    userDID = did,
                    conversationId = conversationId,
                    isTyping = false
                )
                if (result.isFailure) {
                    Log.w(
                        TAG,
                        "Failed to send typing stop on clear for $conversationId: ${result.exceptionOrNull()?.message}"
                    )
                }
            }
        }
        hasActiveTypingIndicator = false
        typingStartDebounceJob?.cancel()
        typingIdleTimeoutJob?.cancel()
        readReceiptJob?.cancel()
        messageLoadJob?.cancel()

        // Stop SSE subscription
        teardownRealtimeSubscription()

        // Cancel all typing indicator jobs
        typingUsers.values.forEach { it.cancel() }
        typingUsers.clear()
        super.onCleared()
    }
}

/**
 * Extension function to convert domain Message to UI model
 */
private fun Message.toUiModel(currentUserDid: String, members: List<blue.catbird.domain.model.Member>): MessageUiModel {
    // Find sender name from members
    val sender = members.find { it.did == senderDID }
    val senderName = sender?.effectiveDisplayName ?: senderDID.take(8)

    // Determine message status
    val status = when {
        isErrored -> MessageStatus.Failed
        !isSent -> MessageStatus.Sending
        isDelivered -> MessageStatus.Delivered
        else -> MessageStatus.Sent
    }

    // Parse embeds from stored embed data
    val imageEmbed = blue.catbird.data.messaging.MessagingRepository.parseImageEmbed(embedDataJSON)
    val postEmbed = blue.catbird.data.messaging.MessagingRepository.parsePostEmbed(embedDataJSON)

    return MessageUiModel(
        messageId = messageID,
        conversationId = conversationID,
        senderDid = senderDID,
        senderName = senderName,
        text = displayText,
        timestamp = sentAt,
        status = status,
        isFromCurrentUser = isFromCurrentUser(),
        needsDecryption = needsDecryption,
        isErrored = isErrored,
        errorMessage = error,
        imageEmbed = imageEmbed,
        postEmbed = postEmbed
    )
}

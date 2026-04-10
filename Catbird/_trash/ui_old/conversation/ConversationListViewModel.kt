package blue.catbird.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.services.mls.MLSEventStreamManager
import blue.catbird.services.mls.MLSAPIClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.di.DatabaseProvider
import java.util.Date

/**
 * ViewModel for the conversation list screen
 *
 * Responsibilities:
 * - Load and manage conversation list state
 * - Handle pull-to-refresh and manual refresh
 * - Create new conversations
 * - Delete conversations
 * - Subscribe to real-time updates via SSE
 * - Handle errors and loading states
 *
 * Architecture:
 * - Follows MVVM pattern with unidirectional data flow
 * - Uses StateFlow for reactive UI updates
 * - Injected via Hilt for dependency injection
 * - Manages SSE subscriptions for real-time updates
 *
 * @property conversationRepository Repository for conversation data operations
 * @property messageRepository Repository for message data operations
 * @property eventStreamManager Manager for SSE real-time event subscriptions
 */
@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val messagingRepository: blue.catbird.data.messaging.MessagingRepository,
    private val profileRepository: blue.catbird.data.repository.ProfileRepository,
    private val eventStreamManager: MLSEventStreamManager,
    private val authRepository: AuthRepository,
    private val databaseProvider: DatabaseProvider,
    private val mlsApiClient: MLSAPIClient
) : ViewModel() {

    companion object {
        private const val TAG = "ConversationListVM"
    }

    // MARK: - State

    /**
     * Current UI state for the conversation list
     */
    private val _uiState = MutableStateFlow<ConversationListUiState>(ConversationListUiState.Loading)
    val uiState: StateFlow<ConversationListUiState> = _uiState.asStateFlow()

    /**
     * Exception handler for coroutines
     */
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Timber.e(throwable, "Unhandled exception in ConversationListViewModel")
        handleError(throwable)
    }

    private var loadJob: Job? = null
    private var activeUserDid: String? = null

    // MARK: - Initialization

    init {
        Timber.d("ConversationListViewModel initialized")
        observeAuthState()
    }

    private fun observeAuthState() {
        viewModelScope.launch(exceptionHandler) {
            authRepository.authState.collectLatest { authState ->
                val authenticatedDid = (authState as? AuthState.Authenticated)?.did

                if (authenticatedDid == activeUserDid) {
                    return@collectLatest
                }

                activeUserDid = authenticatedDid

                if (authenticatedDid != null) {
                    loadConversations()
                    refreshConversations()
                } else {
                    loadJob?.cancel()
                    if (_uiState.value !is ConversationListUiState.Success) {
                        _uiState.value = ConversationListUiState.Loading
                    }
                }
            }
        }
    }

    // MARK: - Public Actions

    /**
     * Load conversations for the current user
     *
     * Subscribes to the conversation repository Flow for reactive updates.
     * Any changes to conversations (new messages, reactions, etc.) will
     * automatically update the UI state.
     */
    fun loadConversations() {
        val auth = authRepository.authState.value
        val userDID = (auth as? AuthState.Authenticated)?.did

        if (userDID == null) {
            Timber.d("Skipping conversation load until auth is ready")
            return
        }

        Timber.i("Loading conversations for user: ${userDID.take(20)}...")

        loadJob?.cancel()
        loadJob = viewModelScope.launch(exceptionHandler) {
            // Set loading state
            _uiState.value = ConversationListUiState.Loading

            try {
                // Subscribe to conversation list with reactive updates
                messagingRepository.getConversations(userDID)
                    .catch { error ->
                        Timber.e(error, "Error loading conversations from repository")
                        handleError(error)
                    }
                    .collect { conversations ->
                        Timber.d("Received ${conversations.size} conversations from repository")

                        // Convert domain models to UI models with last message previews
                        val uiModels = conversations.map { item ->
                            val entity = item.conversation
                            val unreadCount = item.unreadCount
                            
                            // Get last message for preview
                            val lastMessage = messagingRepository.getLastMessage(userDID, entity.conversationID)
                            val lastMessageText = lastMessage?.displayText ?: "[Encrypted]"

                            val domainConversation = blue.catbird.domain.model.Conversation(
                                conversationID = entity.conversationID,
                                title = entity.title,
                                avatarURL = entity.avatarURL,
                                lastMessageAt = entity.lastMessageAt ?: java.util.Date(0),
                                unreadCount = unreadCount,
                                members = item.members.map { memberEntity ->
                                    blue.catbird.domain.model.Member(
                                        memberID = memberEntity.memberID,
                                        conversationID = memberEntity.conversationID,
                                        did = memberEntity.did,
                                        handle = memberEntity.handle,
                                        displayName = memberEntity.displayName,
                                        avatarURL = memberEntity.avatar,
                                        leafIndex = memberEntity.leafIndex,
                                        credentialData = memberEntity.credentialData,
                                        signaturePublicKey = memberEntity.signaturePublicKey,
                                        role = memberEntity.role,
                                        addedAt = memberEntity.addedAt,
                                        updatedAt = memberEntity.updatedAt,
                                        isActive = memberEntity.isActive,
                                        removedAt = memberEntity.removedAt,
                                        capabilitiesJSON = memberEntity.capabilitiesJSON
                                    )
                                },
                                currentUserDID = userDID,
                                groupId = entity.groupId,
                                epoch = entity.epoch,
                                createdAt = entity.createdAt,
                                updatedAt = entity.updatedAt,
                                isActive = entity.isActive,
                                needsRejoin = entity.needsRejoin,
                                rejoinRequestedAt = entity.rejoinRequestedAt
                            )


                            ConversationUiModel.fromDomain(
                                conversation = domainConversation,
                                lastMessage = lastMessageText
                            )
                        }.sortedByDescending { it.lastMessageTimestamp }

                        // Fetch profiles for members with missing info
                        val missingProfileDids = uiModels.flatMap { it.members }
                            .filter { it.displayName.isNullOrEmpty() || it.handle.isNullOrEmpty() }
                            .map { it.did }
                            .distinct()
                        
                        if (missingProfileDids.isNotEmpty()) {
                            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO + exceptionHandler) {
                                profileRepository.fetchProfiles(missingProfileDids)
                            }
                        }

                        // Update UI state with success
                        _uiState.value = ConversationListUiState.Success(
                            conversations = uiModels,
                            isRefreshing = false
                        )

                        Timber.d("Updated UI state with ${uiModels.size} conversation UI models")
                    }
            } catch (e: Exception) {
                Timber.e(e, "Failed to load conversations")
                handleError(e)
            }
        }
    }

    /**
     * Refresh conversations (pull-to-refresh)
     *
     * Syncs conversations from the server while maintaining the current UI state.
     * Shows a loading indicator but doesn't replace the entire list.
     */
    fun refreshConversations() {
        val userDID = (authRepository.authState.value as? AuthState.Authenticated)?.did
        if (userDID == null) {
            Timber.d("Skipping refresh until auth is ready")
            return
        }

        Timber.i("Refreshing conversations from server")

        viewModelScope.launch(exceptionHandler) {
            // Update state to show refresh indicator
            val currentState = _uiState.value
            if (currentState is ConversationListUiState.Success) {
                _uiState.value = currentState.copy(isRefreshing = true)
            }

            try {
                messagingRepository.syncAllConversations()
                    .onFailure { throw it }

                // Update state
                if (_uiState.value is ConversationListUiState.Success) {
                    _uiState.value = (_uiState.value as ConversationListUiState.Success)
                        .copy(isRefreshing = false)
                }
            } catch (e: Exception) {
                Timber.e(e, "Exception during conversation refresh")
                 if (_uiState.value is ConversationListUiState.Success) {
                    _uiState.value = (_uiState.value as ConversationListUiState.Success)
                        .copy(isRefreshing = false)
                }
            }
        }
    }

    /**
     * Create a new conversation
     *
     * @param memberDIDs List of member DIDs to include
     * @param title Optional conversation title
     * @return Result with conversation ID on success
     */
    /**
     * Create a new conversation
     *
     * @param memberDIDs List of member DIDs to include
     * @param title Optional conversation title
     */
    fun createConversation(
        memberDIDs: List<String>,
        title: String? = null
    ) {
        Timber.i("Creating conversation with ${memberDIDs.size} members, title: $title")
        
        viewModelScope.launch(exceptionHandler) {
             _uiState.value = ConversationListUiState.Loading // Or some creation state?
             
             // Get actual DID
             val auth = authRepository.authState.value
             val myDid = (auth as? AuthState.Authenticated)?.did
             
             if (myDid == null) {
                 handleError(IllegalStateException("Not authenticated"))
                 return@launch
             }
             
             val result = messagingRepository.createConversation(myDid, memberDIDs, title)
             
             if (result.isSuccess) {
                 Timber.i("Conversation created: ${result.getOrNull()}")
                 loadConversations() // Reload list
             } else {
                 handleError(result.exceptionOrNull() ?: Exception("Failed to create conversation"))
             }
        }
    }

    /**
     * Delete a conversation
     *
     * @param conversationId ID of the conversation to delete
     */
    fun deleteConversation(conversationId: String) {
        Timber.i("Deleting conversation: $conversationId")
        viewModelScope.launch(exceptionHandler) {
             val auth = authRepository.authState.value
             val userDID = (auth as? AuthState.Authenticated)?.did ?: return@launch
             messagingRepository.deleteConversation(userDID, conversationId)
             // List will automatically update because it's observing the DB flow
        }
    }

    /**
     * Retry loading conversations after an error
     */
    fun retryLoad() {
        Timber.i("Retrying conversation load")
        loadConversations()
        refreshConversations()
    }

    // MARK: - Real-time Updates

    /**
     * Subscribe to SSE events for a specific conversation
     *
     * This enables real-time updates for messages, reactions, typing indicators, etc.
     * The repository Flow will automatically update the UI when new data arrives.
     *
     * @param conversationId ID of the conversation to subscribe to
     */
    private fun subscribeToConversationEvents(conversationId: String) {
        Timber.d("Subscribing to events for conversation: $conversationId")

        val handler = MLSEventStreamManager.EventHandler(
            onMessage = { messageEvent ->
                Timber.d("Received message event for conversation: $conversationId")
                // The repository Flow will handle the update
                // We just log here for debugging
            },
            onReaction = { reactionEvent ->
                Timber.d("Received reaction event for conversation: $conversationId")
            },
            onTyping = { typingEvent ->
                Timber.d("Received typing event for conversation: $conversationId")
                // TODO: Update typing indicators in UI
            },
            onInfo = { infoEvent ->
                Timber.d("Received info event for conversation: $conversationId - ${infoEvent.info}")
            },
            onError = { error ->
                Timber.e(error, "SSE error for conversation: $conversationId")
            },
            onReconnected = {
                Timber.i("SSE reconnected for conversation: $conversationId - triggering catchup")
                // Refresh conversation to catch up on missed events
                refreshConversations()
            }
        )

        viewModelScope.launch(exceptionHandler) {
            val userDid = activeUserDid ?: return@launch
            val initialCursor = primeRealtimeCursor(userDid, conversationId)
            Timber.d("Starting list SSE for $conversationId with cursor ${initialCursor ?: "nil"}")
            eventStreamManager.subscribe(
                convoId = conversationId,
                cursor = initialCursor,
                handler = handler,
                scope = viewModelScope
            )
        }
    }

    /**
     * Subscribe to SSE events for all active conversations
     */
    private fun subscribeToAllConversations() {
        Timber.d("Subscribing to events for all active conversations")

        val currentState = _uiState.value
        if (currentState is ConversationListUiState.Success) {
            currentState.conversations.forEach { conversation ->
                if (conversation.isActive) {
                    subscribeToConversationEvents(conversation.conversationId)
                }
            }
        }
    }

    private suspend fun primeRealtimeCursor(userDid: String, conversationId: String): String? {
        val database = databaseProvider.getDatabase(userDid)
        val conversationDao = database.conversationDao()
        val conversation = conversationDao.getConversation(conversationId) ?: return null
        val existingCursor = conversation.lastSyncedSeq.takeIf { it > 0 }?.toString()

        val latestLocalMessages = messagingRepository.getMessagesSnapshot(
            userDID = userDid,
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
        val serverTailCursor = serverTailSeq?.toLong()?.takeIf { it > conversation.lastSyncedSeq }
            ?: return existingCursor

        conversationDao.updateLastSyncedSeq(conversationId, serverTailCursor, Date())
        Timber.i("Primed list realtime cursor for $conversationId to live tail $serverTailCursor")
        return serverTailCursor.toString()
    }

    // MARK: - Error Handling

    /**
     * Handle errors and update UI state
     *
     * @param throwable The error that occurred
     */
    private fun handleError(throwable: Throwable) {
        Timber.e(throwable, "Handling error in ConversationListViewModel")

        val errorMessage = when (throwable) {
            is java.net.UnknownHostException -> "No internet connection. Please check your network."
            is java.net.SocketTimeoutException -> "Request timed out. Please try again."
            is javax.net.ssl.SSLException -> "Secure connection failed. Please check your network."
            else -> throwable.message ?: "An unknown error occurred"
        }

        _uiState.value = ConversationListUiState.Error(
            message = errorMessage,
            canRetry = true,
            throwable = throwable
        )
    }

    // MARK: - Cleanup

    override fun onCleared() {
        super.onCleared()
        loadJob?.cancel()
        Timber.d("ConversationListViewModel cleared - stopping all SSE subscriptions")
        eventStreamManager.stopAll()
    }
}

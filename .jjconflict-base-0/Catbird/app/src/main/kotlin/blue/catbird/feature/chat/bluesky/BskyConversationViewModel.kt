package blue.catbird.feature.chat.bluesky

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

data class BskyConversationUiState(
    val conversationName: String = "",
    val messages: List<BlueskyMessage> = emptyList(),
    val failedMessageIds: Set<String> = emptySet(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val isGroup: Boolean = false,
    val memberCount: Int = 0,
    val conversationId: String = "",
    val isMuted: Boolean = false,
    val didLeave: Boolean = false,
    val hasMore: Boolean = false,
    val members: List<BlueskyProfile> = emptyList(),
    /** The message the composer is currently replying to, or `null`. */
    val replyTarget: BlueskyMessage? = null,
)

@HiltViewModel
class BskyConversationViewModel @Inject constructor(
    private val repository: BlueskyConversationRepository,
    private val atProtoClient: ATProtoClient,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val convoId: String = savedStateHandle.get<String>("convoId")
        ?: throw IllegalArgumentException("convoId is required")

    private val _uiState = MutableStateFlow(BskyConversationUiState(conversationId = convoId))
    val uiState: StateFlow<BskyConversationUiState> = _uiState.asStateFlow()

    private var cursor: String? = null
    private var pollingJob: Job? = null

    init {
        loadInitialData()
    }

    fun loadInitialData() {
        _uiState.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val myDid = atProtoClient.getDid().orEmpty()
                val convoResult = repository.getConversation(convoId)
                val messagesResult = repository.getMessages(convoId, cursor = null)

                if (convoResult.isSuccess && messagesResult.isSuccess) {
                    val convo = convoResult.getOrThrow()
                    val page = messagesResult.getOrThrow()
                    cursor = page.cursor

                    // Repository returns reverse-chronological (newest first).
                    // We reverse them to keep chronological order internally.
                    val chronologicalMessages = page.messages.reversed()

                    _uiState.update {
                        it.copy(
                            conversationName = convo.displayName(myDid),
                            messages = chronologicalMessages,
                            isMuted = convo.muted,
                            members = convo.members,
                            isGroup = convo.members.size > 2,
                            memberCount = convo.members.size,
                            hasMore = page.hasMore,
                            isLoading = false,
                            error = null,
                        )
                    }
                } else {
                    val convoError = convoResult.exceptionOrNull()?.message
                    val msgError = messagesResult.exceptionOrNull()?.message
                    val combinedError = convoError ?: msgError ?: "Failed to load conversation"
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = combinedError,
                        )
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Error loading initial conversation data")
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = e.message ?: "Failed to load conversation",
                    )
                }
            }
        }
    }

    fun loadMore() {
        val currentState = _uiState.value
        if (currentState.isLoadingMore || !currentState.hasMore || cursor == null) return

        _uiState.update { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            repository.getMessages(convoId, cursor).fold(
                onSuccess = { page ->
                    cursor = page.cursor
                    // Prepend older messages to the chronological list
                    val olderMessagesChronological = page.messages.reversed()
                    _uiState.update { state ->
                        state.copy(
                            messages = olderMessagesChronological + state.messages,
                            hasMore = page.hasMore,
                            isLoadingMore = false,
                        )
                    }
                },
                onFailure = { throwable ->
                    Timber.e(throwable, "Failed to load more messages")
                    _uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            error = throwable.message ?: "Failed to load more messages",
                        )
                    }
                }
            )
        }
    }

    /** Sets the message the composer should reply to (from a long-press action). */
    fun setReplyTarget(message: BlueskyMessage) {
        if (message.isDeleted || message.isPending) return
        _uiState.update { it.copy(replyTarget = message) }
    }

    /** Clears any active reply target. */
    fun clearReplyTarget() {
        _uiState.update { it.copy(replyTarget = null) }
    }

    fun sendMessage(text: String) {
        if (text.isBlank()) return

        val target = _uiState.value.replyTarget
        val replyToId = target?.id
        val tempId = "pending_${System.currentTimeMillis()}"
        val myDid = atProtoClient.getDid().orEmpty()
        val pendingMessage = BlueskyMessage(
            id = tempId,
            rev = "",
            senderDid = myDid,
            text = text,
            sentAt = java.util.Date(),
            isFromMe = true,
            isPending = true,
            repliedTo = target?.let {
                BlueskyRepliedTo(
                    id = it.id,
                    senderDid = it.senderDid,
                    textPreview = it.text,
                )
            },
        )

        // Optimistically append pending message and clear the reply target.
        _uiState.update { state ->
            state.copy(
                messages = state.messages + pendingMessage,
                replyTarget = null,
                error = null,
            )
        }

        performSendMessage(tempId, text, replyToId)
    }

    private fun performSendMessage(tempId: String, text: String, replyToId: String?) {
        viewModelScope.launch {
            repository.sendMessage(convoId, text, replyToId).fold(
                onSuccess = { realMessage ->
                    _uiState.update { state ->
                        val updatedMessages = state.messages.map { msg ->
                            if (msg.id == tempId) realMessage else msg
                        }
                        state.copy(
                            messages = updatedMessages,
                            failedMessageIds = state.failedMessageIds - tempId,
                        )
                    }
                },
                onFailure = { throwable ->
                    Timber.e(throwable, "Failed to send message")
                    _uiState.update { state ->
                        state.copy(
                            failedMessageIds = state.failedMessageIds + tempId,
                            error = throwable.message ?: "Failed to send message",
                        )
                    }
                }
            )
        }
    }

    fun retrySendMessage(tempId: String) {
        val pendingMsg = _uiState.value.messages.firstOrNull { it.id == tempId }
        if (pendingMsg == null || !pendingMsg.isPending) return

        // Clear failure state for this ID
        _uiState.update { state ->
            state.copy(
                failedMessageIds = state.failedMessageIds - tempId,
                error = null,
            )
        }

        performSendMessage(tempId, pendingMsg.text, pendingMsg.repliedTo?.id?.takeIf { it.isNotEmpty() })
    }

    fun toggleMute() {
        val currentMuted = _uiState.value.isMuted
        viewModelScope.launch {
            val result = if (currentMuted) {
                repository.unmuteConversation(convoId)
            } else {
                repository.muteConversation(convoId)
            }

            result.fold(
                onSuccess = {
                    _uiState.update { it.copy(isMuted = !currentMuted) }
                },
                onFailure = { throwable ->
                    Timber.e(throwable, "Failed to toggle mute state")
                    _uiState.update {
                        it.copy(error = throwable.message ?: "Failed to toggle mute state")
                    }
                }
            )
        }
    }

    fun leaveConversation() {
        viewModelScope.launch {
            repository.leaveConversation(convoId).fold(
                onSuccess = {
                    _uiState.update { it.copy(didLeave = true) }
                },
                onFailure = { throwable ->
                    Timber.e(throwable, "Failed to leave conversation")
                    _uiState.update {
                        it.copy(error = throwable.message ?: "Failed to leave conversation")
                    }
                }
            )
        }
    }

    fun startPolling() {
        if (pollingJob != null) return
        pollingJob = viewModelScope.launch {
            while (isActive) {
                delay(10_000)
                pollMessages()
            }
        }
    }

    fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    private suspend fun pollMessages() {
        repository.getMessages(convoId, cursor = null).fold(
            onSuccess = { page ->
                val polledReversed = page.messages.reversed()
                _uiState.update { state ->
                    val nonPending = state.messages.filter { !it.isPending }
                    val pending = state.messages.filter { it.isPending }
                    
                    val newMessages = polledReversed.filter { polled ->
                        nonPending.none { it.id == polled.id }
                    }

                    state.copy(
                        messages = nonPending + newMessages + pending,
                    )
                }
            },
            onFailure = { throwable ->
                Timber.w(throwable, "Failed to poll new messages")
            }
        )
    }

    override fun onCleared() {
        super.onCleared()
        stopPolling()
    }
}

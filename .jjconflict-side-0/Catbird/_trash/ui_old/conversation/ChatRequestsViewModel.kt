package blue.catbird.ui.conversation

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.data.messaging.PendingChatRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Date
import javax.inject.Inject

private const val CHAT_REQUEST_ACTIONS_UNAVAILABLE_MESSAGE =
    "Accept and decline stay disabled because the server does not expose chat-request actions yet."

data class ChatRequestUiModel(
    val requestId: String,
    val senderDid: String,
    val requestTypeLabel: String,
    val groupId: String?,
    val heldMessageCount: Long,
    val createdAt: Date,
    val expiresAt: Date
)

data class ChatRequestsUiState(
    val requests: List<ChatRequestUiModel> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val actionsSupported: Boolean = false,
    val actionUnavailableMessage: String = CHAT_REQUEST_ACTIONS_UNAVAILABLE_MESSAGE
)

@HiltViewModel
class ChatRequestsViewModel @Inject constructor(
    private val messagingRepository: MessagingRepository,
    private val authRepository: AuthRepository
) : ViewModel() {

    companion object {
        private const val TAG = "ChatRequestsVM"
    }

    private val currentUserDid: String?
        get() = (authRepository.authState.value as? AuthState.Authenticated)?.did

    private val _uiState = MutableStateFlow(ChatRequestsUiState())
    val uiState: StateFlow<ChatRequestsUiState> = _uiState.asStateFlow()

    init {
        loadRequests(showLoading = true)
    }

    fun refresh() {
        val hasRequests = _uiState.value.requests.isNotEmpty()
        loadRequests(showLoading = !hasRequests, isRefresh = hasRequests)
    }

    fun acceptRequest(requestId: String) {
        reportUnsupportedAction("accept", requestId)
    }

    fun declineRequest(requestId: String) {
        reportUnsupportedAction("decline", requestId)
    }

    private fun loadRequests(
        showLoading: Boolean,
        isRefresh: Boolean = false
    ) {
        val userDid = currentUserDid
        if (userDid == null) {
            Log.w(TAG, "Cannot load chat requests: user not authenticated")
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = "User not authenticated"
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = showLoading,
                    isRefreshing = isRefresh,
                    error = null
                )
            }

            Log.i(TAG, "Loading pending chat requests for ${userDid.take(24)}")

            messagingRepository.getPendingChatRequests()
                .onSuccess { page ->
                    Log.i(TAG, "Loaded ${page.requests.size} pending chat requests")
                    _uiState.update {
                        it.copy(
                            requests = page.requests.map(::toUiModel),
                            isLoading = false,
                            isRefreshing = false,
                            error = null
                        )
                    }
                }
                .onFailure { error ->
                    Log.e(TAG, "Failed to load chat requests", error)
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = error.message ?: "Failed to load chat requests"
                        )
                    }
                }
        }
    }

    private fun reportUnsupportedAction(
        action: String,
        requestId: String
    ) {
        Log.w(TAG, "Cannot $action chat request $requestId: server action is unavailable")
        _uiState.update { it.copy(error = CHAT_REQUEST_ACTIONS_UNAVAILABLE_MESSAGE) }
    }

    private fun toUiModel(request: PendingChatRequest): ChatRequestUiModel {
        return ChatRequestUiModel(
            requestId = request.requestId,
            senderDid = request.senderDid,
            requestTypeLabel = if (request.isGroupInvite) {
                "Group invite"
            } else {
                "Direct chat request"
            },
            groupId = request.groupId,
            heldMessageCount = request.messageCount,
            createdAt = request.createdAt,
            expiresAt = request.expiresAt
        )
    }
}

package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.model.ConversationWithUnreadCount
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import timber.log.Timber

data class ConversationListUiState(
    val conversations: List<UnifiedConversation> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val unifiedChatRepository: UnifiedChatRepository,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val sessionManager: SessionManager,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val applicationScope: CoroutineScope,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConversationListUiState())
    val uiState: StateFlow<ConversationListUiState> = _uiState

    init {
        observeConversations()
        refresh()
    }

    private fun observeConversations() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            unifiedChatRepository.conversations(userDid).collect { unifiedList ->
                _uiState.value = ConversationListUiState(
                    conversations = unifiedList,
                    isLoading = false,
                )
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            try {
                // Refresh Bluesky DMs
                val blueskyResult = unifiedChatRepository.refreshBluesky()
                if (blueskyResult.isFailure) {
                    _uiState.value = _uiState.value.copy(
                        error = blueskyResult.exceptionOrNull()?.message ?: "Failed to refresh Bluesky DMs"
                    )
                }

                // Refresh MLS conversations
                if (mlsClient.isInitialized) {
                    kotlinx.coroutines.withContext(ioDispatcher) {
                        guardFfi("CatbirdClientBridge.sync") {
                            mlsClient.getClientBridge().sync(false)
                        }
                    }
                }
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                Timber.e(e, "Refresh failed")
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to refresh chats",
                )
            } finally {
                _uiState.value = _uiState.value.copy(isLoading = false)
            }
        }
    }

    /**
     * Leave (or "delete") a conversation. iOS calls the same path for 1:1 and groups —
     * a 1:1 is a 2-member MLS group, so the FFI call is identical. Local removal happens
     * via the orchestrator's storage callbacks once the server-side commit lands.
     */
    fun leaveConversation(conversationId: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                val bridge = mlsClient.getClientBridge()
                guardFfi("CatbirdClientBridge.leaveConversation") {
                    bridge.leaveConversation(conversationId)
                }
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

    /**
     * Set or clear the local mute window. Mute is local-only on both iOS and Android
     * (server has no per-user mute concept).
     *
     * Dispatched on [applicationScope] so the write survives the bottom sheet's
     * synchronous dismiss + a screen pop or process backgrounding mid-write.
     *
     * @param mutedUntil resolved epoch-ms timestamp, or null to unmute.
     */
    fun setMuted(conversationId: String, mutedUntil: Long?) {
        applicationScope.launch(ioDispatcher) {
            try {
                conversationDao.updateMutedUntil(conversationId, mutedUntil)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to update mute state",
                )
            }
        }
    }

    fun markAllRead(conversationId: String) {
        applicationScope.launch(ioDispatcher) {
            try {
                messageDao.markAllAsRead(conversationId)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to mark as read",
                )
            }
        }
    }
}

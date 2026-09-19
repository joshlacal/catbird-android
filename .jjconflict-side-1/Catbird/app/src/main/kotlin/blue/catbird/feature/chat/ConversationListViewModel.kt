package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.mls.MLSClient
import blue.catbird.mls.DirectRequestRepository
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.data.local.db.entity.DirectRequestDraftEntity
import blue.catbird.mls.MLSSyncEngine
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class ConversationListUiState(
    val conversations: List<UnifiedConversation> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val requestCount: Int = 0,
    val requestAvatars: List<String?> = emptyList(),
    val encryptedRequests: List<DirectRequestEntity> = emptyList(),
    val requestDrafts: List<DirectRequestDraftEntity> = emptyList(),
)

@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val unifiedChatRepository: UnifiedChatRepository,
    private val blueskyConversationRepository: BlueskyConversationRepository,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val sessionManager: SessionManager,
    private val unreadCountsHolder: UnreadCountsHolder,
    private val chatEventBus: ChatEventBus,
    private val mlsClient: MLSClient,
    private val mlsSyncEngine: MLSSyncEngine,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val applicationScope: CoroutineScope,
    private val directRequests: DirectRequestRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConversationListUiState())
    val uiState: StateFlow<ConversationListUiState> = _uiState

    private var pollHandle: AutoCloseable? = null

    init {
        observeConversations()
        observeRequests()
        observeEncryptedRequests()
        refresh()
    }

    private fun observeEncryptedRequests() {
        viewModelScope.launch(ioDispatcher) {
            directRequests.observeDrafts().collect { drafts ->
                _uiState.update { it.copy(requestDrafts = drafts) }
            }
        }
        viewModelScope.launch(ioDispatcher) {
            directRequests.observeRequests().collect { requests ->
                _uiState.update { it.copy(encryptedRequests = requests.filter { request ->
                    request.consent == "INCOMING_PENDING" || request.consent == "OUTGOING_PENDING"
                }) }
            }
        }
    }

    fun onResume() {
        pollHandle?.close()
        pollHandle = chatEventBus.requestPollInterval(ChatEventBus.LIST_SCREEN_POLL_MS)
    }

    fun onPause() {
        pollHandle?.close()
        pollHandle = null
    }

    private fun observeConversations() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            unifiedChatRepository.conversations(userDid).collect { unifiedList ->
                _uiState.update {
                    it.copy(
                        conversations = unifiedList,
                        isLoading = false,
                    )
                }
            }
        }
    }

    private fun observeRequests() {
        viewModelScope.launch {
            unreadCountsHolder.counts.collect { counts ->
                _uiState.update { it.copy(requestCount = counts.requests) }
                if (counts.requests > 0) {
                    loadRequestAvatars()
                } else {
                    _uiState.update { it.copy(requestAvatars = emptyList()) }
                }
            }
        }
    }

    private fun loadRequestAvatars() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            blueskyConversationRepository.listConvoRequests(cursor = null).onSuccess { page ->
                val avatars = page.conversations.take(3).flatMap { it.otherAvatars(userDid) }
                _uiState.update { it.copy(requestAvatars = avatars) }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, error = null) }
            try {
                val blueskyResult = unifiedChatRepository.refreshBluesky(fullPagination = true)
                unreadCountsHolder.refresh()
                if (blueskyResult.isFailure) {
                    _uiState.update {
                        it.copy(
                            error = blueskyResult.exceptionOrNull()?.message
                                ?: "Failed to refresh Bluesky DMs"
                        )
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Bluesky refresh failed")
                _uiState.update { it.copy(error = e.message ?: "Failed to refresh chats") }
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
        triggerMlsSync()
    }

    private fun triggerMlsSync() {
        if (!mlsClient.isInitialized) return
        viewModelScope.launch(ioDispatcher) {
            try {
                mlsSyncEngine.syncWithServer(fullSync = false)
                directRequests.hydrate()
            } catch (e: MlsFfiPanicException) {
                _uiState.update { it.copy(error = "Secure messaging engine error") }
            } catch (e: Exception) {
                Timber.e(e, "MLS sync failed")
            }
        }
    }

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

    // Bluesky conversation operations
    fun markBlueskyRead(convoId: String) {
        viewModelScope.launch {
            unifiedChatRepository.setConvoRead(convoId)
        }
    }

    fun setBlueskyMuted(convoId: String, muted: Boolean) {
        viewModelScope.launch {
            unifiedChatRepository.setBlueskyMuted(convoId, muted)
        }
    }

    fun leaveBlueskyConvo(convoId: String) {
        viewModelScope.launch {
            unifiedChatRepository.leaveBlueskyConvo(convoId)
        }
    }

    override fun onCleared() {
        super.onCleared()
        pollHandle?.close()
    }
}

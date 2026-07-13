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
import javax.inject.Inject
import timber.log.Timber

data class ConversationListUiState(
    /**
     * `true` only until the Room cache has produced its first emission. Gates
     * the initial full-screen empty state — NOT the network/FFI sync, which
     * runs in the background so cached rows paint instantly.
     */
    val conversations: List<UnifiedConversation> = emptyList(),
    val isLoading: Boolean = true,
    /** Subtle pull-to-refresh indicator; reflects an in-flight background refresh. */
    val isRefreshing: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val unifiedChatRepository: UnifiedChatRepository,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val sessionManager: SessionManager,
    private val mlsClient: MLSClient,
    private val mlsSyncEngine: MLSSyncEngine,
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
            // copy() so a concurrent refresh()'s error / isRefreshing writes are
            // not clobbered by list emissions (and vice versa).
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

    /**
     * Background refresh. Does NOT gate [ConversationListUiState.isLoading] —
     * cached rows are already on screen. The Bluesky network refresh drives the
     * subtle pull-to-refresh indicator; the MLS FFI sync runs independently
     * through [MLSSyncEngine] (mutex-guarded, so it never duplicates a
     * concurrent sync) and never blocks the UI.
     */
    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, error = null) }
            try {
                val blueskyResult = unifiedChatRepository.refreshBluesky()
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
                // Mutex-guarded: coalesces with the periodic MLSSyncEngine loop
                // instead of bypassing it with a raw bridge.sync(false).
                mlsSyncEngine.syncWithServer(fullSync = false)
            } catch (e: MlsFfiPanicException) {
                _uiState.update { it.copy(error = "Secure messaging engine error") }
            } catch (e: Exception) {
                Timber.e(e, "MLS sync failed")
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

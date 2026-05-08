package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.model.ConversationWithUnreadCount
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MLSClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ConversationListItem(
    val conversationId: String,
    val title: String,
    val avatarUrl: String?,
    val lastMessagePreview: String?,
    val lastMessageAt: String?,
    val unreadCount: Int,
    val isActive: Boolean,
    val needsRejoin: Boolean,
    val isGroup: Boolean,
    val memberCount: Int,
    val mutedUntil: Long?,
)

data class ConversationListUiState(
    val conversations: List<ConversationListItem> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ConversationListViewModel @Inject constructor(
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
    }

    private fun observeConversations() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            conversationDao.getConversationsWithDetails(userDid).collect { details ->
                _uiState.value = ConversationListUiState(
                    conversations = details
                        .filter { it.conversation.isActive }
                        .sortedByDescending {
                            it.conversation.lastMessageAt?.time ?: it.conversation.createdAt.time
                        }
                        .map { it.toListItem() },
                    isLoading = false,
                )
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
                bridge.leaveConversation(conversationId)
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
     * @param mutedUntil resolved epoch-ms timestamp, or null to unmute. Use
     *   [MUTE_UNTIL_FOREVER] for indefinite.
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

    private fun ConversationWithUnreadCount.toListItem() = ConversationListItem(
        conversationId = conversation.conversationID,
        title = conversation.title ?: "Conversation",
        avatarUrl = conversation.avatarURL,
        lastMessagePreview = lastMessagePreview,
        lastMessageAt = conversation.lastMessageAt?.let { formatTimestamp(it.time) },
        unreadCount = unreadCount,
        isActive = conversation.isActive,
        needsRejoin = conversation.needsRejoin,
        isGroup = members.size > 2,
        memberCount = members.size,
        mutedUntil = conversation.mutedUntil,
    )

    private fun formatTimestamp(epochMs: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - epochMs
        return when {
            diff < 60_000 -> "now"
            diff < 3_600_000 -> "${diff / 60_000}m"
            diff < 86_400_000 -> "${diff / 3_600_000}h"
            diff < 604_800_000 -> "${diff / 86_400_000}d"
            else -> {
                val date = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
                date.format(java.util.Date(epochMs))
            }
        }
    }
}

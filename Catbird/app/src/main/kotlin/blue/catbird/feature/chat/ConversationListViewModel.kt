package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.entity.ConversationEntity
import dagger.hilt.android.lifecycle.HiltViewModel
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
    val isActive: Boolean,
    val needsRejoin: Boolean,
)

data class ConversationListUiState(
    val conversations: List<ConversationListItem> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val conversationDao: ConversationDao,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConversationListUiState())
    val uiState: StateFlow<ConversationListUiState> = _uiState

    init {
        observeConversations()
    }

    private fun observeConversations() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            conversationDao.getAllConversations(userDid).collect { entities ->
                _uiState.value = ConversationListUiState(
                    conversations = entities
                        .filter { it.isActive }
                        .sortedByDescending { it.lastMessageAt?.time ?: it.createdAt.time }
                        .map { it.toListItem() },
                    isLoading = false,
                )
            }
        }
    }

    private fun ConversationEntity.toListItem() = ConversationListItem(
        conversationId = conversationID,
        title = title ?: "Conversation",
        avatarUrl = avatarURL,
        lastMessagePreview = null, // TODO: join with latest message from MessageDao
        lastMessageAt = lastMessageAt?.let { formatTimestamp(it.time) },
        isActive = isActive,
        needsRejoin = needsRejoin,
    )

    private fun formatTimestamp(epochMs: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - epochMs
        return when {
            diff < 60_000 -> "now"
            diff < 3_600_000 -> "${diff / 60_000}m"
            diff < 86_400_000 -> "${diff / 3_600_000}h"
            else -> "${diff / 86_400_000}d"
        }
    }
}

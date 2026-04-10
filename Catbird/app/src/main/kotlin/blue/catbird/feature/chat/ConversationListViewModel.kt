package blue.catbird.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.model.ConversationWithUnreadCount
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
    val unreadCount: Int,
    val isActive: Boolean,
    val needsRejoin: Boolean,
    val isGroup: Boolean,
    val memberCount: Int,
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

    private fun ConversationWithUnreadCount.toListItem() = ConversationListItem(
        conversationId = conversation.conversationID,
        title = conversation.title ?: "Conversation",
        avatarUrl = conversation.avatarURL,
        lastMessagePreview = null, // TODO: join with latest message from MessageDao
        lastMessageAt = conversation.lastMessageAt?.let { formatTimestamp(it.time) },
        unreadCount = unreadCount,
        isActive = conversation.isActive,
        needsRejoin = conversation.needsRejoin,
        isGroup = members.size > 2,
        memberCount = members.size,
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

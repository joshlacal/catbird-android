package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MLSMessageProcessor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ChatMessageItem(
    val id: String,
    val senderDid: String,
    val senderName: String? = null,
    val text: String,
    val timestamp: Long,
    val isOwn: Boolean,
    val isDelivered: Boolean,
    val isSystem: Boolean = false,
)

data class ConversationDetailUiState(
    val conversationName: String = "",
    val messages: List<ChatMessageItem> = emptyList(),
    val isLoading: Boolean = true,
    val isSending: Boolean = false,
    val error: String? = null,
    val isGroup: Boolean = false,
    val memberCount: Int = 0,
    val conversationId: String = "",
)

@HiltViewModel
class ConversationDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val messageDao: MessageDao,
    private val conversationDao: ConversationDao,
    private val memberDao: MemberDao,
    private val sessionManager: SessionManager,
    private val messageProcessor: MLSMessageProcessor,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val conversationId: String = savedStateHandle["conversationId"] ?: ""

    private val _uiState = MutableStateFlow(ConversationDetailUiState(conversationId = conversationId))
    val uiState: StateFlow<ConversationDetailUiState> = _uiState

    // Cache sender DID -> display name
    private val senderNames = mutableMapOf<String, String>()

    init {
        loadConversationInfo()
        observeMessages()
    }

    private fun observeMessages() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            messageDao.getMessages(conversationId).collect { entities ->
                _uiState.value = _uiState.value.copy(
                    messages = entities.map { it.toChatItem(userDid) },
                    isLoading = false,
                )
            }
        }
    }

    private fun loadConversationInfo() {
        viewModelScope.launch {
            conversationDao.getConversation(conversationId)?.let { convo ->
                val memberCount = memberDao.getActiveMemberCount(conversationId)
                val isGroup = memberCount > 2

                // Pre-load sender names for group chats
                if (isGroup) {
                    val members = memberDao.getActiveMembersList(conversationId)
                    members.forEach { member ->
                        val name = member.displayName ?: member.handle ?: member.did
                        senderNames[member.did] = name
                    }
                }

                _uiState.value = _uiState.value.copy(
                    conversationName = convo.title ?: "Conversation",
                    isGroup = isGroup,
                    memberCount = memberCount,
                )
            }
        }
    }

    fun sendMessage(text: String) {
        if (text.isBlank()) return
        // P0-1: messageProcessor.sendMessage() suspends but its body calls
        // bridge.sendMessage() synchronously, which goes through
        // MLSPlatformLayer's runBlocking HTTP callback. Dispatch off Main.
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(isSending = true, error = null)
            try {
                messageProcessor.sendMessage(conversationId, text)
                _uiState.value = _uiState.value.copy(isSending = false)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSending = false, error = e.message,
                )
            }
        }
    }

    private fun MessageEntity.toChatItem(userDid: String) = ChatMessageItem(
        id = messageID,
        senderDid = senderDID,
        senderName = senderNames[senderDID],
        text = displayText,
        timestamp = sentAt.time,
        isOwn = senderDID == userDid || isSent,
        isDelivered = isDelivered,
        isSystem = systemMessageType != null,
    )
}

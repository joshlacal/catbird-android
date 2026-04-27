package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MLSClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GroupMemberItem(
    val did: String,
    val handle: String?,
    val displayName: String?,
    val avatarUrl: String?,
    val role: String,
    val isCurrentUser: Boolean,
)

data class GroupDetailUiState(
    val conversationName: String = "",
    val members: List<GroupMemberItem> = emptyList(),
    val isLoading: Boolean = true,
    val isCurrentUserAdmin: Boolean = false,
    val error: String? = null,
    val didLeave: Boolean = false,
)

@HiltViewModel
class GroupDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val memberDao: MemberDao,
    private val conversationDao: ConversationDao,
    private val sessionManager: SessionManager,
    private val mlsClient: MLSClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val conversationId: String = savedStateHandle["conversationId"] ?: ""

    private val _uiState = MutableStateFlow(GroupDetailUiState())
    val uiState: StateFlow<GroupDetailUiState> = _uiState

    init {
        loadConversationInfo()
        observeMembers()
    }

    private fun loadConversationInfo() {
        viewModelScope.launch {
            conversationDao.getConversation(conversationId)?.let { convo ->
                _uiState.value = _uiState.value.copy(
                    conversationName = convo.title ?: "Group",
                )
            }
        }
    }

    private fun observeMembers() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            memberDao.getActiveMembers(conversationId).collect { entities ->
                val members = entities.map { it.toGroupMemberItem(userDid) }
                    .sortedWith(compareByDescending<GroupMemberItem> { it.role == MemberEntity.ROLE_ADMIN }
                        .thenBy { it.displayName ?: it.handle ?: it.did })
                _uiState.value = _uiState.value.copy(
                    members = members,
                    isLoading = false,
                    isCurrentUserAdmin = members.any { it.isCurrentUser && it.role == MemberEntity.ROLE_ADMIN },
                )
            }
        }
    }

    fun removeMember(did: String) {
        // P0-1: bridge.removeParticipants() is a sync UniFFI call that
        // chains into MLSPlatformLayer's runBlocking callbacks (HTTP).
        // Must dispatch off the Main thread.
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                val bridge = mlsClient.getClientBridge()
                bridge.removeParticipants(conversationId, listOf(did))
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message)
            }
        }
    }

    fun leaveGroup() {
        // P0-1: bridge.leaveConversation() is a sync UniFFI call that
        // chains into MLSPlatformLayer's runBlocking callbacks (HTTP).
        // Must dispatch off the Main thread.
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                val bridge = mlsClient.getClientBridge()
                bridge.leaveConversation(conversationId)
                _uiState.value = _uiState.value.copy(didLeave = true)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message)
            }
        }
    }

    private fun MemberEntity.toGroupMemberItem(userDid: String) = GroupMemberItem(
        did = did,
        handle = handle,
        displayName = displayName,
        avatarUrl = avatar,
        role = role,
        isCurrentUser = did == userDid,
    )
}

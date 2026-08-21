package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Date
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
    val mutedUntil: Long? = null,
    val isRenaming: Boolean = false,
    val blockSuccess: Boolean = false,
)

@HiltViewModel
class GroupDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val memberDao: MemberDao,
    private val conversationDao: ConversationDao,
    private val sessionManager: SessionManager,
    private val mlsClient: MLSClient,
    private val atProtoClient: ATProtoClient,
    private val blockCoordinator: MLSBlockCoordinator,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val applicationScope: CoroutineScope,
) : ViewModel() {

    private val conversationId: String = savedStateHandle["conversationId"] ?: ""

    private val _uiState = MutableStateFlow(GroupDetailUiState())
    val uiState: StateFlow<GroupDetailUiState> = _uiState

    init {
        observeConversation()
        observeMembers()
    }

    private fun MemberEntity.toGroupMemberItem(userDid: String) = GroupMemberItem(
        did = did,
        handle = handle,
        displayName = displayName,
        avatarUrl = avatar,
        role = role,
        isCurrentUser = did == userDid,
    )

    private fun observeConversation() {
        viewModelScope.launch {
            conversationDao.observeConversation(conversationId).collect { entity ->
                if (entity != null) {
                    _uiState.value = _uiState.value.copy(
                        conversationName = entity.title ?: "Group",
                        mutedUntil = entity.mutedUntil,
                    )
                }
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
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                val bridge = mlsClient.getClientBridge()
                guardFfi("CatbirdClientBridge.removeParticipants") {
                    bridge.removeParticipants(conversationId, listOf(did))
                }
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(error = "Secure messaging engine error")
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message)
            }
        }
    }

    fun leaveGroup() {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                val bridge = mlsClient.getClientBridge()
                guardFfi("CatbirdClientBridge.leaveConversation") {
                    bridge.leaveConversation(conversationId)
                }
                _uiState.value = _uiState.value.copy(didLeave = true)
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(error = "Secure messaging engine error")
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: "Failed to leave group")
            }
        }
    }

    fun blockMember(memberDid: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null, blockSuccess = false)
            try {
                blockCoordinator.block(memberDid)
                _uiState.value = _uiState.value.copy(blockSuccess = true)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to block user",
                )
            }
        }
    }

    fun unblockMember(memberDid: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                blockCoordinator.unblock(memberDid)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to unblock user",
                )
            }
        }
    }

    fun setMuted(mutedUntil: Long?) {
        viewModelScope.launch(ioDispatcher) {
            conversationDao.updateMutedUntil(conversationId, mutedUntil)
        }
    }

    fun promoteAdmin(memberDid: String) {
        promoteToAdmin(memberDid)
    }

    fun renameGroup(newName: String) {
        updateGroupName(newName)
    }

    fun promoteToAdmin(memberDid: String) {
        updateConvoAction(
            action = "promoteAdmin",
            targetDid = memberDid,
            errorPrefix = "Failed to promote member to admin",
        )
    }

    fun demoteAdmin(memberDid: String) {
        updateConvoAction(
            action = "demoteAdmin",
            targetDid = memberDid,
            errorPrefix = "Failed to demote admin",
        )
    }

    fun updateGroupName(newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch(ioDispatcher) {
            val convo = conversationDao.getConversation(conversationId) ?: return@launch
            _uiState.value = _uiState.value.copy(isRenaming = true, error = null)

            try {
                guardFfi("Orchestrator.updateGroupMetadataEncrypted") {
                    mlsClient.getOrchestrator().updateGroupMetadataEncrypted(
                        conversationId = conversationId,
                        title = trimmed,
                        description = convo.description,
                        avatarBlobLocator = null,
                        avatarContentType = null,
                        avatarBytes = null,
                    )
                }

                conversationDao.updateTitle(conversationId, trimmed, Date())
                _uiState.value = _uiState.value.copy(
                    isRenaming = false,
                    conversationName = trimmed,
                )
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    isRenaming = false,
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRenaming = false,
                    error = e.message ?: "Failed to rename group",
                )
            }
        }
    }

    private fun updateConvoAction(action: String, targetDid: String, errorPrefix: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                timber.log.Timber.i("updateConvoAction: action=$action targetDid=$targetDid convoId=$conversationId")
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: errorPrefix,
                )
            }
        }
    }

    fun clearBlockSuccess() {
        _uiState.value = _uiState.value.copy(blockSuccess = false)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }
}

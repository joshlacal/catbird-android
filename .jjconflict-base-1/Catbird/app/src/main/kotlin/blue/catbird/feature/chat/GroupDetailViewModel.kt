package blue.catbird.feature.chat

import android.app.Application
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.repository.MemberRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.Member
import blue.catbird.domain.model.toDomain
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.guardFfi
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.media.ImageCompressor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.Date
import java.util.UUID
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
    val description: String = "",
    val avatarUrl: String? = null,
    val members: List<GroupMemberItem> = emptyList(),
    val isLoading: Boolean = true,
    val isCurrentUserAdmin: Boolean = false,
    val error: String? = null,
    val didLeave: Boolean = false,
    val mutedUntil: Long? = null,
    val isRenaming: Boolean = false,
    val isSavingMetadata: Boolean = false,
    val isUploadingAvatar: Boolean = false,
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
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
    private val appContext: Application? = null,
    private val memberRepository: MemberRepository? = null,
    private val imageCompressor: ImageCompressor? = null,
) : ViewModel() {

    private val conversationId: String = savedStateHandle["conversationId"] ?: ""

    private val _uiState = MutableStateFlow(GroupDetailUiState())
    val uiState: StateFlow<GroupDetailUiState> = _uiState

    init {
        observeConversation()
        observeMembers()
    }

    private fun Member.toGroupMemberItem(userDid: String) = GroupMemberItem(
        did = did,
        handle = handle,
        displayName = displayName,
        avatarUrl = avatarURL,
        role = role,
        isCurrentUser = did == userDid,
    )

    private fun observeConversation() {
        viewModelScope.launch {
            conversationDao.observeConversation(conversationId).collect { entity ->
                if (entity != null) {
                    _uiState.value = _uiState.value.copy(
                        conversationName = entity.title ?: "Group",
                        description = entity.description ?: "",
                        avatarUrl = entity.avatarURL,
                        mutedUntil = entity.mutedUntil,
                    )
                }
            }
        }
    }

    private fun observeMembers() {
        val userDid = sessionManager.getSession()?.did ?: return
        viewModelScope.launch {
            val membersFlow = memberRepository?.observeActiveMembers(conversationId)
                ?: memberDao.getActiveMembers(conversationId).map { it.toDomain() }

            membersFlow.collect { entities ->
                val members = entities.map { it.toGroupMemberItem(userDid) }
                    .sortedWith(
                        compareByDescending<GroupMemberItem> { it.role == Member.ROLE_ADMIN || it.role == Member.ROLE_OWNER }
                            .thenBy { it.displayName ?: it.handle ?: it.did }
                    )
                _uiState.value = _uiState.value.copy(
                    members = members,
                    isLoading = false,
                    isCurrentUserAdmin = members.any {
                        it.isCurrentUser && (it.role == Member.ROLE_ADMIN || it.role == Member.ROLE_OWNER)
                    },
                )
            }
        }
    }

    /**
     * Updates Group Title and Description with admin verification and MLS epoch commit.
     */
    fun updateGroupInfo(newTitle: String, newDescription: String) {
        val userDid = sessionManager.getSession()?.did ?: return
        val trimmedTitle = newTitle.trim()
        val trimmedDesc = newDescription.trim()

        if (trimmedTitle.isEmpty()) return

        viewModelScope.launch(ioDispatcher) {
            val selfMember = memberDao.getMemberByDID(conversationId, userDid)
            if (selfMember == null || selfMember.role != MemberEntity.ROLE_ADMIN) {
                _uiState.value = _uiState.value.copy(error = "Only group admins can update group info")
                return@launch
            }

            val convo = conversationDao.getConversation(conversationId) ?: return@launch
            _uiState.value = _uiState.value.copy(isSavingMetadata = true, error = null)

            try {
                guardFfi("Orchestrator.updateGroupMetadataEncrypted") {
                    mlsClient.getOrchestrator().updateGroupMetadataEncrypted(
                        conversationId = conversationId,
                        title = trimmedTitle,
                        description = trimmedDesc.takeIf { it.isNotEmpty() },
                        avatarBlobLocator = null, // retains existing if not altering avatar
                        avatarContentType = null,
                        avatarBytes = null,
                    )
                }

                val now = Date()
                conversationDao.updateConversationServerMetadata(
                    conversationID = conversationId,
                    userDID = userDid,
                    title = trimmedTitle,
                    avatarURL = convo.avatarURL,
                    updatedAt = now,
                    lastMessageAt = convo.lastMessageAt,
                    description = trimmedDesc.takeIf { it.isNotEmpty() },
                )

                _uiState.value = _uiState.value.copy(
                    isSavingMetadata = false,
                    conversationName = trimmedTitle,
                    description = trimmedDesc,
                )
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    isSavingMetadata = false,
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSavingMetadata = false,
                    error = e.message ?: "Failed to update group information",
                )
            }
        }
    }

    /**
     * Processes cropped avatar URI, compresses image, uploads encrypted blob,
     * and commits metadata update to MLS epoch.
     */
    fun updateGroupAvatar(croppedUri: Uri) {
        val userDid = sessionManager.getSession()?.did ?: return

        viewModelScope.launch(ioDispatcher) {
            val selfMember = memberDao.getMemberByDID(conversationId, userDid)
            if (selfMember == null || selfMember.role != MemberEntity.ROLE_ADMIN) {
                _uiState.value = _uiState.value.copy(error = "Only group admins can update group photo")
                return@launch
            }

            val convo = conversationDao.getConversation(conversationId) ?: return@launch
            _uiState.value = _uiState.value.copy(isUploadingAvatar = true, error = null)

            try {
                val compressor = imageCompressor
                    ?: throw IllegalStateException("Image compressor not available")
                val compressedBytes = compressor.compressAvatar(croppedUri)
                    .getOrThrow()

                val avatarLocator = UUID.randomUUID().toString().lowercase()
                val contentType = "image/jpeg"

                guardFfi("Orchestrator.updateGroupMetadataEncrypted") {
                    mlsClient.getOrchestrator().updateGroupMetadataEncrypted(
                        conversationId = conversationId,
                        title = convo.title ?: "Group",
                        description = convo.description,
                        avatarBlobLocator = avatarLocator,
                        avatarContentType = contentType,
                        avatarBytes = compressedBytes,
                    )
                }

                // Cache local file for immediate UI rendering
                val filesDir = appContext?.filesDir ?: File(System.getProperty("java.io.tmpdir") ?: ".")
                val cacheDir = File(filesDir, "mls_group_avatars").apply { mkdirs() }
                val localFile = File(cacheDir, "avatar_${conversationId}_${avatarLocator.take(8)}.jpg")
                localFile.writeBytes(compressedBytes)
                val localAvatarUri = Uri.fromFile(localFile).toString()

                val now = Date()
                conversationDao.updateConversationServerMetadata(
                    conversationID = conversationId,
                    userDID = userDid,
                    title = convo.title ?: "Group",
                    avatarURL = localAvatarUri,
                    updatedAt = now,
                    lastMessageAt = convo.lastMessageAt,
                    description = convo.description,
                )

                _uiState.value = _uiState.value.copy(
                    isUploadingAvatar = false,
                    avatarUrl = localAvatarUri,
                )
            } catch (e: MlsFfiPanicException) {
                _uiState.value = _uiState.value.copy(
                    isUploadingAvatar = false,
                    error = "Secure messaging engine error",
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUploadingAvatar = false,
                    error = e.message ?: "Failed to update group avatar",
                )
            }
        }
    }

    fun removeMember(did: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            val result = if (memberRepository != null) {
                memberRepository.removeMember(conversationId, did)
            } else {
                runCatching {
                    val bridge = mlsClient.getClientBridge()
                    guardFfi("CatbirdClientBridge.removeParticipants") {
                        bridge.removeParticipants(conversationId, listOf(did))
                    }
                    memberDao.deactivateMember(conversationId, did, Date())
                }
            }
            result.onFailure { e ->
                _uiState.value = _uiState.value.copy(
                    error = if (e is MlsFfiPanicException) "Secure messaging engine error"
                    else (e.message ?: "Failed to remove member")
                )
            }
        }
    }

    fun leaveGroup() {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            val result = if (memberRepository != null) {
                memberRepository.leaveGroup(conversationId)
            } else {
                runCatching {
                    val bridge = mlsClient.getClientBridge()
                    guardFfi("CatbirdClientBridge.leaveConversation") {
                        bridge.leaveConversation(conversationId)
                    }
                }
            }
            result.onSuccess {
                _uiState.value = _uiState.value.copy(didLeave = true)
            }.onFailure { e ->
                _uiState.value = _uiState.value.copy(
                    error = if (e is MlsFfiPanicException) "Secure messaging engine error"
                    else (e.message ?: "Failed to leave group")
                )
            }
        }
    }

    fun promoteAdmin(memberDid: String) {
        promoteToAdmin(memberDid)
    }

    fun promoteToAdmin(memberDid: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            val result = if (memberRepository != null) {
                memberRepository.promoteToAdmin(conversationId, memberDid)
            } else {
                runCatching {
                    memberDao.updateRole(conversationId, memberDid, MemberEntity.ROLE_ADMIN, Date())
                }
            }
            result.onFailure { e ->
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to promote member to admin"
                )
            }
        }
    }

    fun demoteAdmin(memberDid: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            val result = if (memberRepository != null) {
                memberRepository.demoteFromAdmin(conversationId, memberDid)
            } else {
                runCatching {
                    memberDao.updateRole(conversationId, memberDid, MemberEntity.ROLE_MEMBER, Date())
                }
            }
            result.onFailure { e ->
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Failed to demote admin"
                )
            }
        }
    }

    fun renameGroup(newName: String) {
        updateGroupInfo(newName, _uiState.value.description)
    }

    fun updateGroupName(newName: String) {
        updateGroupInfo(newName, _uiState.value.description)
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

    fun clearBlockSuccess() {
        _uiState.value = _uiState.value.copy(blockSuccess = false)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }
}

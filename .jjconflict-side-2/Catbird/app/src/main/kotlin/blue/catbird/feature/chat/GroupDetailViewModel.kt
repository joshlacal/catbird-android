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
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.BlueCatbirdMlsChatCommitGroupChangeInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatPutGroupMetadataBlobInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatPutGroupMetadataBlobParameters
import blue.catbird.petrel.generated.BlueCatbirdMlsChatUpdateConvoInput
import blue.catbird.petrel.generated.commitGroupChange
import blue.catbird.petrel.generated.putGroupMetadataBlob
import blue.catbird.petrel.generated.updateConvo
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
        // P0-1: bridge.removeParticipants() is a sync UniFFI call that
        // chains into MLSPlatformLayer's runBlocking callbacks (HTTP).
        // Must dispatch off the Main thread.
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
        // P0-1: bridge.leaveConversation() is a sync UniFFI call that
        // chains into MLSPlatformLayer's runBlocking callbacks (HTTP).
        // Must dispatch off the Main thread.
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
                _uiState.value = _uiState.value.copy(error = e.message)
            }
        }
    }

    fun setMuted(mutedUntil: Long?) {
        // applicationScope so the write survives sheet-dismiss + screen pop / process backgrounding.
        applicationScope.launch(ioDispatcher) {
            try {
                conversationDao.updateMutedUntil(conversationId, mutedUntil)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message)
            }
        }
    }

    fun promoteAdmin(did: String) {
        updateConvoAction(action = "promoteAdmin", targetDid = did, errorPrefix = "Failed to promote")
    }

    fun demoteAdmin(did: String) {
        updateConvoAction(action = "demoteAdmin", targetDid = did, errorPrefix = "Failed to demote")
    }

    /**
     * Rename the group via the Phase F atomic encrypted-metadata path. Mirrors iOS
     * `MLSConversationManager.updateGroupMetadataEncrypted`:
     *   1. FFI stages a GroupContextExtensions commit + derives metadata key + encrypts blob.
     *   2. Upload the ciphertext via `putGroupMetadataBlob` (server stores opaque bytes).
     *   3. POST `commitGroupChange` action="updateMetadata" with the commit bytes.
     *   4. Merge the pending commit locally → epoch advances.
     * Any failure between (1) and (4) calls `clearPendingCommit` so the local epoch
     * doesn't drift into a state other clients can't reach.
     */
    fun renameGroup(newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty() || trimmed == _uiState.value.conversationName) return

        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(isRenaming = true, error = null)
            val convo = conversationDao.getConversation(conversationId)
            if (convo == null) {
                _uiState.value = _uiState.value.copy(
                    isRenaming = false,
                    error = "Conversation not found locally",
                )
                return@launch
            }
            val groupIdBytes = convo.groupId
            val ctx = try {
                mlsClient.getContext()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRenaming = false,
                    error = e.message ?: "MLS not initialized",
                )
                return@launch
            }

            try {
                // 1. Atomic FFI: stages commit + encrypts new metadata blob.
                val result = guardFfi("MlsContext.updateGroupMetadataEncrypted") {
                    ctx.updateGroupMetadataEncrypted(
                        groupId = groupIdBytes,
                        title = trimmed,
                        description = convo.description,
                        avatarBlobLocator = null,
                        avatarContentType = null,
                    )
                }

                // 2. Upload ciphertext first. If this fails the commit hasn't been
                // sent to the DS, so clearing pending leaves us in a clean state.
                try {
                    val blobResp = atProtoClient.blue.catbird.mlsChat.putGroupMetadataBlob(
                        input = BlueCatbirdMlsChatPutGroupMetadataBlobInput(
                            data = result.metadataBlobCiphertext,
                        ),
                        params = BlueCatbirdMlsChatPutGroupMetadataBlobParameters(
                            blobLocator = result.metadataBlobLocator,
                            groupId = conversationId,
                            convoId = conversationId,
                            metadataVersion = result.metadataVersion.toInt(),
                            kind = "metadata",
                        ),
                    )
                    if (blobResp.responseCode !in 200..299) {
                        runCatching {
                            guardFfi("MlsContext.clearPendingCommit") {
                                ctx.clearPendingCommit(groupIdBytes)
                            }
                        }
                        throw IllegalStateException("Blob upload failed (HTTP ${blobResp.responseCode})")
                    }
                } catch (e: Exception) {
                    runCatching {
                        guardFfi("MlsContext.clearPendingCommit") {
                            ctx.clearPendingCommit(groupIdBytes)
                        }
                    }
                    throw e
                }

                // 3. Submit the commit. Failure here also requires rollback.
                val commitResp = try {
                    atProtoClient.blue.catbird.mlsChat.commitGroupChange(
                        BlueCatbirdMlsChatCommitGroupChangeInput(
                            convoId = conversationId,
                            action = "updateMetadata",
                            commit = Bytes(data = result.commitBytes),
                        ),
                    )
                } catch (e: Exception) {
                    runCatching {
                        guardFfi("MlsContext.clearPendingCommit") {
                            ctx.clearPendingCommit(groupIdBytes)
                        }
                    }
                    throw e
                }
                if (commitResp.responseCode != 200 || commitResp.data == null) {
                    runCatching {
                        guardFfi("MlsContext.clearPendingCommit") {
                            ctx.clearPendingCommit(groupIdBytes)
                        }
                    }
                    throw IllegalStateException(
                        "Server rejected metadata commit (HTTP ${commitResp.responseCode})",
                    )
                }

                // 4. Merge locally — advances epoch.
                guardFfi("MlsContext.mergePendingCommit") {
                    ctx.mergePendingCommit(groupIdBytes)
                }

                // 5. Reflect the new title in the local DB so the UI updates.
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

    /**
     * Issue an admin action via blue.catbird.mlsChat.updateConvo. iOS uses the same
     * consolidated endpoint — it dispatches on `action:` (`promoteAdmin`,
     * `demoteAdmin`, `updatePolicy`, `updateGroupInfo`, etc.).
     */
    private fun updateConvoAction(action: String, targetDid: String, errorPrefix: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null)
            try {
                val response = atProtoClient.blue.catbird.mlsChat.updateConvo(
                    BlueCatbirdMlsChatUpdateConvoInput(
                        convoId = conversationId,
                        action = action,
                        targetDid = DID.parse(targetDid),
                    ),
                )
                if (response.responseCode != 200 || response.data?.success != true) {
                    _uiState.value = _uiState.value.copy(
                        error = "$errorPrefix (HTTP ${response.responseCode})",
                    )
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: errorPrefix,
                )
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

    fun blockMember(did: String) {
        viewModelScope.launch(ioDispatcher) {
            _uiState.value = _uiState.value.copy(error = null, blockSuccess = false)
            try {
                blockCoordinator.block(did)
                _uiState.value = _uiState.value.copy(blockSuccess = true)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: "Failed to block member")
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

package blue.catbird.feature.chat

import android.app.Application
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.data.repository.MemberRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.Member
import blue.catbird.domain.model.ReportSubject
import blue.catbird.domain.model.toDomain
import blue.catbird.mls.InviteLinkInfo
import blue.catbird.mls.InviteLinkModeDto
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsFfiPanicException
import blue.catbird.mls.MlsSdkManager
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
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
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
    val historyBackupEnabled: Boolean? = null,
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
    val reportSuccess: Boolean = false,
    val inviteLinks: List<InviteLinkInfo> = emptyList(),
    val isManagingInviteLinks: Boolean = false,
)

@HiltViewModel
class GroupDetailViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val mlsSdkManager: MlsSdkManager,
        private val sessionManager: SessionManager,
        private val mlsClient: MLSClient,
        private val atProtoClient: ATProtoClient,
        private val blockCoordinator: MLSBlockCoordinator,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
        private val appContext: Application? = null,
        private val memberRepository: MemberRepository? = null,
        private val imageCompressor: ImageCompressor? = null,
        private val moderationRepository: ModerationRepository? = null,
    ) : ViewModel() {
        private val conversationId: String = savedStateHandle["conversationId"] ?: ""

        private val _uiState = MutableStateFlow(GroupDetailUiState())
        val uiState: StateFlow<GroupDetailUiState> = _uiState

        init {
            observeConversation()
            observeMembers()
            refreshGroupMetadata()
        }

        private fun refreshGroupMetadata() {
            if (conversationId.isBlank()) return
            viewModelScope.launch(ioDispatcher) {
                mlsSdkManager.refreshGroupMetadata(conversationId)
            }
        }

        private fun Member.toGroupMemberItem(userDid: String) =
            GroupMemberItem(
                did = did,
                handle = handle,
                displayName = displayName,
                avatarUrl = avatarURL,
                role = role,
                isCurrentUser = did == userDid,
            )

        private fun observeConversation() {
            viewModelScope.launch {
                mlsSdkManager.observeConversation(conversationId).collect { entity ->
                    if (entity != null) {
                        val historyBackup =
                            withContext(ioDispatcher) {
                                try {
                                    mlsSdkManager.clientOrNull()?.historyBackupEnabled(conversationId)
                                } catch (_: blue.catbird.mls.MlsException) {
                                    null
                                }
                            }
                        _uiState.value =
                            _uiState.value.copy(
                                historyBackupEnabled = historyBackup,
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
                val membersFlow =
                    memberRepository?.observeActiveMembers(conversationId)
                        ?: mlsSdkManager.observeActiveMembers(conversationId).map { it.toDomain() }

                membersFlow.collect { entities ->
                    val members =
                        entities
                            .map { it.toGroupMemberItem(userDid) }
                            .sortedWith(
                                compareByDescending<GroupMemberItem> { it.role == Member.ROLE_ADMIN || it.role == Member.ROLE_OWNER }
                                    .thenBy { it.displayName ?: it.handle ?: it.did },
                            )
                    _uiState.value =
                        _uiState.value.copy(
                            members = members,
                            isLoading = false,
                            isCurrentUserAdmin =
                                members.any {
                                    it.isCurrentUser && (it.role == Member.ROLE_ADMIN || it.role == Member.ROLE_OWNER)
                                },
                        )
                }
            }
        }

        /**
         * Updates Group Title and Description with admin verification and MLS epoch commit.
         */
        fun updateGroupInfo(
            newTitle: String,
            newDescription: String,
        ) {
            val userDid = sessionManager.getSession()?.did ?: return
            val trimmedTitle = newTitle.trim()
            val trimmedDesc = newDescription.trim()

            if (trimmedTitle.isEmpty()) return

            viewModelScope.launch(ioDispatcher) {
                val selfMember = mlsSdkManager.getMemberSnapshot(conversationId, userDid)
                if (selfMember == null || selfMember.role != MemberEntity.ROLE_ADMIN) {
                    _uiState.value = _uiState.value.copy(error = "Only group admins can update group info")
                    return@launch
                }

                val convo = mlsSdkManager.getConversationSnapshot(conversationId) ?: return@launch
                _uiState.value = _uiState.value.copy(isSavingMetadata = true, error = null)

                try {
                    guardFfi("MLSClient.updateGroupMetadata") {
                        mlsClient.updateGroupMetadata(
                            conversationId = conversationId,
                            title = trimmedTitle,
                            description = trimmedDesc.takeIf { it.isNotEmpty() },
                        )
                    }

                    mlsSdkManager.updateConversationMetadataLocal(
                        conversationId = conversationId,
                        title = trimmedTitle,
                        description = trimmedDesc.takeIf { it.isNotEmpty() },
                        avatarUrl = convo.avatarURL,
                    )

                    _uiState.value =
                        _uiState.value.copy(
                            isSavingMetadata = false,
                            conversationName = trimmedTitle,
                            description = trimmedDesc,
                        )
                } catch (e: MlsFfiPanicException) {
                    _uiState.value =
                        _uiState.value.copy(
                            isSavingMetadata = false,
                            error = "Secure messaging engine error",
                        )
                } catch (e: Exception) {
                    Timber.e(e, "Failed to update group information")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't update group",
                            fallbackMessage = "We couldn't update the group information right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            isSavingMetadata = false,
                            error = mapped.message,
                        )
                }
            }
        }

        /**
         * Processes cropped avatar URI, compresses image, and commits metadata update to MLS epoch.
         */
        fun updateGroupAvatar(croppedUri: Uri) {
            val userDid = sessionManager.getSession()?.did ?: return

            viewModelScope.launch(ioDispatcher) {
                val selfMember = mlsSdkManager.getMemberSnapshot(conversationId, userDid)
                if (selfMember == null || selfMember.role != MemberEntity.ROLE_ADMIN) {
                    _uiState.value = _uiState.value.copy(error = "Only group admins can update group photo")
                    return@launch
                }

                val convo = mlsSdkManager.getConversationSnapshot(conversationId) ?: return@launch
                _uiState.value = _uiState.value.copy(isUploadingAvatar = true, error = null)

                try {
                    val compressor =
                        imageCompressor
                            ?: throw IllegalStateException("Image compressor not available")
                    val compressedBytes =
                        compressor
                            .compressAvatar(croppedUri)
                            .getOrThrow()

                    val avatarLocator = UUID.randomUUID().toString().lowercase()

                    guardFfi("MLSClient.updateGroupMetadata") {
                        mlsClient.updateGroupMetadata(
                            conversationId = conversationId,
                            title = convo.title ?: "Group",
                            description = convo.description,
                        )
                    }

                    val filesDir = appContext?.filesDir ?: File(System.getProperty("java.io.tmpdir") ?: ".")
                    val cacheDir = File(filesDir, "mls_group_avatars").apply { mkdirs() }
                    val localFile = File(cacheDir, "avatar_${conversationId}_${avatarLocator.take(8)}.jpg")
                    localFile.writeBytes(compressedBytes)
                    val localAvatarUri = Uri.fromFile(localFile).toString()

                    mlsSdkManager.updateConversationMetadataLocal(
                        conversationId = conversationId,
                        title = convo.title ?: "Group",
                        description = convo.description,
                        avatarUrl = localAvatarUri,
                    )

                    _uiState.value =
                        _uiState.value.copy(
                            isUploadingAvatar = false,
                            avatarUrl = localAvatarUri,
                        )
                } catch (e: MlsFfiPanicException) {
                    _uiState.value =
                        _uiState.value.copy(
                            isUploadingAvatar = false,
                            error = "Secure messaging engine error",
                        )
                } catch (e: Exception) {
                    Timber.e(e, "Failed to update group avatar")
                    val message = UiErrorMapper.map(e, fallbackTitle = "Couldn't update group photo").message
                    _uiState.value = _uiState.value.copy(isUploadingAvatar = false, error = message)
                }
            }
        }

        fun removeMember(did: String) {
            val actorDid = sessionManager.getSession()?.did.orEmpty()
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null)
                val result =
                    if (memberRepository != null) {
                        memberRepository.removeMember(conversationId, did)
                    } else {
                        runCatching {
                            guardFfi("MLSClient.removeMembers") {
                                mlsClient.removeMembers(conversationId, listOf(did))
                            }
                            mlsSdkManager.deactivateMemberLocal(
                                conversationId = conversationId,
                                memberDid = did,
                                actorDid = actorDid,
                                eventType = MembershipEventEntity.EVENT_REMOVED,
                            )
                        }
                    }
                result.onFailure { e ->
                    Timber.e(e, "Failed to remove member $did")
                    _uiState.value =
                        _uiState.value.copy(
                            error =
                                if (e is MlsFfiPanicException) {
                                    "Secure messaging engine error"
                                } else {
                                    UiErrorMapper
                                        .map(
                                            throwable = e,
                                            fallbackTitle = "Couldn't remove member",
                                            fallbackMessage = "We couldn't remove that member right now. Please try again.",
                                        ).message
                                },
                        )
                }
            }
        }

        fun leaveGroup() {
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null)
                val result =
                    if (memberRepository != null) {
                        memberRepository.leaveGroup(conversationId)
                    } else {
                        runCatching {
                            guardFfi("MLSClient.leaveConversation") {
                                mlsClient.leaveConversation(conversationId)
                            }
                        }
                    }
                result
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(didLeave = true)
                    }.onFailure { e ->
                        Timber.e(e, "Failed to leave group")
                        _uiState.value =
                            _uiState.value.copy(
                                error =
                                    if (e is MlsFfiPanicException) {
                                        "Secure messaging engine error"
                                    } else {
                                        UiErrorMapper
                                            .map(
                                                throwable = e,
                                                fallbackTitle = "Couldn't leave group",
                                                fallbackMessage = "We couldn't leave this group right now. Please try again.",
                                            ).message
                                    },
                            )
                    }
            }
        }

        fun promoteAdmin(memberDid: String) {
            promoteToAdmin(memberDid)
        }

        fun promoteToAdmin(memberDid: String) {
            val actorDid = sessionManager.getSession()?.did.orEmpty()
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null)
                val result =
                    if (memberRepository != null) {
                        memberRepository.promoteToAdmin(conversationId, memberDid)
                    } else {
                        runCatching {
                            mlsSdkManager.updateMemberRoleLocal(
                                conversationId = conversationId,
                                memberDid = memberDid,
                                role = MemberEntity.ROLE_ADMIN,
                                actorDid = actorDid,
                                eventType = MembershipEventEntity.EVENT_PROMOTED,
                            )
                        }
                    }
                result.onFailure { e ->
                    Timber.e(e, "Failed to promote member $memberDid to admin")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't promote member",
                            fallbackMessage = "We couldn't promote this member to admin right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            error = mapped.message,
                        )
                }
            }
        }

        fun demoteAdmin(memberDid: String) {
            val actorDid = sessionManager.getSession()?.did.orEmpty()
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null)
                val result =
                    if (memberRepository != null) {
                        memberRepository.demoteFromAdmin(conversationId, memberDid)
                    } else {
                        runCatching {
                            mlsSdkManager.updateMemberRoleLocal(
                                conversationId = conversationId,
                                memberDid = memberDid,
                                role = MemberEntity.ROLE_MEMBER,
                                actorDid = actorDid,
                                eventType = MembershipEventEntity.EVENT_DEMOTED,
                            )
                        }
                    }
                result.onFailure { e ->
                    Timber.e(e, "Failed to demote admin $memberDid")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't update role",
                            fallbackMessage = "We couldn't demote this admin right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            error = mapped.message,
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
                    Timber.e(e, "Failed to block user $memberDid")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't block user",
                            fallbackMessage = "We couldn't block this user right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            error = mapped.message,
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
                    Timber.e(e, "Failed to unblock user $memberDid")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't unblock user",
                            fallbackMessage = "We couldn't unblock this user right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            error = mapped.message,
                        )
                }
            }
        }

        fun setMuted(mutedUntil: Long?) {
            viewModelScope.launch(ioDispatcher) {
                mlsSdkManager.updateMutedUntil(conversationId, mutedUntil)
            }
        }

        fun clearBlockSuccess() {
            _uiState.value = _uiState.value.copy(blockSuccess = false)
        }

        fun clearReportSuccess() {
            _uiState.value = _uiState.value.copy(reportSuccess = false)
        }

        fun refreshInviteLinks() {
            if (conversationId.isBlank()) return
            viewModelScope.launch(ioDispatcher) {
                val links = runCatching { mlsSdkManager.listInviteLinks(conversationId, includeRevoked = false) }.getOrDefault(emptyList())
                _uiState.value = _uiState.value.copy(inviteLinks = links)
            }
        }

        fun createGroupInviteLink(approvalRequired: Boolean) {
            if (conversationId.isBlank()) return
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(isManagingInviteLinks = true, error = null)
                val mode = if (approvalRequired) InviteLinkModeDto.APPROVAL_REQUIRED else InviteLinkModeDto.OPEN
                val handle = sessionManager.getSession()?.handle
                runCatching {
                    mlsSdkManager.createInviteLink(
                        conversationId = conversationId,
                        mode = mode,
                        previewTitle = _uiState.value.conversationName.takeIf { it.isNotBlank() },
                        previewDescription = _uiState.value.description.takeIf { it.isNotBlank() },
                        inviterHandle = handle,
                    )
                    mlsSdkManager.listInviteLinks(conversationId, includeRevoked = false)
                }.onSuccess { links ->
                    _uiState.value = _uiState.value.copy(isManagingInviteLinks = false, inviteLinks = links)
                }.onFailure { err ->
                    Timber.e(err, "Failed to create invite link")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't create invite link",
                            fallbackMessage = "We couldn't create an invite link right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            isManagingInviteLinks = false,
                            error = mapped.message,
                        )
                }
            }
        }

        fun revokeGroupInviteLink(inviteLinkId: String) {
            if (conversationId.isBlank()) return
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(isManagingInviteLinks = true, error = null)
                runCatching {
                    mlsSdkManager.revokeInviteLink(conversationId, inviteLinkId)
                    mlsSdkManager.listInviteLinks(conversationId, includeRevoked = false)
                }.onSuccess { links ->
                    _uiState.value = _uiState.value.copy(isManagingInviteLinks = false, inviteLinks = links)
                }.onFailure { err ->
                    Timber.e(err, "Failed to revoke invite link")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't revoke invite link",
                            fallbackMessage = "We couldn't revoke this invite link right now. Please try again.",
                        )
                    _uiState.value =
                        _uiState.value.copy(
                            isManagingInviteLinks = false,
                            error = mapped.message,
                        )
                }
            }
        }

        fun reportGroupOrMember(
            targetDid: String?,
            reasonType: String,
        ) {
            val repo = moderationRepository ?: return
            val effectiveDid =
                targetDid?.takeIf { it.isNotBlank() }
                    ?: _uiState.value.members
                        .firstOrNull { !it.isCurrentUser }
                        ?.did
                    ?: sessionManager.getSession()?.did
                    ?: return
            viewModelScope.launch(ioDispatcher) {
                _uiState.value = _uiState.value.copy(error = null, reportSuccess = false)
                val subject =
                    if (!targetDid.isNullOrBlank()) {
                        ReportSubject.Account(did = targetDid)
                    } else {
                        ReportSubject.ConvoMessage(convoId = conversationId, messageId = "", senderDid = effectiveDid)
                    }
                repo
                    .createReport(
                        reasonType = reasonType,
                        subject = subject,
                        reason = ModerationRepository.CATBIRD_CHAT_REPORT_REASON,
                        labelerDid = ModerationRepository.CATBIRD_FIRST_PARTY_LABELER_DID,
                    ).fold(
                        onSuccess = { _uiState.value = _uiState.value.copy(reportSuccess = true) },
                        onFailure = { e ->
                            Timber.e(e, "Failed to submit group/member report")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't submit report",
                                    fallbackMessage = "We couldn't submit your report right now. Please try again.",
                                )
                            _uiState.value = _uiState.value.copy(error = mapped.message)
                        },
                    )
            }
        }

        fun clearError() {
            _uiState.value = _uiState.value.copy(error = null)
        }
    }

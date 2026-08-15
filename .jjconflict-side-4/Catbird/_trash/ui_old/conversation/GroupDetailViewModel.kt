package blue.catbird.ui.conversation

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.Member
import blue.catbird.services.mls.MLSAPIClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed class GroupDetailEvent {
    data object LeaveSuccess : GroupDetailEvent()
    data class LeaveError(val message: String) : GroupDetailEvent()
    data object MetadataUpdated : GroupDetailEvent()
    data class MetadataUpdateError(val message: String) : GroupDetailEvent()
}

data class GroupDetailUiState(
    val conversationId: String = "",
    val conversationTitle: String = "",
    val description: String? = null,
    val memberCount: Int = 0,
    val members: List<GroupMemberUiModel> = emptyList(),
    val isCurrentUserAdmin: Boolean = false,
    val currentUserDid: String? = null,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLeaving: Boolean = false,
    val isSavingMetadata: Boolean = false,
    val isMuted: Boolean = false,
    val error: String? = null
)

data class GroupMemberUiModel(
    val did: String,
    val displayName: String,
    val handle: String?,
    val avatarUrl: String?,
    val role: String,
    val isCurrentUser: Boolean,
    val isAdmin: Boolean
)

@HiltViewModel
class GroupDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val messagingRepository: MessagingRepository,
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository
) : ViewModel() {

    companion object {
        private const val TAG = "GroupDetailVM"
    }

    private val conversationId: String = savedStateHandle.get<String>("conversationId")
        ?: throw IllegalArgumentException("conversationId is required")

    private val currentUserDid: String?
        get() = (authRepository.authState.value as? AuthState.Authenticated)?.did

    private val _uiState = MutableStateFlow(GroupDetailUiState(conversationId = conversationId))
    val uiState: StateFlow<GroupDetailUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<GroupDetailEvent>()
    val events: SharedFlow<GroupDetailEvent> = _events.asSharedFlow()

    init {
        _uiState.update { it.copy(currentUserDid = currentUserDid) }
        loadConversation()
        loadMembers()
        loadMuteState()
    }

    private fun loadConversation() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true) }
                val did = currentUserDid ?: return@launch
                val conversation = messagingRepository.getConversation(did, conversationId)

                if (conversation != null) {
                    _uiState.update {
                        it.copy(
                            conversationTitle = conversation.title ?: "",
                            description = conversation.description,
                            isLoading = false
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(isLoading = false, error = "Conversation not found")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load conversation", e)
                _uiState.update {
                    it.copy(isLoading = false, error = e.message)
                }
            }
        }
    }

    private fun loadMembers() {
        viewModelScope.launch {
            val did = currentUserDid ?: return@launch
            messagingRepository.getMembersFlow(did, conversationId)
                .catch { e ->
                    Log.e(TAG, "Failed to load members", e)
                    _uiState.update { it.copy(error = e.message) }
                }
                .collect { entityList ->
                    val myDid = currentUserDid
                    val memberUiModels = entityList
                        .filter { it.isActive }
                        .map { entity ->
                            GroupMemberUiModel(
                                did = entity.did,
                                displayName = entity.displayName
                                    ?: entity.handle
                                    ?: entity.did.substringAfter("did:plc:").take(8),
                                handle = entity.handle,
                                avatarUrl = entity.avatar,
                                role = entity.role,
                                isCurrentUser = entity.did == myDid,
                                isAdmin = entity.role == "admin" || entity.role == "owner"
                            )
                        }
                        .sortedWith(compareByDescending<GroupMemberUiModel> { it.isCurrentUser }
                            .thenByDescending { it.isAdmin })

                    val isAdmin = memberUiModels.any { it.isCurrentUser && it.isAdmin }

                    _uiState.update {
                        it.copy(
                            members = memberUiModels,
                            memberCount = memberUiModels.size,
                            isCurrentUserAdmin = isAdmin,
                            isLoading = false
                        )
                    }

                    // Fetch profiles for members with missing info
                    val missingDids = entityList
                        .filter { it.displayName.isNullOrEmpty() || it.handle.isNullOrEmpty() }
                        .map { it.did }
                        .distinct()

                    if (missingDids.isNotEmpty()) {
                        launch(Dispatchers.IO) {
                            try {
                                profileRepository.fetchProfiles(missingDids)
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to fetch profiles", e)
                            }
                        }
                    }
                }
        }
    }

    fun refreshMembers() {
        _uiState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch {
            try {
                messagingRepository.syncMessages(conversationId)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to refresh", e)
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun promoteMember(did: String) {
        val myDid = currentUserDid ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(error = null) }
            val result = messagingRepository.promoteMember(myDid, conversationId, did)
            if (result.isFailure) {
                Log.e(TAG, "Failed to promote member", result.exceptionOrNull())
                _uiState.update { it.copy(error = "Failed to promote member") }
            }
        }
    }

    fun demoteMember(did: String) {
        val myDid = currentUserDid ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(error = null) }
            val result = messagingRepository.demoteMember(myDid, conversationId, did)
            if (result.isFailure) {
                Log.e(TAG, "Failed to demote member", result.exceptionOrNull())
                _uiState.update { it.copy(error = "Failed to demote member") }
            }
        }
    }

    fun removeMember(did: String) {
        val myDid = currentUserDid ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(error = null) }
            val result = messagingRepository.removeMember(myDid, conversationId, did)
            if (result.isFailure) {
                Log.e(TAG, "Failed to remove member", result.exceptionOrNull())
                _uiState.update { it.copy(error = "Failed to remove member") }
            }
        }
    }

    fun leaveConversation() {
        val did = currentUserDid ?: return
        _uiState.update { it.copy(isLeaving = true) }
        viewModelScope.launch {
            try {
                messagingRepository.deleteConversation(did, conversationId)
                _events.emit(GroupDetailEvent.LeaveSuccess)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to leave conversation", e)
                _uiState.update { it.copy(isLeaving = false) }
                _events.emit(GroupDetailEvent.LeaveError(e.message ?: "Failed to leave conversation"))
            }
        }
    }

    private fun loadMuteState() {
        viewModelScope.launch {
            try {
                val did = currentUserDid ?: return@launch
                val db = messagingRepository.getDatabaseForUser(did)
                val mutedUntil = db.conversationDao().getMutedUntil(conversationId)
                val isMuted = mutedUntil != null && (mutedUntil == Long.MAX_VALUE || mutedUntil > System.currentTimeMillis())
                _uiState.update { it.copy(isMuted = isMuted) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load mute state", e)
            }
        }
    }

    fun setMutedUntil(mutedUntil: Long?) {
        viewModelScope.launch {
            try {
                val did = currentUserDid ?: return@launch
                val db = messagingRepository.getDatabaseForUser(did)
                val effectiveValue = mutedUntil?.let {
                    if (it == Long.MAX_VALUE) it else System.currentTimeMillis() + it
                }
                db.conversationDao().updateMutedUntil(conversationId, effectiveValue)
                val isMuted = effectiveValue != null
                _uiState.update { it.copy(isMuted = isMuted) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update mute state", e)
                _uiState.update { it.copy(error = "Failed to update mute") }
            }
        }
    }

    fun updateGroupInfo(title: String?, description: String?) {
        val did = currentUserDid ?: return
        _uiState.update { it.copy(isSavingMetadata = true) }
        viewModelScope.launch {
            try {
                val db = messagingRepository.getDatabaseForUser(did)
                val now = java.util.Date()
                if (title != null) {
                    db.conversationDao().updateTitle(conversationId, title, now)
                }
                if (description != null) {
                    db.conversationDao().updateDescription(conversationId, description, now)
                }
                _uiState.update {
                    it.copy(
                        conversationTitle = title ?: it.conversationTitle,
                        description = description ?: it.description,
                        isSavingMetadata = false
                    )
                }
                _events.emit(GroupDetailEvent.MetadataUpdated)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update group info", e)
                _uiState.update { it.copy(isSavingMetadata = false) }
                _events.emit(GroupDetailEvent.MetadataUpdateError(e.message ?: "Failed to update"))
            }
        }
    }
}

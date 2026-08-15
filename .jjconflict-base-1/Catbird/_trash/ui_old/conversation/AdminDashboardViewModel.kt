package blue.catbird.ui.conversation

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.data.repository.ProfileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Date
import javax.inject.Inject

data class AdminDashboardUiState(
    val conversationId: String = "",
    val conversationTitle: String = "",
    val description: String? = null,
    val memberCount: Int = 0,
    val epoch: Long = 0,
    val createdAt: Date? = null,
    val members: List<GroupMemberUiModel> = emptyList(),
    val currentUserDid: String? = null,
    val isCurrentUserAdmin: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class AdminDashboardViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val messagingRepository: MessagingRepository,
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository
) : ViewModel() {

    companion object {
        private const val TAG = "AdminDashboardVM"
    }

    private val conversationId: String = savedStateHandle.get<String>("conversationId")
        ?: throw IllegalArgumentException("conversationId is required")

    private val currentUserDid: String?
        get() = (authRepository.authState.value as? AuthState.Authenticated)?.did

    private val _uiState = MutableStateFlow(AdminDashboardUiState(conversationId = conversationId))
    val uiState: StateFlow<AdminDashboardUiState> = _uiState.asStateFlow()

    init {
        _uiState.update { it.copy(currentUserDid = currentUserDid) }
        loadConversation()
        loadMembers()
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
                            epoch = conversation.epoch,
                            createdAt = conversation.createdAt,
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
                _uiState.update { it.copy(isLoading = false, error = e.message) }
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
                        .sortedWith(
                            compareByDescending<GroupMemberUiModel> { it.isCurrentUser }
                                .thenByDescending { it.isAdmin }
                        )

                    val isAdmin = memberUiModels.any { it.isCurrentUser && it.isAdmin }

                    _uiState.update {
                        it.copy(
                            members = memberUiModels,
                            memberCount = memberUiModels.size,
                            isCurrentUserAdmin = isAdmin,
                            isLoading = false
                        )
                    }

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

    fun refresh() {
        _uiState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch {
            try {
                messagingRepository.syncMessages(conversationId)
                loadConversation()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to refresh", e)
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun promoteMember(did: String) {
        val myDid = currentUserDid ?: return
        viewModelScope.launch {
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
            val result = messagingRepository.removeMember(myDid, conversationId, did)
            if (result.isFailure) {
                Log.e(TAG, "Failed to remove member", result.exceptionOrNull())
                _uiState.update { it.copy(error = "Failed to remove member") }
            }
        }
    }
}

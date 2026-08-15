package blue.catbird.ui.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.ProfileView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class FollowingViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val profileRepository: ProfileRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val did: String = checkNotNull(savedStateHandle.get<String>("did"))

    private val _uiState = MutableStateFlow(FollowListUiState())
    val uiState: StateFlow<FollowListUiState> = _uiState.asStateFlow()

    private var cursor: String? = null

    init {
        _uiState.value = _uiState.value.copy(myDid = sessionManager.getSession()?.did)
        loadFollowing(reset = true)
    }

    fun loadFollowing(reset: Boolean = false) {
        if (!reset && (_uiState.value.isLoadingMore || !_uiState.value.hasMore)) return

        viewModelScope.launch {
            if (reset) {
                cursor = null
                _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            } else {
                _uiState.value = _uiState.value.copy(isLoadingMore = true)
            }

            try {
                val page = profileRepository.getFollowing(did, cursor = cursor).getOrThrow()
                cursor = page.cursor
                val newUsers = if (reset) page.profiles else _uiState.value.users + page.profiles
                _uiState.value = _uiState.value.copy(
                    users = newUsers,
                    isLoading = false,
                    isLoadingMore = false,
                    hasMore = page.cursor != null,
                    error = null,
                )
            } catch (e: Exception) {
                Timber.e(e, "Failed to load following")
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    error = "Failed to load following: ${e.message}",
                )
            }
        }
    }

    fun toggleFollow(user: ProfileView) {
        viewModelScope.launch {
            try {
                if (user.isFollowing) {
                    val followUri = user.followUri ?: return@launch
                    profileRepository.unfollowUser(followUri).getOrThrow()
                } else {
                    profileRepository.followUser(user.did).getOrThrow()
                }
                val updatedUsers = _uiState.value.users.map { u ->
                    if (u.did == user.did) u.copy(
                        isFollowing = !u.isFollowing,
                        followUri = if (u.isFollowing) null else u.followUri,
                    ) else u
                }
                _uiState.value = _uiState.value.copy(users = updatedUsers)
            } catch (e: Exception) {
                Timber.e(e, "Failed to toggle follow for ${user.did}")
            }
        }
    }
}

package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileDetailed
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfileUiState(
    val profile: ProfileDetailed? = null,
    val posts: List<FeedPost> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val isOwnProfile: Boolean = false,
    val selectedTab: ProfileTab = ProfileTab.POSTS,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
)

enum class ProfileTab(val label: String, val filter: String?) {
    POSTS("Posts", "posts_no_replies"),
    REPLIES("Replies", "posts_with_replies"),
    MEDIA("Media", "posts_with_media"),
    LIKES("Likes", null),
}

@HiltViewModel
class ProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val profileRepository: ProfileRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val did: String = savedStateHandle["did"] ?: ""

    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState: StateFlow<ProfileUiState> = _uiState

    init {
        loadProfile()
    }

    private fun loadProfile() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            profileRepository.getProfile(did)
                .onSuccess { profile ->
                    val myDid = sessionManager.getSession()?.did
                    _uiState.value = _uiState.value.copy(
                        profile = profile,
                        isOwnProfile = profile.did == myDid,
                        isLoading = false,
                    )
                    loadFeed(reset = true)
                }
                .onFailure { e ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = e.message,
                    )
                }
        }
    }

    fun selectTab(tab: ProfileTab) {
        if (tab == _uiState.value.selectedTab) return
        _uiState.value = _uiState.value.copy(
            selectedTab = tab,
            posts = emptyList(),
            cursor = null,
            hasMore = false,
        )
        loadFeed(reset = true)
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoadingMore || !state.hasMore) return
        loadFeed(reset = false)
    }

    private fun loadFeed(reset: Boolean) {
        val tab = _uiState.value.selectedTab
        if (tab == ProfileTab.LIKES) return // likes tab not implemented yet

        viewModelScope.launch {
            val cursor = if (reset) null else _uiState.value.cursor
            _uiState.value = _uiState.value.copy(isLoadingMore = !reset)

            profileRepository.getAuthorFeed(did, tab.filter, cursor)
                .onSuccess { page ->
                    _uiState.value = _uiState.value.copy(
                        posts = if (reset) page.posts else _uiState.value.posts + page.posts,
                        cursor = page.cursor,
                        hasMore = page.hasMore,
                        isLoadingMore = false,
                    )
                }
                .onFailure {
                    _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
        }
    }

    fun toggleFollow() {
        val profile = _uiState.value.profile ?: return
        viewModelScope.launch {
            if (profile.isFollowing) {
                val followUri = profile.followUri ?: return@launch
                profileRepository.unfollowUser(followUri).onSuccess {
                    _uiState.value = _uiState.value.copy(
                        profile = profile.copy(
                            isFollowing = false,
                            followUri = null,
                            followersCount = profile.followersCount - 1,
                        ),
                    )
                }
            } else {
                profileRepository.followUser(profile.did).onSuccess { uri ->
                    _uiState.value = _uiState.value.copy(
                        profile = profile.copy(
                            isFollowing = true,
                            followUri = uri,
                            followersCount = profile.followersCount + 1,
                        ),
                    )
                }
            }
        }
    }
}

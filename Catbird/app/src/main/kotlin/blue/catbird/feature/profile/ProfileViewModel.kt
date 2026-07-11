package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfileUiState(
    val profile: ProfileDetailed? = null,
    val posts: Map<ProfileTab, List<FeedPost>> = emptyMap(),
    val isLoading: Boolean = true,
    val isOwnProfile: Boolean = false,
    val selectedTab: ProfileTab = ProfileTab.POSTS,
    val cursors: Map<ProfileTab, String?> = emptyMap(),
    val hasMore: Map<ProfileTab, Boolean> = emptyMap(),
    val tabLoadStates: Map<ProfileTab, Boolean> = emptyMap(),
    val error: String? = null,
    val knownFollowers: List<ProfileView> = emptyList(),
) {
    val currentPosts: List<FeedPost>
        get() = posts[selectedTab] ?: emptyList()

    val isLoadingMore: Boolean
        get() = tabLoadStates[selectedTab] ?: false

    val tabs: List<ProfileTab>
        get() = if (isOwnProfile) {
            ProfileTab.entries
        } else {
            ProfileTab.entries.filter { it != ProfileTab.LIKES }
        }
}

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
    private var profileJob: Job? = null
    private val feedJobs = mutableMapOf<ProfileTab, Job>()
    private var knownFollowersJob: Job? = null

    init {
        loadProfile()
    }

    private fun loadProfile() {
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            profileRepository.getProfile(did)
                .onSuccess { profile ->
                    val myDid = sessionManager.getSession()?.did
                    val isOwnProfile = profile.did == myDid
                    _uiState.value = _uiState.value.copy(
                        profile = profile,
                        isOwnProfile = isOwnProfile,
                        isLoading = false,
                    )
                    loadFeed(reset = true)
                    if (!isOwnProfile) loadKnownFollowers()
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
        _uiState.value = _uiState.value.copy(selectedTab = tab)
        val tabPosts = _uiState.value.posts[tab]
        if (tabPosts == null) {
            loadFeed(reset = true)
        }
    }

    fun loadMore() {
        val state = _uiState.value
        val tab = state.selectedTab
        val isLoading = state.tabLoadStates[tab] ?: false
        val hasMore = state.hasMore[tab] ?: false
        if (isLoading || !hasMore) return
        loadFeed(reset = false)
    }

    private fun loadFeed(reset: Boolean) {
        val tab = _uiState.value.selectedTab
        val job = feedJobs[tab]
        if (reset) {
            job?.cancel()
        } else if (job?.isActive == true) {
            return
        }

        feedJobs[tab] = viewModelScope.launch {
            val cursor = if (reset) null else _uiState.value.cursors[tab]
            
            _uiState.value = _uiState.value.copy(
                tabLoadStates = _uiState.value.tabLoadStates + (tab to true)
            )

            val result = if (tab == ProfileTab.LIKES) {
                profileRepository.getActorLikes(did, cursor, _uiState.value.isOwnProfile)
            } else {
                profileRepository.getAuthorFeed(did, tab.filter, cursor)
            }

            result
                .onSuccess { page ->
                    val existingPosts = _uiState.value.posts[tab] ?: emptyList()
                    _uiState.value = _uiState.value.copy(
                        posts = _uiState.value.posts + (tab to (if (reset) page.posts else existingPosts + page.posts)),
                        cursors = _uiState.value.cursors + (tab to page.cursor),
                        hasMore = _uiState.value.hasMore + (tab to page.hasMore),
                        tabLoadStates = _uiState.value.tabLoadStates + (tab to false),
                    )
                }
                .onFailure {
                    _uiState.value = _uiState.value.copy(
                        tabLoadStates = _uiState.value.tabLoadStates + (tab to false)
                    )
                }
        }
    }

    private fun loadKnownFollowers() {
        if (knownFollowersJob?.isActive == true) return
        knownFollowersJob = viewModelScope.launch {
            profileRepository.getKnownFollowers(did, cursor = null)
                .onSuccess { page ->
                    _uiState.value = _uiState.value.copy(knownFollowers = page.profiles)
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

    fun toggleMute() {
        val profile = _uiState.value.profile ?: return
        viewModelScope.launch {
            if (profile.isMuted) {
                profileRepository.unmuteUser(profile.did).onSuccess {
                    _uiState.value = _uiState.value.copy(profile = profile.copy(isMuted = false))
                }
            } else {
                profileRepository.muteUser(profile.did).onSuccess {
                    _uiState.value = _uiState.value.copy(profile = profile.copy(isMuted = true))
                }
            }
        }
    }

    fun toggleBlock() {
        val profile = _uiState.value.profile ?: return
        viewModelScope.launch {
            if (profile.isBlocked) {
                val blockUri = profile.blockUri ?: return@launch
                profileRepository.unblockUser(blockUri).onSuccess {
                    _uiState.value = _uiState.value.copy(
                        profile = profile.copy(isBlocked = false, blockUri = null),
                    )
                }
            } else {
                profileRepository.blockUser(profile.did).onSuccess { blockUri ->
                    _uiState.value = _uiState.value.copy(
                        profile = profile.copy(isBlocked = true, blockUri = blockUri),
                    )
                }
            }
        }
    }
}

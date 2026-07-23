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
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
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
    private val postInteractionService: PostInteractionService,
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
        val wasFollowing = profile.isFollowing
        val followUri = profile.followUri
        val profileDid = profile.did
        viewModelScope.launch {
            if (wasFollowing) {
                if (followUri == null) return@launch
                profileRepository.unfollowUser(followUri).onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile?.copy(
                                isFollowing = false,
                                followUri = null,
                                followersCount = (state.profile.followersCount - 1).coerceAtLeast(0),
                            )
                        )
                    }
                }
            } else {
                profileRepository.followUser(profileDid).onSuccess { uri ->
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile?.copy(
                                isFollowing = true,
                                followUri = uri,
                                followersCount = state.profile.followersCount + 1,
                            )
                        )
                    }
                }
            }
        }
    }

    fun toggleMute() {
        val profile = _uiState.value.profile ?: return
        val wasMuted = profile.isMuted
        val profileDid = profile.did
        viewModelScope.launch {
            if (wasMuted) {
                profileRepository.unmuteUser(profileDid).onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile?.copy(isMuted = false)
                        )
                    }
                }
            } else {
                profileRepository.muteUser(profileDid).onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile?.copy(isMuted = true)
                        )
                    }
                }
            }
        }
    }

    fun toggleBlock() {
        val profile = _uiState.value.profile ?: return
        val wasBlocked = profile.isBlocked
        val blockUri = profile.blockUri
        val profileDid = profile.did
        viewModelScope.launch {
            if (wasBlocked) {
                if (blockUri == null) return@launch
                profileRepository.unblockUser(blockUri).onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile?.copy(isBlocked = false, blockUri = null)
                        )
                    }
                }
            } else {
                profileRepository.blockUser(profileDid).onSuccess { uri ->
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile?.copy(isBlocked = true, blockUri = uri)
                        )
                    }
                }
            }
        }
    }

    fun toggleLike(postUri: String) {
        val post = _uiState.value.posts.values.flatten().firstOrNull { it.uri == postUri } ?: return

        val wasLiked = post.likeUri != null
        val newLikeUri = if (wasLiked) null else "optimistic_temp_uri"
        val newLikeCount = if (wasLiked) (post.likeCount - 1).coerceAtLeast(0) else post.likeCount + 1

        val updatedPost = post.copy(
            likeUri = newLikeUri,
            likeCount = newLikeCount
        )

        _uiState.update { state ->
            val updatedPostsMap = state.posts.mapValues { (_, list) ->
                list.map { if (it.uri == post.uri) updatedPost else it }
            }
            state.copy(posts = updatedPostsMap)
        }

        viewModelScope.launch {
            val result = if (wasLiked) {
                postInteractionService.unlike(post.likeUri!!).map { "" }
            } else {
                postInteractionService.like(post.uri, post.cid)
            }

            result.onSuccess { uriString ->
                if (!wasLiked) {
                    _uiState.update { state ->
                        val finalPostsMap = state.posts.mapValues { (_, list) ->
                            list.map { if (it.uri == post.uri) it.copy(likeUri = uriString) else it }
                        }
                        state.copy(posts = finalPostsMap)
                    }
                }
            }.onFailure { error ->
                _uiState.update { state ->
                    val rollbackPostsMap = state.posts.mapValues { (_, list) ->
                        list.map { currentPost ->
                            if (currentPost.uri == post.uri) {
                                if (wasLiked) {
                                    currentPost.copy(
                                        likeUri = post.likeUri,
                                        likeCount = currentPost.likeCount + 1
                                    )
                                } else {
                                    currentPost.copy(
                                        likeUri = null,
                                        likeCount = (currentPost.likeCount - 1).coerceAtLeast(0)
                                    )
                                }
                            } else {
                                currentPost
                            }
                        }
                    }
                    state.copy(
                        posts = rollbackPostsMap,
                        error = error.message ?: "Failed to update like status"
                    )
                }
            }
        }
    }

    fun toggleRepost(postUri: String) {
        val post = _uiState.value.posts.values.flatten().firstOrNull { it.uri == postUri } ?: return

        val wasReposted = post.repostUri != null
        val newRepostUri = if (wasReposted) null else "optimistic_temp_uri"
        val newRepostCount = if (wasReposted) (post.repostCount - 1).coerceAtLeast(0) else post.repostCount + 1

        val updatedPost = post.copy(
            repostUri = newRepostUri,
            repostCount = newRepostCount
        )

        _uiState.update { state ->
            val updatedPostsMap = state.posts.mapValues { (_, list) ->
                list.map { if (it.uri == post.uri) updatedPost else it }
            }
            state.copy(posts = updatedPostsMap)
        }

        viewModelScope.launch {
            val result = if (wasReposted) {
                postInteractionService.unrepost(post.repostUri!!).map { "" }
            } else {
                postInteractionService.repost(post.uri, post.cid)
            }

            result.onSuccess { uriString ->
                if (!wasReposted) {
                    _uiState.update { state ->
                        val finalPostsMap = state.posts.mapValues { (_, list) ->
                            list.map { if (it.uri == post.uri) it.copy(repostUri = uriString) else it }
                        }
                        state.copy(posts = finalPostsMap)
                    }
                }
            }.onFailure { error ->
                _uiState.update { state ->
                    val rollbackPostsMap = state.posts.mapValues { (_, list) ->
                        list.map { currentPost ->
                            if (currentPost.uri == post.uri) {
                                if (wasReposted) {
                                    currentPost.copy(
                                        repostUri = post.repostUri,
                                        repostCount = currentPost.repostCount + 1
                                    )
                                } else {
                                    currentPost.copy(
                                        repostUri = null,
                                        repostCount = (currentPost.repostCount - 1).coerceAtLeast(0)
                                    )
                                }
                            } else {
                                currentPost
                            }
                        }
                    }
                    state.copy(
                        posts = rollbackPostsMap,
                        error = error.message ?: "Failed to update repost status"
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }
}

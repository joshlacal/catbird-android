package blue.catbird.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.FeedRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedState
import blue.catbird.domain.model.SavedFeed
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FeedUiState(
    val posts: List<FeedPost> = emptyList(),
    val feedName: String = "Following",
    val feedUri: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val cursor: String? = null,
    val savedFeeds: List<SavedFeed> = emptyList(),
    val userAvatarUrl: String? = null,
)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val profileRepository: ProfileRepository,
    private val atProtoClient: ATProtoClient,
    private val postInteractionService: PostInteractionService,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState
    private var feedJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        loadFeed(null)
        loadSavedFeeds()
        loadUserAvatar()
    }

    fun loadFeed(feedUri: String?, feedName: String = "Following") {
        feedJob?.cancel()
        loadMoreJob?.cancel()
        feedJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                feedUri = feedUri, feedName = feedName, isLoading = true, error = null,
            )
            val flow = if (feedUri != null) {
                feedRepository.getCustomFeed(feedUri)
            } else {
                feedRepository.getTimeline()
            }
            flow.collect { state ->
                when (state) {
                    is FeedState.Loading ->
                        _uiState.value = _uiState.value.copy(isLoading = true)
                    is FeedState.Success ->
                        _uiState.value = _uiState.value.copy(
                            posts = state.posts,
                            cursor = state.cursor,
                            isLoading = false,
                        )
                    is FeedState.Error ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false, error = state.message,
                        )
                }
            }
        }
    }

    fun refresh() {
        loadFeed(_uiState.value.feedUri, _uiState.value.feedName)
    }

    fun loadMore() {
        val current = _uiState.value
        val cursor = current.cursor ?: return
        if (current.isLoadingMore) return
        if (loadMoreJob?.isActive == true) return

        loadMoreJob = viewModelScope.launch {
            _uiState.value = current.copy(isLoadingMore = true)
            val flow = if (current.feedUri != null) {
                feedRepository.getCustomFeed(current.feedUri, cursor)
            } else {
                feedRepository.getTimeline(cursor)
            }
            flow.collect { state ->
                when (state) {
                    is FeedState.Loading -> {}
                    is FeedState.Success ->
                        _uiState.value = _uiState.value.copy(
                            posts = _uiState.value.posts + state.posts,
                            cursor = state.cursor,
                            isLoadingMore = false,
                        )
                    is FeedState.Error ->
                        _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
            }
        }
    }

    private fun loadSavedFeeds() {
        viewModelScope.launch {
            feedRepository.getSavedFeeds()
                .onSuccess { feeds ->
                    _uiState.value = _uiState.value.copy(savedFeeds = feeds)
                }
        }
    }

    private fun loadUserAvatar() {
        val did = atProtoClient.getDid() ?: return
        viewModelScope.launch {
            profileRepository.getProfile(did)
                .onSuccess { profile ->
                    _uiState.value = _uiState.value.copy(userAvatarUrl = profile.avatarUrl)
                }
        }
    }

    fun toggleLike(post: FeedPost) {
        val currentPosts = _uiState.value.posts
        val postIndex = currentPosts.indexOfFirst { it.uri == post.uri }
        if (postIndex < 0) return

        val wasLiked = post.likeUri != null
        val newLikeUri = if (wasLiked) null else "optimistic_temp_uri"
        val newLikeCount = if (wasLiked) (post.likeCount - 1).coerceAtLeast(0) else post.likeCount + 1

        val updatedPost = post.copy(
            likeUri = newLikeUri,
            likeCount = newLikeCount
        )

        // Apply optimistic update
        _uiState.value = _uiState.value.copy(
            posts = currentPosts.map { if (it.uri == post.uri) updatedPost else it }
        )

        viewModelScope.launch {
            val result = if (wasLiked) {
                postInteractionService.unlike(post.likeUri!!).map { "" }
            } else {
                postInteractionService.like(post.uri, post.cid)
            }

            result.onSuccess { uriString ->
                if (!wasLiked) {
                    _uiState.value = _uiState.value.copy(
                        posts = _uiState.value.posts.map {
                            if (it.uri == post.uri) it.copy(likeUri = uriString) else it
                        }
                    )
                }
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    posts = _uiState.value.posts.map { if (it.uri == post.uri) post else it },
                    error = error.message ?: "Failed to update like status"
                )
            }
        }
    }

    fun toggleRepost(post: FeedPost) {
        val currentPosts = _uiState.value.posts
        val postIndex = currentPosts.indexOfFirst { it.uri == post.uri }
        if (postIndex < 0) return

        val wasReposted = post.repostUri != null
        val newRepostUri = if (wasReposted) null else "optimistic_temp_uri"
        val newRepostCount = if (wasReposted) (post.repostCount - 1).coerceAtLeast(0) else post.repostCount + 1

        val updatedPost = post.copy(
            repostUri = newRepostUri,
            repostCount = newRepostCount
        )

        // Apply optimistic update
        _uiState.value = _uiState.value.copy(
            posts = currentPosts.map { if (it.uri == post.uri) updatedPost else it }
        )

        viewModelScope.launch {
            val result = if (wasReposted) {
                postInteractionService.unrepost(post.repostUri!!).map { "" }
            } else {
                postInteractionService.repost(post.uri, post.cid)
            }

            result.onSuccess { uriString ->
                if (!wasReposted) {
                    _uiState.value = _uiState.value.copy(
                        posts = _uiState.value.posts.map {
                            if (it.uri == post.uri) it.copy(repostUri = uriString) else it
                        }
                    )
                }
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    posts = _uiState.value.posts.map { if (it.uri == post.uri) post else it },
                    error = error.message ?: "Failed to update repost status"
                )
            }
        }
    }
}

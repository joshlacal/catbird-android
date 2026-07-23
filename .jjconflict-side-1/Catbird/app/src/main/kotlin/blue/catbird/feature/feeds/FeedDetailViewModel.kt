package blue.catbird.feature.feeds

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedState
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class FeedDetailUiState(
    val posts: List<FeedPost> = emptyList(),
    val generator: AppBskyFeedDefsGeneratorView? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val cursor: String? = null,
)

@HiltViewModel
class FeedDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val feedRepository: FeedRepository,
    private val postInteractionService: PostInteractionService,
) : ViewModel() {

    val feedUri: String = savedStateHandle.get<String>("feedUri") ?: ""

    private val _uiState = MutableStateFlow(FeedDetailUiState())
    val uiState: StateFlow<FeedDetailUiState> = _uiState

    private var feedJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        if (feedUri.isNotEmpty()) {
            loadFeed()
        } else {
            _uiState.value = FeedDetailUiState(error = "No feed URI provided")
        }
    }

    fun loadFeed() {
        feedJob?.cancel()
        loadMoreJob?.cancel()
        feedJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)

            // Load feed generator metadata in parallel
            launch {
                feedRepository.getFeedGenerator(feedUri)
                    .onSuccess { generator ->
                        _uiState.value = _uiState.value.copy(generator = generator)
                    }
                    .onFailure { error ->
                        // We can still try to display the posts even if metadata load fails,
                        // but if posts also fail, the main error will be set by the flow collection.
                        Timber.e(error, "Failed to load feed generator metadata")
                    }
            }

            feedRepository.getCustomFeed(feedUri).collect { state ->
                when (state) {
                    is FeedState.Loading -> {
                        _uiState.value = _uiState.value.copy(isLoading = true)
                    }
                    is FeedState.Success -> {
                        _uiState.value = _uiState.value.copy(
                            posts = state.posts,
                            cursor = state.cursor,
                            isLoading = false,
                        )
                    }
                    is FeedState.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            error = state.message,
                        )
                    }
                }
            }
        }
    }

    fun refresh() {
        loadFeed()
    }

    fun loadMore() {
        val current = _uiState.value
        val cursor = current.cursor ?: return
        if (current.isLoadingMore) return
        if (loadMoreJob?.isActive == true) return

        loadMoreJob = viewModelScope.launch {
            _uiState.value = current.copy(isLoadingMore = true)
            feedRepository.getCustomFeed(feedUri, cursor).collect { state ->
                when (state) {
                    is FeedState.Loading -> {}
                    is FeedState.Success -> {
                        _uiState.value = _uiState.value.copy(
                            posts = _uiState.value.posts + state.posts,
                            cursor = state.cursor,
                            isLoadingMore = false,
                        )
                    }
                    is FeedState.Error -> {
                        _uiState.value = _uiState.value.copy(isLoadingMore = false)
                    }
                }
            }
        }
    }

    /**
     * Toggles the like state of the post identified by [postUri].
     *
     * Takes a URI (not a [FeedPost]) so we always resolve the *current* post
     * from state rather than a snapshot the caller captured earlier. A memoized
     * Compose lambda can otherwise close over a stale post from before the
     * previous toggle, making [wasLiked] read false when the post is already
     * liked — which would create a duplicate like record on the PDS instead of
     * unliking (QA: repeated heart taps kept incrementing the like count).
     */
    fun toggleLike(postUri: String) {
        val currentPosts = _uiState.value.posts
        val post = currentPosts.firstOrNull { it.uri == postUri } ?: return

        val wasLiked = post.likeUri != null
        val newLikeUri = if (wasLiked) null else "optimistic_temp_uri"
        val newLikeCount = if (wasLiked) (post.likeCount - 1).coerceAtLeast(0) else post.likeCount + 1

        val updatedPost = post.copy(
            likeUri = newLikeUri,
            likeCount = newLikeCount
        )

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

    /** Toggles repost state for [postUri]; resolves the live post — see [toggleLike]. */
    fun toggleRepost(postUri: String) {
        val currentPosts = _uiState.value.posts
        val post = currentPosts.firstOrNull { it.uri == postUri } ?: return

        val wasReposted = post.repostUri != null
        val newRepostUri = if (wasReposted) null else "optimistic_temp_uri"
        val newRepostCount = if (wasReposted) (post.repostCount - 1).coerceAtLeast(0) else post.repostCount + 1

        val updatedPost = post.copy(
            repostUri = newRepostUri,
            repostCount = newRepostCount
        )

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

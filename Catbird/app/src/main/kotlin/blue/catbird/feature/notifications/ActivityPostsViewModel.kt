package blue.catbird.feature.notifications

import blue.catbird.domain.model.adjustDisplayCount
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.toFeedPost
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.getPosts
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.net.URLDecoder
import javax.inject.Inject

data class ActivityPostsUiState(
    val posts: List<FeedPost> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ActivityPostsViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val atProtoClient: ATProtoClient,
        private val postInteractionService: PostInteractionService,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(ActivityPostsUiState())
        val uiState: StateFlow<ActivityPostsUiState> = _uiState.asStateFlow()

        private val postUris: List<String>

        init {
            val rawPosts = savedStateHandle.get<String>("posts") ?: ""
            val decoded = runCatching { URLDecoder.decode(rawPosts, "UTF-8") }.getOrDefault(rawPosts)
            postUris = decoded.split(",").map { it.trim() }.filter { it.isNotBlank() }
            loadPosts()
        }

        fun refresh() {
            loadPosts(isRefresh = true)
        }

        fun loadPosts(isRefresh: Boolean = false) {
            if (postUris.isEmpty()) {
                _uiState.value = ActivityPostsUiState(posts = emptyList(), isLoading = false, isRefreshing = false, error = null)
                return
            }

            viewModelScope.launch {
                _uiState.update { it.copy(isLoading = !isRefresh, isRefreshing = isRefresh, error = null) }
                val postMap = mutableMapOf<String, FeedPost>()

                try {
                    for (chunk in postUris.chunked(25)) {
                        val response =
                            atProtoClient.app.bsky.feed.getPosts(
                                AppBskyFeedGetPostsParameters(uris = chunk.map { ATProtocolURI(it) }),
                            )
                        response.data?.posts?.forEach { postView ->
                            val domainPost = postView.toFeedPost(includeAuthorModeration = true)
                            if (domainPost != null) {
                                postMap[postView.uri.value] = domainPost
                            }
                        }
                    }

                    val orderedPosts = postUris.mapNotNull { postMap[it] }
                    _uiState.update {
                        it.copy(
                            posts = orderedPosts,
                            isLoading = false,
                            isRefreshing = false,
                            error = null,
                        )
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Failed to load activity posts")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't load posts",
                            fallbackMessage = "We couldn't load these posts right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = mapped.message,
                        )
                    }
                }
            }
        }

        fun toggleLike(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleLike(post)
                _uiState.update { state ->
                    val updated =
                        state.posts.map { p ->
                            if (p.uri == post.uri) {
                                val wasLiked = p.isLiked
                                p.copy(
                                    isLiked = !wasLiked,
                                    likeCount = if (wasLiked) (p.likeCount - 1).coerceAtLeast(0) else p.likeCount.adjustDisplayCount(1),
                                    likeUri = if (wasLiked) null else "pending-like-uri",
                                )
                            } else {
                                p
                            }
                        }
                    state.copy(posts = updated)
                }
            }
        }

        fun toggleRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepost(post)
                _uiState.update { state ->
                    val updated =
                        state.posts.map { p ->
                            if (p.uri == post.uri) {
                                val wasReposted = p.isReposted
                                p.copy(
                                    isReposted = !wasReposted,
                                    repostCount =
                                        if (wasReposted) {
                                            (p.repostCount - 1).coerceAtLeast(0)
                                        } else {
                                            p.repostCount.adjustDisplayCount(1)
                                        },
                                    repostUri = if (wasReposted) null else "pending-repost-uri",
                                )
                            } else {
                                p
                            }
                        }
                    state.copy(posts = updated)
                }
            }
        }

        fun toggleBookmark(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleBookmark(post)
                _uiState.update { state ->
                    val updated =
                        state.posts.map { p ->
                            if (p.uri == post.uri) {
                                p.copy(isBookmarked = !p.isBookmarked)
                            } else {
                                p
                            }
                        }
                    state.copy(posts = updated)
                }
            }
        }
    }

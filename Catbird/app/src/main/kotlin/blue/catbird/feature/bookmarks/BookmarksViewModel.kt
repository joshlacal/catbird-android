package blue.catbird.feature.bookmarks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.data.repository.toDomainModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class BookmarksUiState(
    val posts: List<FeedPost> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class BookmarksViewModel @Inject constructor(
    private val bookmarkRepository: BookmarkRepository,
    private val atProtoClient: ATProtoClient,
    private val postInteractionService: PostInteractionService
) : ViewModel() {

    private val _uiState = MutableStateFlow(BookmarksUiState())
    val uiState: StateFlow<BookmarksUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            bookmarkRepository.bookmarks().collectLatest { bookmarks ->
                if (bookmarks.isEmpty()) {
                    _uiState.update { it.copy(posts = emptyList(), isLoading = false, error = null) }
                    return@collectLatest
                }

                _uiState.update { it.copy(isLoading = true, error = null) }
                val hydrated = mutableMapOf<String, FeedPost>()

                try {
                    bookmarks.map { it.postUri }.chunked(25).forEach { chunk ->
                        val response = atProtoClient.app.bsky.feed.getPosts(
                            AppBskyFeedGetPostsParameters(
                                uris = chunk.map { ATProtocolURI(it) }
                            )
                        )
                        if (response.responseCode in 200..299) {
                            response.data?.posts?.forEach { post ->
                                post.toDomainModel()?.let { feedPost ->
                                    hydrated[feedPost.uri] = feedPost
                                }
                            }
                        } else {
                            Timber.w("Failed to fetch bookmarks chunk (HTTP %d)", response.responseCode)
                        }
                    }

                    val sortedPosts = bookmarks.mapNotNull { hydrated[it.postUri] }
                    _uiState.update { it.copy(posts = sortedPosts, isLoading = false) }
                } catch (e: Exception) {
                    Timber.e(e, "Error loading bookmarks")
                    _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to load bookmarks") }
                }
            }
        }
    }

    fun removeBookmark(uri: String) {
        viewModelScope.launch {
            bookmarkRepository.remove(uri)
        }
    }

    fun toggleLike(post: FeedPost) {
        val containsPost = _uiState.value.posts.any { it.uri == post.uri }
        if (!containsPost) return

        val wasLiked = post.likeUri != null
        val newLikeUri = if (wasLiked) null else "optimistic_temp_uri"
        val newLikeCount = if (wasLiked) (post.likeCount - 1).coerceAtLeast(0) else post.likeCount + 1

        val updatedPost = post.copy(
            likeUri = newLikeUri,
            likeCount = newLikeCount
        )

        _uiState.update { state ->
            state.copy(
                posts = state.posts.map { if (it.uri == post.uri) updatedPost else it }
            )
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
                        state.copy(
                            posts = state.posts.map {
                                if (it.uri == post.uri) it.copy(likeUri = uriString) else it
                            }
                        )
                    }
                }
            }.onFailure { error ->
                _uiState.update { state ->
                    val rollbackPosts = state.posts.map { currentPost ->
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
                    state.copy(
                        posts = rollbackPosts,
                        error = error.message ?: "Failed to update like status"
                    )
                }
            }
        }
    }

    fun toggleRepost(post: FeedPost) {
        val containsPost = _uiState.value.posts.any { it.uri == post.uri }
        if (!containsPost) return

        val wasReposted = post.repostUri != null
        val newRepostUri = if (wasReposted) null else "optimistic_temp_uri"
        val newRepostCount = if (wasReposted) (post.repostCount - 1).coerceAtLeast(0) else post.repostCount + 1

        val updatedPost = post.copy(
            repostUri = newRepostUri,
            repostCount = newRepostCount
        )

        _uiState.update { state ->
            state.copy(
                posts = state.posts.map { if (it.uri == post.uri) updatedPost else it }
            )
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
                        state.copy(
                            posts = state.posts.map {
                                if (it.uri == post.uri) it.copy(repostUri = uriString) else it
                            }
                        )
                    }
                }
            }.onFailure { error ->
                _uiState.update { state ->
                    val rollbackPosts = state.posts.map { currentPost ->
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
                    state.copy(
                        posts = rollbackPosts,
                        error = error.message ?: "Failed to update repost status"
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}

internal fun AppBskyFeedDefsPostView.toDomainModel(): FeedPost? {
    return try {
        FeedPost(
            uri = uri.value,
            cid = cid.value,
            author = author.toDomainModel(),
            text = record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: "",
            indexedAt = indexedAt.value,
            replyCount = replyCount ?: 0,
            repostCount = repostCount ?: 0,
            likeCount = likeCount ?: 0,
            quoteCount = quoteCount ?: 0,
            isLiked = viewer?.like != null,
            isReposted = viewer?.repost != null,
            isBookmarked = viewer?.bookmarked == true,
            likeUri = viewer?.like?.value,
            repostUri = viewer?.repost?.value,
            embed = embed?.toDomainModel(),
            labels = labels?.map { it.`val` } ?: emptyList(),
            reason = null,
            reply = null,
        )
    } catch (e: Exception) {
        Timber.e(e, "Failed to map PostView")
        null
    }
}

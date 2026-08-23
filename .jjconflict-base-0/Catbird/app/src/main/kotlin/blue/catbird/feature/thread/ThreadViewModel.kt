package blue.catbird.feature.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.net.URLDecoder
import javax.inject.Inject

data class ReplySlice(
    val replies: List<ThreadItemV2>,
    val hasMoreReplies: Boolean = false,
    val moreRepliesCount: Int = 0,
    val continueThreadUri: String? = null,
)

data class ThreadUiState(
    val parents: List<ThreadItemV2> = emptyList(),
    val root: ThreadItemV2? = null,
    val replySlices: List<ReplySlice> = emptyList(),
    val hasOtherReplies: Boolean = false,
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ThreadViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val threadRepository: ThreadRepository,
    private val postInteractionService: PostInteractionService,
    private val bookmarkRepository: BookmarkRepository,
    private val profileRepository: ProfileRepository,
) : ViewModel() {

    private val postUri: String = URLDecoder.decode(
        savedStateHandle["postUri"] ?: "",
        "UTF-8",
    )

    private val _uiState = MutableStateFlow(ThreadUiState())
    val uiState: StateFlow<ThreadUiState> = _uiState

    init {
        loadThread()
    }

    private fun loadThread() {
        viewModelScope.launch {
            _uiState.value = ThreadUiState(isLoading = true)
            threadRepository.getThreadV2(postUri, above = true, below = 10)
                .onSuccess { thread ->
                    val anchorIdx = thread.items.indexOfFirst { it.uri == postUri }
                        .takeIf { it >= 0 } ?: thread.items.indexOfFirst { it.depth == 0 }
                            .takeIf { it >= 0 } ?: 0

                    val parents = thread.items.subList(0, anchorIdx)
                    val root = thread.items.getOrNull(anchorIdx)
                    val rawReplies = if (anchorIdx < thread.items.lastIndex) {
                        thread.items.subList(anchorIdx + 1, thread.items.size)
                    } else {
                        emptyList()
                    }

                    _uiState.value = ThreadUiState(
                        parents = parents,
                        root = root,
                        replySlices = buildReplySlices(rawReplies),
                        hasOtherReplies = thread.hasOtherReplies,
                        isLoading = false,
                    )
                }
                .onFailure { e ->
                    _uiState.value = ThreadUiState(
                        isLoading = false,
                        error = e.message ?: "Failed to load thread",
                    )
                }
        }
    }

    fun loadOtherReplies() {
        viewModelScope.launch {
            threadRepository.getThreadOtherV2(postUri)
                .onSuccess { otherItems ->
                    val current = _uiState.value
                    _uiState.value = current.copy(
                        replySlices = current.replySlices + buildReplySlices(otherItems),
                        hasOtherReplies = false,
                    )
                }
        }
    }

    fun toggleLike(post: AppBskyFeedDefsPostView) {
        val postUri = post.uri.value
        val wasLiked = post.viewer?.like != null
        val originalLikeUri = post.viewer?.like
        val originalLikeCount = post.likeCount ?: 0

        val newLikeUri = if (wasLiked) null else ATProtocolURI("optimistic_temp_uri")
        val newLikeCount = if (wasLiked) (originalLikeCount - 1).coerceAtLeast(0) else originalLikeCount + 1

        val updatedViewer = (post.viewer ?: AppBskyFeedDefsViewerState()).copy(like = newLikeUri)

        updatePostInState(postUri) {
            it.copy(
                viewer = updatedViewer,
                likeCount = newLikeCount
            )
        }

        viewModelScope.launch {
            val result = if (wasLiked) {
                postInteractionService.unlike(originalLikeUri!!.value).map { "" }
            } else {
                postInteractionService.like(postUri, post.cid.value)
            }

            result.onSuccess { uriString ->
                if (!wasLiked) {
                    val actualLikeUri = ATProtocolURI(uriString)
                    updatePostInState(postUri) {
                        it.copy(
                            viewer = (it.viewer ?: AppBskyFeedDefsViewerState()).copy(like = actualLikeUri)
                        )
                    }
                }
            }.onFailure { error ->
                updatePostInState(postUri) {
                    it.copy(
                        viewer = (it.viewer ?: AppBskyFeedDefsViewerState()).copy(like = originalLikeUri),
                        likeCount = originalLikeCount
                    )
                }
                _uiState.value = _uiState.value.copy(
                    error = error.message ?: "Failed to update like status"
                )
            }
        }
    }

    fun toggleRepost(post: AppBskyFeedDefsPostView) {
        val postUri = post.uri.value
        val wasReposted = post.viewer?.repost != null
        val originalRepostUri = post.viewer?.repost
        val originalRepostCount = post.repostCount ?: 0

        val newRepostUri = if (wasReposted) null else ATProtocolURI("optimistic_temp_uri")
        val newRepostCount = if (wasReposted) (originalRepostCount - 1).coerceAtLeast(0) else originalRepostCount + 1

        val updatedViewer = (post.viewer ?: AppBskyFeedDefsViewerState()).copy(repost = newRepostUri)

        updatePostInState(postUri) {
            it.copy(
                viewer = updatedViewer,
                repostCount = newRepostCount
            )
        }

        viewModelScope.launch {
            val result = if (wasReposted) {
                postInteractionService.unrepost(originalRepostUri!!.value).map { "" }
            } else {
                postInteractionService.repost(postUri, post.cid.value)
            }

            result.onSuccess { uriString ->
                if (!wasReposted) {
                    val actualRepostUri = ATProtocolURI(uriString)
                    updatePostInState(postUri) {
                        it.copy(
                            viewer = (it.viewer ?: AppBskyFeedDefsViewerState()).copy(repost = actualRepostUri)
                        )
                    }
                }
            }.onFailure { error ->
                updatePostInState(postUri) {
                    it.copy(
                        viewer = (it.viewer ?: AppBskyFeedDefsViewerState()).copy(repost = originalRepostUri),
                        repostCount = originalRepostCount
                    )
                }
                _uiState.value = _uiState.value.copy(
                    error = error.message ?: "Failed to update repost status"
                )
            }
        }
    }

    fun toggleBookmark(post: AppBskyFeedDefsPostView) {
        val postUri = post.uri.value
        val isBookmarked = post.viewer?.bookmarked == true || bookmarkRepository.getBookmarks().any { it.postUri == postUri }
        if (isBookmarked) {
            bookmarkRepository.remove(postUri)
        } else {
            bookmarkRepository.add(postUri, post.cid.value)
        }
        val updatedViewer = (post.viewer ?: AppBskyFeedDefsViewerState()).copy(
            bookmarked = !isBookmarked
        )
        updatePostInState(postUri) {
            it.copy(viewer = updatedViewer)
        }
    }

    fun muteAuthor(did: String) {
        viewModelScope.launch {
            profileRepository.muteUser(did).onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    error = error.message ?: "Failed to mute author"
                )
            }
        }
    }

    fun blockAuthor(did: String) {
        viewModelScope.launch {
            profileRepository.blockUser(did).onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    error = error.message ?: "Failed to block author"
                )
            }
        }
    }

    private fun updatePostInState(
        postUri: String,
        update: (AppBskyFeedDefsPostView) -> AppBskyFeedDefsPostView
    ) {
        val current = _uiState.value

        val newParents = current.parents.map { parent ->
            if (parent.uri == postUri && parent.post != null) {
                parent.copy(post = update(parent.post))
            } else {
                parent
            }
        }

        val newRoot = if (current.root?.uri == postUri && current.root.post != null) {
            current.root.copy(post = update(current.root.post))
        } else {
            current.root
        }

        val newReplySlices = current.replySlices.map { slice ->
            slice.copy(
                replies = slice.replies.map { reply ->
                    if (reply.uri == postUri && reply.post != null) {
                        reply.copy(post = update(reply.post))
                    } else {
                        reply
                    }
                }
            )
        }

        _uiState.value = current.copy(
            parents = newParents,
            root = newRoot,
            replySlices = newReplySlices
        )
    }

    companion object {
        private const val MAX_CONNECTED_REPLIES = 2

        fun buildReplySlices(replies: List<ThreadItemV2>): List<ReplySlice> {
            if (replies.isEmpty()) return emptyList()

            val slices = mutableListOf<ReplySlice>()
            var i = 0
            while (i < replies.size) {
                val topReply = replies[i]
                // A top-level reply starts a slice; collect connected deeper replies
                val connected = mutableListOf(topReply)
                var j = i + 1
                while (j < replies.size && replies[j].depth > topReply.depth) {
                    connected.add(replies[j])
                    j++
                }

                if (connected.size <= MAX_CONNECTED_REPLIES + 1) {
                    // Small sub-thread — show all
                    slices.add(ReplySlice(replies = connected))
                } else {
                    // Show first MAX_CONNECTED_REPLIES+1 items, then "Continue thread"
                    val shown = connected.take(MAX_CONNECTED_REPLIES + 1)
                    val remaining = connected.size - shown.size
                    slices.add(
                        ReplySlice(
                            replies = shown,
                            hasMoreReplies = true,
                            moreRepliesCount = remaining,
                            continueThreadUri = connected[1].uri,
                        )
                    )
                }
                i = j
            }
            return slices
        }
    }
}

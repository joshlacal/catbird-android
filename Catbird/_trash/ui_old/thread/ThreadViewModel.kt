package blue.catbird.ui.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.ThreadState
import blue.catbird.domain.model.ThreadTree
import blue.catbird.data.repository.ThreadNotFoundException
import blue.catbird.petrel.core.types.ATProtocolURI
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class ThreadUiState(
  val threadState: ThreadState = ThreadState.Loading,
  val isRefreshing: Boolean = false,
)

sealed interface ThreadUiEvent {
  data object Refresh : ThreadUiEvent
  data class ToggleLike(val postUri: String, val currentLikeUri: String?) : ThreadUiEvent
  data class ToggleRepost(val postUri: String, val currentRepostUri: String?) : ThreadUiEvent
}

@HiltViewModel
class ThreadViewModel @Inject constructor(
  savedStateHandle: SavedStateHandle,
  private val threadRepository: ThreadRepository,
) : ViewModel() {

  val postUri: String = savedStateHandle.get<String>("uri")
    ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
    ?: throw IllegalArgumentException("uri is required")

  private val _uiState = MutableStateFlow(ThreadUiState())
  val uiState: StateFlow<ThreadUiState> = _uiState.asStateFlow()

  init {
    loadThread()
  }

  fun onEvent(event: ThreadUiEvent) {
    when (event) {
      is ThreadUiEvent.Refresh -> refresh()
      is ThreadUiEvent.ToggleLike -> toggleLike(event.postUri, event.currentLikeUri)
      is ThreadUiEvent.ToggleRepost -> toggleRepost(event.postUri, event.currentRepostUri)
    }
  }

  private fun loadThread() {
    _uiState.update { it.copy(threadState = ThreadState.Loading) }
    viewModelScope.launch {
      threadRepository.getThread(postUri)
        .onSuccess { tree ->
          _uiState.update { it.copy(threadState = ThreadState.Success(tree)) }
        }
        .onFailure { error ->
          val state = when (error) {
            is ThreadNotFoundException -> ThreadState.NotFound
            else -> ThreadState.Error(error.message ?: "Failed to load thread")
          }
          _uiState.update { it.copy(threadState = state) }
        }
    }
  }

  private fun refresh() {
    _uiState.update { it.copy(isRefreshing = true) }
    viewModelScope.launch {
      threadRepository.getThread(postUri)
        .onSuccess { tree ->
          _uiState.update {
            it.copy(
              threadState = ThreadState.Success(tree),
              isRefreshing = false,
            )
          }
        }
        .onFailure { error ->
          _uiState.update { it.copy(isRefreshing = false) }
          Timber.e(error, "Failed to refresh thread")
        }
    }
  }

  private fun toggleLike(postUri: String, currentLikeUri: String?) {
    // Optimistic update: toggle the like state in the thread tree
    _uiState.update { state ->
      val current = state.threadState
      if (current !is ThreadState.Success) return@update state

      val updatedTree = current.thread.withUpdatedPost(postUri) { post ->
        val viewer = post.viewer
        if (currentLikeUri != null) {
          // Unlike: remove like URI, decrement count
          post.copy(
            viewer = viewer?.copy(like = null),
            likeCount = ((post.likeCount ?: 0) - 1).coerceAtLeast(0),
          )
        } else {
          // Like: set placeholder URI, increment count
          post.copy(
            viewer = viewer?.copy(like = ATProtocolURI("pending")),
            likeCount = (post.likeCount ?: 0) + 1,
          )
        }
      }

      state.copy(threadState = ThreadState.Success(updatedTree))
    }
    // TODO: Call create/delete like record API
  }

  private fun toggleRepost(postUri: String, currentRepostUri: String?) {
    _uiState.update { state ->
      val current = state.threadState
      if (current !is ThreadState.Success) return@update state

      val updatedTree = current.thread.withUpdatedPost(postUri) { post ->
        val viewer = post.viewer
        if (currentRepostUri != null) {
          post.copy(
            viewer = viewer?.copy(repost = null),
            repostCount = ((post.repostCount ?: 0) - 1).coerceAtLeast(0),
          )
        } else {
          post.copy(
            viewer = viewer?.copy(repost = ATProtocolURI("pending")),
            repostCount = (post.repostCount ?: 0) + 1,
          )
        }
      }

      state.copy(threadState = ThreadState.Success(updatedTree))
    }
    // TODO: Call create/delete repost record API
  }
}

/**
 * Returns a copy of this [ThreadTree] with the post matching [uri]
 * transformed by [transform].
 */
private fun ThreadTree.withUpdatedPost(
  uri: String,
  transform: (blue.catbird.petrel.generated.AppBskyFeedDefsPostView) -> blue.catbird.petrel.generated.AppBskyFeedDefsPostView,
): ThreadTree {
  fun updateList(posts: List<blue.catbird.domain.model.ThreadPost>) =
    posts.map { tp ->
      if (tp.post.uri.value == uri) tp.copy(post = transform(tp.post)) else tp
    }

  return copy(
    ancestors = updateList(ancestors),
    main = if (main.post.uri.value == uri) main.copy(post = transform(main.post)) else main,
    replies = updateList(replies),
  )
}

package blue.catbird.ui.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.LikeUser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PostLikesUiState(
  val likes: List<LikeUser> = emptyList(),
  val isLoading: Boolean = true,
  val isLoadingMore: Boolean = false,
  val cursor: String? = null,
  val error: String? = null,
)

@HiltViewModel
class PostLikesViewModel @Inject constructor(
  savedStateHandle: SavedStateHandle,
  private val threadRepository: ThreadRepository,
) : ViewModel() {

  val postUri: String = savedStateHandle.get<String>("uri")
    ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
    ?: throw IllegalArgumentException("uri is required")

  private val _uiState = MutableStateFlow(PostLikesUiState())
  val uiState: StateFlow<PostLikesUiState> = _uiState.asStateFlow()

  init {
    loadLikes()
  }

  fun loadLikes() {
    _uiState.update { it.copy(isLoading = true, error = null) }
    viewModelScope.launch {
      threadRepository.getPostLikes(postUri)
        .onSuccess { result ->
          _uiState.update {
            it.copy(
              likes = result.users,
              cursor = result.cursor,
              isLoading = false,
            )
          }
        }
        .onFailure { error ->
          _uiState.update {
            it.copy(
              isLoading = false,
              error = error.message ?: "Failed to load likes",
            )
          }
        }
    }
  }

  fun loadMore() {
    val currentCursor = _uiState.value.cursor ?: return
    if (_uiState.value.isLoadingMore) return

    _uiState.update { it.copy(isLoadingMore = true) }
    viewModelScope.launch {
      threadRepository.getPostLikes(postUri, cursor = currentCursor)
        .onSuccess { result ->
          _uiState.update {
            it.copy(
              likes = it.likes + result.users,
              cursor = result.cursor,
              isLoadingMore = false,
            )
          }
        }
        .onFailure {
          _uiState.update { it.copy(isLoadingMore = false) }
        }
    }
  }
}

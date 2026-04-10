package blue.catbird.ui.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.RepostUser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PostRepostsUiState(
  val reposts: List<RepostUser> = emptyList(),
  val isLoading: Boolean = true,
  val isLoadingMore: Boolean = false,
  val cursor: String? = null,
  val error: String? = null,
)

@HiltViewModel
class PostRepostsViewModel @Inject constructor(
  savedStateHandle: SavedStateHandle,
  private val threadRepository: ThreadRepository,
) : ViewModel() {

  val postUri: String = savedStateHandle.get<String>("uri")
    ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
    ?: throw IllegalArgumentException("uri is required")

  private val _uiState = MutableStateFlow(PostRepostsUiState())
  val uiState: StateFlow<PostRepostsUiState> = _uiState.asStateFlow()

  init {
    loadReposts()
  }

  fun loadReposts() {
    _uiState.update { it.copy(isLoading = true, error = null) }
    viewModelScope.launch {
      threadRepository.getPostReposts(postUri)
        .onSuccess { result ->
          _uiState.update {
            it.copy(
              reposts = result.users,
              cursor = result.cursor,
              isLoading = false,
            )
          }
        }
        .onFailure { error ->
          _uiState.update {
            it.copy(
              isLoading = false,
              error = error.message ?: "Failed to load reposts",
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
      threadRepository.getPostReposts(postUri, cursor = currentCursor)
        .onSuccess { result ->
          _uiState.update {
            it.copy(
              reposts = it.reposts + result.users,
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

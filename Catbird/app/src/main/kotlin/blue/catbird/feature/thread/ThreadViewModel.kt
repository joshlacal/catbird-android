package blue.catbird.feature.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.domain.model.ThreadV2
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.net.URLDecoder
import javax.inject.Inject

data class ThreadUiState(
    val items: List<ThreadItemV2> = emptyList(),
    val anchorIndex: Int = 0,
    val hasOtherReplies: Boolean = false,
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ThreadViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val threadRepository: ThreadRepository,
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
                    // Find the anchor post (depth == 0 and matches our URI, or the first depth==0 post)
                    val anchorIdx = thread.items.indexOfFirst { it.uri == postUri }
                        .takeIf { it >= 0 } ?: thread.items.indexOfFirst { it.depth == 0 }
                            .takeIf { it >= 0 } ?: 0

                    _uiState.value = ThreadUiState(
                        items = thread.items,
                        anchorIndex = anchorIdx,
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
                        items = current.items + otherItems,
                        hasOtherReplies = false,
                    )
                }
        }
    }
}

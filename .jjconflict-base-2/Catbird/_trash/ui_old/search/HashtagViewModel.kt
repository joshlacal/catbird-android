package blue.catbird.ui.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.FeedPost
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class HashtagUiState(
    val tag: String = "",
    val posts: List<FeedPost> = emptyList(),
    val cursor: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class HashtagViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val tag: String = savedStateHandle.get<String>("tag") ?: ""

    private val _uiState = MutableStateFlow(HashtagUiState(tag = tag))
    val uiState: StateFlow<HashtagUiState> = _uiState.asStateFlow()

    init {
        if (tag.isNotEmpty()) loadPosts()
    }

    fun refresh() {
        _uiState.update { it.copy(isRefreshing = true, cursor = null) }
        loadPosts(isRefresh = true)
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoadingMore || state.cursor == null) return
        _uiState.update { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            searchRepository.searchPosts("#${state.tag}", cursor = state.cursor)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            posts = it.posts + results.items,
                            cursor = results.cursor,
                            isLoadingMore = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "HashtagViewModel loadMore failed")
                    _uiState.update { it.copy(isLoadingMore = false) }
                }
        }
    }

    private fun loadPosts(isRefresh: Boolean = false) {
        viewModelScope.launch {
            if (!isRefresh) _uiState.update { it.copy(isLoading = true) }
            searchRepository.searchPosts("#${tag}")
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            posts = results.items,
                            cursor = results.cursor,
                            isLoading = false,
                            isRefreshing = false,
                            error = null,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "HashtagViewModel loadPosts failed")
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = e.message ?: "Failed to load posts",
                        )
                    }
                }
        }
    }
}

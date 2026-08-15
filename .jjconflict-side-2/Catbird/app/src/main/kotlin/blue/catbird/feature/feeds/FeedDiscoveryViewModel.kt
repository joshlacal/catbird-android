package blue.catbird.feature.feeds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.FeedRepository
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FeedDiscoveryUiState(
    val feeds: List<AppBskyFeedDefsGeneratorView> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val cursor: String? = null,
)

@HiltViewModel
class FeedDiscoveryViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeedDiscoveryUiState())
    val uiState: StateFlow<FeedDiscoveryUiState> = _uiState

    init {
        loadFeeds()
    }

    fun loadFeeds() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            feedRepository.getPopularFeedGenerators(limit = 30)
                .onSuccess { (feeds, nextCursor) ->
                    _uiState.value = _uiState.value.copy(
                        feeds = feeds,
                        cursor = nextCursor,
                        isLoading = false,
                    )
                }
                .onFailure { error ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = error.message ?: "Failed to load popular feeds",
                    )
                }
        }
    }

    fun refresh() {
        loadFeeds()
    }

    fun loadMore() {
        val current = _uiState.value
        val nextCursor = current.cursor ?: return
        if (current.isLoadingMore) return

        viewModelScope.launch {
            _uiState.value = current.copy(isLoadingMore = true)
            feedRepository.getPopularFeedGenerators(limit = 30, cursor = nextCursor)
                .onSuccess { (newFeeds, nextCursor) ->
                    _uiState.value = _uiState.value.copy(
                        feeds = _uiState.value.feeds + newFeeds,
                        cursor = nextCursor,
                        isLoadingMore = false,
                    )
                }
                .onFailure { error ->
                    _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
        }
    }
}

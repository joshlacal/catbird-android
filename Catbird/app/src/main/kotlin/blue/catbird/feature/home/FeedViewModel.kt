package blue.catbird.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.FeedRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedState
import blue.catbird.domain.model.SavedFeed
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FeedUiState(
    val posts: List<FeedPost> = emptyList(),
    val feedName: String = "Following",
    val feedUri: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val cursor: String? = null,
    val savedFeeds: List<SavedFeed> = emptyList(),
    val userAvatarUrl: String? = null,
)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val profileRepository: ProfileRepository,
    private val atProtoClient: ATProtoClient,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState
    private var feedJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        loadFeed(null)
        loadSavedFeeds()
        loadUserAvatar()
    }

    fun loadFeed(feedUri: String?, feedName: String = "Following") {
        feedJob?.cancel()
        loadMoreJob?.cancel()
        feedJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                feedUri = feedUri, feedName = feedName, isLoading = true, error = null,
            )
            val flow = if (feedUri != null) {
                feedRepository.getCustomFeed(feedUri)
            } else {
                feedRepository.getTimeline()
            }
            flow.collect { state ->
                when (state) {
                    is FeedState.Loading ->
                        _uiState.value = _uiState.value.copy(isLoading = true)
                    is FeedState.Success ->
                        _uiState.value = _uiState.value.copy(
                            posts = state.posts,
                            cursor = state.cursor,
                            isLoading = false,
                        )
                    is FeedState.Error ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false, error = state.message,
                        )
                }
            }
        }
    }

    fun refresh() {
        loadFeed(_uiState.value.feedUri, _uiState.value.feedName)
    }

    fun loadMore() {
        val current = _uiState.value
        val cursor = current.cursor ?: return
        if (current.isLoadingMore) return
        if (loadMoreJob?.isActive == true) return

        loadMoreJob = viewModelScope.launch {
            _uiState.value = current.copy(isLoadingMore = true)
            val flow = if (current.feedUri != null) {
                feedRepository.getCustomFeed(current.feedUri, cursor)
            } else {
                feedRepository.getTimeline(cursor)
            }
            flow.collect { state ->
                when (state) {
                    is FeedState.Loading -> {}
                    is FeedState.Success ->
                        _uiState.value = _uiState.value.copy(
                            posts = _uiState.value.posts + state.posts,
                            cursor = state.cursor,
                            isLoadingMore = false,
                        )
                    is FeedState.Error ->
                        _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
            }
        }
    }

    private fun loadSavedFeeds() {
        viewModelScope.launch {
            feedRepository.getSavedFeeds()
                .onSuccess { feeds ->
                    _uiState.value = _uiState.value.copy(savedFeeds = feeds)
                }
        }
    }

    private fun loadUserAvatar() {
        val did = atProtoClient.getDid() ?: return
        viewModelScope.launch {
            profileRepository.getProfile(did)
                .onSuccess { profile ->
                    _uiState.value = _uiState.value.copy(userAvatarUrl = profile.avatarUrl)
                }
        }
    }
}

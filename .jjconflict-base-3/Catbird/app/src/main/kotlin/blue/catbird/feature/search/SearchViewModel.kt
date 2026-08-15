package blue.catbird.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SearchTab { TOP, POSTS, PEOPLE, FEEDS }

data class TrendingTopic(
    val topic: String,
    val displayName: String,
    val postCount: Int,
    val category: String?,
)

data class SearchUiState(
    val query: String = "",
    val selectedTab: SearchTab = SearchTab.TOP,
    val posts: List<FeedPost> = emptyList(),
    val people: List<ProfileView> = emptyList(),
    val feeds: List<FeedGenerator> = emptyList(),
    val suggestions: List<ProfileView> = emptyList(),
    val suggestedFeeds: List<FeedGenerator> = emptyList(),
    val trendingTopics: List<TrendingTopic> = emptyList(),
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        loadDiscovery()
    }

    private fun loadDiscovery() {
        viewModelScope.launch {
            searchRepository.getSuggestions()
                .onSuccess { suggestions ->
                    _uiState.value = _uiState.value.copy(suggestions = suggestions)
                }
        }
        viewModelScope.launch {
            searchRepository.getTrendingTopics()
                .onSuccess { topics ->
                    _uiState.value = _uiState.value.copy(trendingTopics = topics)
                }
        }
        viewModelScope.launch {
            searchRepository.getSuggestedFeeds()
                .onSuccess { results ->
                    _uiState.value = _uiState.value.copy(suggestedFeeds = results.items.take(6))
                }
        }
    }

    fun updateQuery(query: String) {
        _uiState.value = _uiState.value.copy(query = query)
        searchJob?.cancel()
        loadMoreJob?.cancel()
        if (query.length < 2) {
            _uiState.value = _uiState.value.copy(
                posts = emptyList(),
                people = emptyList(),
                feeds = emptyList(),
                isSearching = false,
            )
            return
        }
        searchJob = viewModelScope.launch {
            delay(400)
            search(reset = true)
        }
    }

    fun selectTab(tab: SearchTab) {
        if (tab == _uiState.value.selectedTab) return
        _uiState.value = _uiState.value.copy(
            selectedTab = tab,
            posts = emptyList(),
            people = emptyList(),
            feeds = emptyList(),
            cursor = null,
            hasMore = false,
        )
        searchJob?.cancel()
        loadMoreJob?.cancel()
        if (_uiState.value.query.length >= 2) {
            searchJob = viewModelScope.launch { search(reset = true) }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoadingMore || !state.hasMore) return
        if (loadMoreJob?.isActive == true) return
        loadMoreJob = viewModelScope.launch { search(reset = false) }
    }

    fun searchTrend(topic: String) {
        _uiState.value = _uiState.value.copy(query = topic, selectedTab = SearchTab.TOP)
        searchJob?.cancel()
        loadMoreJob?.cancel()
        searchJob = viewModelScope.launch { search(reset = true) }
    }

    private suspend fun search(reset: Boolean) {
        val state = _uiState.value
        val cursor = if (reset) null else state.cursor
        _uiState.value = state.copy(
            isSearching = reset,
            isLoadingMore = !reset,
            error = null,
        )

        when (state.selectedTab) {
            SearchTab.TOP -> {
                searchRepository.searchPosts(state.query, cursor, sort = "top")
                    .onSuccess { results ->
                        _uiState.value = _uiState.value.copy(
                            posts = if (reset) results.items else _uiState.value.posts + results.items,
                            cursor = results.cursor,
                            hasMore = results.hasMore,
                            isSearching = false,
                            isLoadingMore = false,
                        )
                    }
                    .onFailure { e ->
                        _uiState.value = _uiState.value.copy(
                            isSearching = false,
                            isLoadingMore = false,
                            error = e.message,
                        )
                    }
            }
            SearchTab.POSTS -> {
                searchRepository.searchPosts(state.query, cursor, sort = "latest")
                    .onSuccess { results ->
                        _uiState.value = _uiState.value.copy(
                            posts = if (reset) results.items else _uiState.value.posts + results.items,
                            cursor = results.cursor,
                            hasMore = results.hasMore,
                            isSearching = false,
                            isLoadingMore = false,
                        )
                    }
                    .onFailure { e ->
                        _uiState.value = _uiState.value.copy(
                            isSearching = false,
                            isLoadingMore = false,
                            error = e.message,
                        )
                    }
            }
            SearchTab.PEOPLE -> {
                searchRepository.searchActors(state.query, cursor)
                    .onSuccess { results ->
                        _uiState.value = _uiState.value.copy(
                            people = if (reset) results.items else _uiState.value.people + results.items,
                            cursor = results.cursor,
                            hasMore = results.hasMore,
                            isSearching = false,
                            isLoadingMore = false,
                        )
                    }
                    .onFailure { e ->
                        _uiState.value = _uiState.value.copy(
                            isSearching = false,
                            isLoadingMore = false,
                            error = e.message,
                        )
                    }
            }
            SearchTab.FEEDS -> {
                searchRepository.getSuggestedFeeds(cursor)
                    .onSuccess { results ->
                        _uiState.value = _uiState.value.copy(
                            feeds = if (reset) results.items else _uiState.value.feeds + results.items,
                            cursor = results.cursor,
                            hasMore = results.hasMore,
                            isSearching = false,
                            isLoadingMore = false,
                        )
                    }
                    .onFailure { e ->
                        _uiState.value = _uiState.value.copy(
                            isSearching = false,
                            isLoadingMore = false,
                            error = e.message,
                        )
                    }
            }
        }
    }
}

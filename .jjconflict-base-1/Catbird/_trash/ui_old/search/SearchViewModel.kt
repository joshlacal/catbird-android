package blue.catbird.ui.search

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.TypeaheadProfile
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

// ── UI State ─────────────────────────────────────────────────────────────

enum class SearchTab { POSTS, PEOPLE, FEEDS }

data class SearchUiState(
    val query: String = "",
    val isSearchActive: Boolean = false,
    val selectedTab: SearchTab = SearchTab.POSTS,

    // Typeahead
    val typeaheadResults: List<TypeaheadProfile> = emptyList(),
    val isTypeaheadLoading: Boolean = false,

    // Full search results (per tab)
    val posts: List<FeedPost> = emptyList(),
    val postsCursor: String? = null,
    val isPostsLoading: Boolean = false,
    val isPostsLoadingMore: Boolean = false,

    val people: List<ProfileView> = emptyList(),
    val peopleCursor: String? = null,
    val isPeopleLoading: Boolean = false,
    val isPeopleLoadingMore: Boolean = false,

    val feeds: List<FeedGenerator> = emptyList(),
    val feedsCursor: String? = null,
    val isFeedsLoading: Boolean = false,
    val isFeedsLoadingMore: Boolean = false,

    // Discovery
    val suggestedFollows: List<ProfileView> = emptyList(),
    val suggestedFeeds: List<FeedGenerator> = emptyList(),
    val isDiscoveryLoading: Boolean = false,

    // Search history
    val recentSearches: List<String> = emptyList(),

    // Error
    val error: String? = null,

    // Whether a full search has been submitted at least once
    val hasSearched: Boolean = false,
)

@OptIn(FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    companion object {
        private const val TAG = "SearchViewModel"
        private const val PREFS_NAME = "catbird_search_history"
        private const val KEY_RECENT = "recent_searches"
        private const val MAX_HISTORY = 15
        private const val TYPEAHEAD_DEBOUNCE_MS = 300L
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private val queryFlow = MutableStateFlow("")
    private var searchJob: Job? = null

    init {
        loadRecentSearches()
        loadDiscoveryContent()
        setupTypeahead()
    }

    // ── Public actions ───────────────────────────────────────────────────

    fun onQueryChanged(query: String) {
        _uiState.update { it.copy(query = query, hasSearched = false, error = null) }
        queryFlow.value = query
    }

    fun onSearchSubmitted() {
        val query = _uiState.value.query.trim()
        if (query.isEmpty()) return
        saveSearch(query)
        _uiState.update {
            it.copy(
                isSearchActive = true,
                hasSearched = true,
                typeaheadResults = emptyList(),
            )
        }
        executeFullSearch(query)
    }

    fun onTabSelected(tab: SearchTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        // Load tab data if empty and a search has been submitted
        val state = _uiState.value
        if (state.hasSearched) {
            when (tab) {
                SearchTab.POSTS -> if (state.posts.isEmpty() && !state.isPostsLoading) searchPosts(state.query)
                SearchTab.PEOPLE -> if (state.people.isEmpty() && !state.isPeopleLoading) searchPeople(state.query)
                SearchTab.FEEDS -> if (state.feeds.isEmpty() && !state.isFeedsLoading) searchFeeds(state.query)
            }
        }
    }

    fun onClearSearch() {
        searchJob?.cancel()
        _uiState.update {
            SearchUiState(
                recentSearches = it.recentSearches,
                suggestedFollows = it.suggestedFollows,
                suggestedFeeds = it.suggestedFeeds,
            )
        }
        queryFlow.value = ""
    }

    fun onRemoveRecentSearch(query: String) {
        val updated = _uiState.value.recentSearches.filter { it != query }
        _uiState.update { it.copy(recentSearches = updated) }
        prefs.edit().putStringSet(KEY_RECENT, updated.toSet()).apply()
    }

    fun onClearHistory() {
        _uiState.update { it.copy(recentSearches = emptyList()) }
        prefs.edit().remove(KEY_RECENT).apply()
    }

    fun loadMorePosts() {
        val state = _uiState.value
        if (state.isPostsLoadingMore || state.postsCursor == null) return
        _uiState.update { it.copy(isPostsLoadingMore = true) }
        viewModelScope.launch {
            searchRepository.searchPosts(state.query, cursor = state.postsCursor)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            posts = it.posts + results.items,
                            postsCursor = results.cursor,
                            isPostsLoadingMore = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "loadMorePosts failed")
                    _uiState.update { it.copy(isPostsLoadingMore = false) }
                }
        }
    }

    fun loadMorePeople() {
        val state = _uiState.value
        if (state.isPeopleLoadingMore || state.peopleCursor == null) return
        _uiState.update { it.copy(isPeopleLoadingMore = true) }
        viewModelScope.launch {
            searchRepository.searchActors(state.query, cursor = state.peopleCursor)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            people = it.people + results.items,
                            peopleCursor = results.cursor,
                            isPeopleLoadingMore = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "loadMorePeople failed")
                    _uiState.update { it.copy(isPeopleLoadingMore = false) }
                }
        }
    }

    fun loadMoreFeeds() {
        val state = _uiState.value
        if (state.isFeedsLoadingMore || state.feedsCursor == null) return
        _uiState.update { it.copy(isFeedsLoadingMore = true) }
        viewModelScope.launch {
            searchRepository.getSuggestedFeeds(cursor = state.feedsCursor)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            feeds = it.feeds + results.items,
                            feedsCursor = results.cursor,
                            isFeedsLoadingMore = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "loadMoreFeeds failed")
                    _uiState.update { it.copy(isFeedsLoadingMore = false) }
                }
        }
    }

    fun refreshDiscovery() {
        loadDiscoveryContent()
    }

    // ── Private ──────────────────────────────────────────────────────────

    private fun setupTypeahead() {
        queryFlow
            .debounce(TYPEAHEAD_DEBOUNCE_MS)
            .distinctUntilChanged()
            .filter { it.isNotBlank() }
            .onEach { query ->
                _uiState.update { it.copy(isTypeaheadLoading = true) }
                searchRepository.searchActorsTypeahead(query)
                    .onSuccess { profiles ->
                        // Only update if query hasn't changed
                        if (_uiState.value.query == query) {
                            _uiState.update {
                                it.copy(
                                    typeaheadResults = profiles,
                                    isTypeaheadLoading = false,
                                )
                            }
                        }
                    }
                    .onFailure { e ->
                        Timber.e(e, "Typeahead failed for '$query'")
                        _uiState.update { it.copy(isTypeaheadLoading = false) }
                    }
            }
            .launchIn(viewModelScope)
    }

    private fun executeFullSearch(query: String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    posts = emptyList(),
                    people = emptyList(),
                    feeds = emptyList(),
                    postsCursor = null,
                    peopleCursor = null,
                    feedsCursor = null,
                    error = null,
                )
            }
            when (_uiState.value.selectedTab) {
                SearchTab.POSTS -> searchPosts(query)
                SearchTab.PEOPLE -> searchPeople(query)
                SearchTab.FEEDS -> searchFeeds(query)
            }
        }
    }

    private fun searchPosts(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isPostsLoading = true) }
            searchRepository.searchPosts(query)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            posts = results.items,
                            postsCursor = results.cursor,
                            isPostsLoading = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "searchPosts failed")
                    _uiState.update { it.copy(isPostsLoading = false, error = e.message) }
                }
        }
    }

    private fun searchPeople(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isPeopleLoading = true) }
            searchRepository.searchActors(query)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            people = results.items,
                            peopleCursor = results.cursor,
                            isPeopleLoading = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "searchPeople failed")
                    _uiState.update { it.copy(isPeopleLoading = false, error = e.message) }
                }
        }
    }

    private fun searchFeeds(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isFeedsLoading = true) }
            // Feed search uses getSuggestedFeeds; real search could use a custom endpoint
            searchRepository.getSuggestedFeeds()
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            feeds = results.items,
                            feedsCursor = results.cursor,
                            isFeedsLoading = false,
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "searchFeeds failed")
                    _uiState.update { it.copy(isFeedsLoading = false, error = e.message) }
                }
        }
    }

    private fun loadDiscoveryContent() {
        viewModelScope.launch {
            _uiState.update { it.copy(isDiscoveryLoading = true) }
            // Load suggestions and feeds in parallel
            val suggestionsResult = searchRepository.getSuggestions()
            val feedsResult = searchRepository.getSuggestedFeeds()
            _uiState.update {
                it.copy(
                    suggestedFollows = suggestionsResult.getOrDefault(emptyList()),
                    suggestedFeeds = feedsResult.getOrNull()?.items ?: emptyList(),
                    isDiscoveryLoading = false,
                )
            }
        }
    }

    private fun loadRecentSearches() {
        val saved = prefs.getStringSet(KEY_RECENT, emptySet()).orEmpty().toList()
        _uiState.update { it.copy(recentSearches = saved) }
    }

    private fun saveSearch(query: String) {
        val current = _uiState.value.recentSearches.toMutableList()
        current.remove(query)
        current.add(0, query)
        val trimmed = current.take(MAX_HISTORY)
        _uiState.update { it.copy(recentSearches = trimmed) }
        prefs.edit().putStringSet(KEY_RECENT, trimmed.toSet()).apply()
    }
}

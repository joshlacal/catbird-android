package blue.catbird.feature.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchHistoryRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.domain.search.SavedSearch
import blue.catbird.domain.search.SearchFilters
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.net.URLEncoder
import javax.inject.Inject

typealias SearchTab = blue.catbird.domain.search.SearchTab

data class TabPage<T>(
    val items: List<T> = emptyList(),
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: UiError? = null,
    val isFetched: Boolean = false,
    val failedCursor: String? = null,
) {
    val isRefreshing: Boolean get() = isLoading && isFetched
}

data class SearchUiState(
    val query: String = "", // committed query (drives results)
    val inputText: String = "", // live input text (drives typeahead)
    val filters: SearchFilters = SearchFilters(),
    val selectedTab: SearchTab = SearchTab.TOP,
    val visibleTabs: List<SearchTab> =
        listOf(
            SearchTab.TOP,
            SearchTab.LATEST,
            SearchTab.PEOPLE,
            SearchTab.FEEDS,
            SearchTab.STARTER_PACKS,
        ),
    val topPosts: TabPage<FeedPost> = TabPage(),
    val latestPosts: TabPage<FeedPost> = TabPage(),
    val people: TabPage<ProfileView> = TabPage(),
    val feeds: TabPage<FeedGenerator> = TabPage(),
    val starterPacks: TabPage<StarterPackItem> = TabPage(),
    val typeahead: List<TypeaheadProfile> = emptyList(),
    val isTypeaheadLoading: Boolean = false,
    val savedSearches: List<SavedSearch> = emptyList(),
    val termHistory: List<Pair<String, SearchFilters>> = emptyList(),
    val recentProfiles: List<ProfileView> = emptyList(),
    val detectedLanguages: List<String> = emptyList(),
    val fixedAuthor: String? = null,
) {
    val showResults: Boolean
        get() = query.isNotBlank() || !filters.isEmpty() || fixedAuthor != null
}

@HiltViewModel
class SearchViewModel
    @Inject
    constructor(
        private val searchRepository: SearchRepository,
        private val historyRepository: SearchHistoryRepository,
        private val postShadowManager: PostShadowManager,
        private val postInteractionService: PostInteractionService,
        private val profileRepository: ProfileRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val fixedAuthor: String? =
            savedStateHandle.get<String>("fixedAuthor")
                ?: savedStateHandle.get<String>("did")

        private val initialQuery: String = savedStateHandle.get<String>("q") ?: ""
        private val initialTab: SearchTab = parseTab(savedStateHandle.get<String>("tab"))

        private val _uiState =
            MutableStateFlow(
                SearchUiState(
                    query = initialQuery,
                    inputText = initialQuery,
                    filters = if (fixedAuthor != null) SearchFilters(author = fixedAuthor) else SearchFilters(),
                    selectedTab = initialTab,
                    visibleTabs =
                        computeVisibleTabs(
                            if (fixedAuthor !=
                                null
                            ) {
                                SearchFilters(author = fixedAuthor)
                            } else {
                                SearchFilters()
                            },
                            fixedAuthor,
                        ),
                    fixedAuthor = fixedAuthor,
                ),
            )
        val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

        private var typeaheadJob: Job? = null
        private var tabFetchJobs = mutableMapOf<SearchTab, Job>()

        init {
            observeHistory()
            observeShadowRevisions()

            if (_uiState.value.showResults) {
                submitSearch(initialQuery, _uiState.value.filters)
            }
        }

        private fun observeHistory() {
            if (fixedAuthor == null) {
                viewModelScope.launch {
                    historyRepository.observeSavedSearches().collect { searches ->
                        _uiState.update { it.copy(savedSearches = searches) }
                    }
                }
                viewModelScope.launch {
                    historyRepository.observeTermHistory().collectLatest { terms ->
                        _uiState.update { it.copy(termHistory = terms) }
                    }
                }
                viewModelScope.launch {
                    historyRepository.observeRecentProfileDids().collectLatest { dids ->
                        val profiles = searchRepository.getProfiles(dids).getOrDefault(emptyList())
                        _uiState.update { it.copy(recentProfiles = profiles) }
                    }
                }
            }
        }

        private fun observeShadowRevisions() {
            viewModelScope.launch {
                postShadowManager.revision.collect {
                    _uiState.update { state ->
                        state.copy(
                            topPosts =
                                state.topPosts.copy(
                                    items = state.topPosts.items.mapNotNull { postShadowManager.mergeInto(it) },
                                ),
                            latestPosts =
                                state.latestPosts.copy(
                                    items = state.latestPosts.items.mapNotNull { postShadowManager.mergeInto(it) },
                                ),
                        )
                    }
                }
            }
        }

        fun toggleLike(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleLike(post)
            }
        }

        fun toggleRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepost(post)
            }
        }

        fun toggleBookmark(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleBookmark(post)
            }
        }

        fun toggleFollow(profile: ProfileView) {
            viewModelScope.launch {
                val wasFollowing = profile.isFollowing
                val prevFollowUri = profile.followUri
                _uiState.update { state ->
                    state.copy(
                        people =
                            state.people.copy(
                                items =
                                    state.people.items.map {
                                        if (it.did == profile.did) {
                                            it.copy(
                                                isFollowing = !wasFollowing,
                                                followUri = if (wasFollowing) null else it.followUri,
                                            )
                                        } else {
                                            it
                                        }
                                    },
                            ),
                    )
                }
                if (wasFollowing) {
                    if (prevFollowUri != null) {
                        profileRepository.unfollowUser(prevFollowUri).onFailure {
                            _uiState.update { state ->
                                state.copy(
                                    people =
                                        state.people.copy(
                                            items =
                                                state.people.items.map {
                                                    if (it.did ==
                                                        profile.did
                                                    ) {
                                                        it.copy(isFollowing = true, followUri = prevFollowUri)
                                                    } else {
                                                        it
                                                    }
                                                },
                                        ),
                                )
                            }
                        }
                    }
                } else {
                    profileRepository.followUser(profile.did).fold(
                        onSuccess = { newUri ->
                            _uiState.update { state ->
                                state.copy(
                                    people =
                                        state.people.copy(
                                            items =
                                                state.people.items.map {
                                                    if (it.did == profile.did) it.copy(isFollowing = true, followUri = newUri) else it
                                                },
                                        ),
                                )
                            }
                        },
                        onFailure = {
                            _uiState.update { state ->
                                state.copy(
                                    people =
                                        state.people.copy(
                                            items =
                                                state.people.items.map {
                                                    if (it.did == profile.did) it.copy(isFollowing = false, followUri = null) else it
                                                },
                                        ),
                                )
                            }
                        },
                    )
                }
            }
        }

        fun updateInput(text: String) {
            _uiState.update { it.copy(inputText = text) }
            typeaheadJob?.cancel()

            if (fixedAuthor != null || text.isBlank()) {
                _uiState.update { it.copy(typeahead = emptyList(), isTypeaheadLoading = false) }
                return
            }

            typeaheadJob =
                viewModelScope.launch {
                    delay(250)
                    _uiState.update { it.copy(isTypeaheadLoading = true) }
                    val result = searchRepository.searchActorsTypeahead(text.trim())
                    currentCoroutineContext().ensureActive()
                    _uiState.update {
                        it.copy(
                            typeahead = result.getOrDefault(emptyList()),
                            isTypeaheadLoading = false,
                        )
                    }
                }
        }

        fun submitSearch(
            text: String = _uiState.value.inputText,
            filters: SearchFilters = _uiState.value.filters,
            tab: SearchTab = _uiState.value.selectedTab,
        ) {
            typeaheadJob?.cancel()
            tabFetchJobs.values.forEach { it.cancel() }
            tabFetchJobs.clear()

            val effectiveFilters = if (fixedAuthor != null) filters.copy(author = fixedAuthor) else filters
            val trimmedQuery = text.trim()
            val visibleTabs = computeVisibleTabs(effectiveFilters, fixedAuthor)
            val selectedTab = if (tab in visibleTabs) tab else SearchTab.TOP

            _uiState.update {
                it.copy(
                    query = trimmedQuery,
                    inputText = trimmedQuery,
                    filters = effectiveFilters,
                    selectedTab = selectedTab,
                    visibleTabs = visibleTabs,
                    topPosts = TabPage(),
                    latestPosts = TabPage(),
                    people = TabPage(),
                    feeds = TabPage(),
                    starterPacks = TabPage(),
                    typeahead = emptyList(),
                    isTypeaheadLoading = false,
                    detectedLanguages = emptyList(),
                )
            }

            if (fixedAuthor == null && (trimmedQuery.isNotEmpty() || !effectiveFilters.isEmpty())) {
                viewModelScope.launch {
                    historyRepository.recordSearch(trimmedQuery, effectiveFilters)
                }
            }

            if (_uiState.value.showResults) {
                fetchTabFirstPage(selectedTab)
            }
        }

        fun applyFilters(filters: SearchFilters) {
            submitSearch(text = _uiState.value.query, filters = filters)
        }

        fun setLanguageFilter(code: String) {
            applyFilters(_uiState.value.filters.copy(lang = code))
        }

        /** Handle suggestions for advanced-search author/mention rows; empty on failure. */
        suspend fun searchActorsTypeahead(query: String): List<TypeaheadProfile> {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return emptyList()
            return searchRepository.searchActorsTypeahead(trimmed).getOrDefault(emptyList())
        }

        /** Explore "Search feeds" / "Search users": start a fresh search scoped to [tab]. */
        fun beginScopedSearch(tab: SearchTab) {
            clearSearch()
            selectTab(tab)
        }

        fun selectTab(tab: SearchTab) {
            if (tab !in _uiState.value.visibleTabs) return
            _uiState.update { it.copy(selectedTab = tab) }

            val page = getPageForTab(tab)
            if (!page.isFetched && !page.isLoading && _uiState.value.showResults) {
                fetchTabFirstPage(tab)
            }
        }

        fun loadMore() {
            val currentTab = _uiState.value.selectedTab
            val page = getPageForTab(currentTab)
            if (!page.canLoadMore) return
            launchTabFetch(currentTab, page.cursor)
        }

        fun refresh() {
            fetchTabFirstPage(_uiState.value.selectedTab)
        }

        fun clearQuery() {
            typeaheadJob?.cancel()
            val state = _uiState.value
            _uiState.update {
                it.copy(
                    query = "",
                    inputText = "",
                    typeahead = emptyList(),
                    isTypeaheadLoading = false,
                )
            }
            if (_uiState.value.showResults) {
                submitSearch(text = "", filters = state.filters, tab = state.selectedTab)
            }
        }

        fun clearFilters() {
            val resetFilters = if (fixedAuthor != null) SearchFilters(author = fixedAuthor) else SearchFilters()
            submitSearch(text = _uiState.value.query, filters = resetFilters, tab = _uiState.value.selectedTab)
        }

        fun clearSearch() {
            typeaheadJob?.cancel()
            tabFetchJobs.values.forEach { it.cancel() }
            tabFetchJobs.clear()

            val resetFilters = if (fixedAuthor != null) SearchFilters(author = fixedAuthor) else SearchFilters()
            val visibleTabs = computeVisibleTabs(resetFilters, fixedAuthor)

            _uiState.update {
                it.copy(
                    query = "",
                    inputText = "",
                    filters = resetFilters,
                    selectedTab = SearchTab.TOP,
                    visibleTabs = visibleTabs,
                    topPosts = TabPage(),
                    latestPosts = TabPage(),
                    people = TabPage(),
                    feeds = TabPage(),
                    starterPacks = TabPage(),
                    typeahead = emptyList(),
                    isTypeaheadLoading = false,
                    detectedLanguages = emptyList(),
                )
            }
        }

        fun saveSearch(name: String) {
            val state = _uiState.value
            viewModelScope.launch {
                historyRepository.save(SavedSearch(name, state.query, state.filters, state.selectedTab, System.currentTimeMillis()))
            }
        }

        fun openSavedSearch(search: SavedSearch) {
            submitSearch(search.query, search.filters, search.tab)
            viewModelScope.launch { historyRepository.markSavedSearchUsed(search.name) }
        }

        fun deleteSavedSearch(search: SavedSearch) {
            viewModelScope.launch { historyRepository.deleteSavedSearch(search.name) }
        }

        fun onHistoryTermClick(entry: Pair<String, SearchFilters>) {
            submitSearch(text = entry.first, filters = entry.second)
        }

        fun onProfileVisited(did: String) {
            if (fixedAuthor == null) {
                viewModelScope.launch {
                    historyRepository.recordProfile(did)
                }
            }
        }

        fun removeHistoryTerm(entry: Pair<String, SearchFilters>) {
            viewModelScope.launch {
                historyRepository.removeSearch(entry.first, entry.second)
            }
        }

        fun removeRecentProfile(did: String) {
            viewModelScope.launch {
                historyRepository.removeProfile(did)
            }
        }

        fun buildShareUrl(): String {
            val state = _uiState.value
            val params = mutableListOf<String>()
            if (state.query.isNotEmpty()) {
                params.add("q=${URLEncoder.encode(state.query, "UTF-8")}")
            }
            val f = state.filters
            f.author?.takeIf { it.isNotBlank() }?.let { params.add("author=${URLEncoder.encode(it, "UTF-8")}") }
            f.mentions?.takeIf { it.isNotBlank() }?.let { params.add("mentions=${URLEncoder.encode(it, "UTF-8")}") }
            f.domain?.takeIf { it.isNotBlank() }?.let { params.add("domain=${URLEncoder.encode(it, "UTF-8")}") }
            f.url?.takeIf { it.isNotBlank() }?.let { params.add("url=${URLEncoder.encode(it, "UTF-8")}") }
            f.tag?.takeIf { it.isNotBlank() }?.let { params.add("tag=${URLEncoder.encode(it, "UTF-8")}") }
            f.lang?.takeIf { it.isNotBlank() }?.let { params.add("lang=${URLEncoder.encode(it, "UTF-8")}") }
            f.since?.takeIf { it.isNotBlank() }?.let { params.add("since=${URLEncoder.encode(it, "UTF-8")}") }
            f.until?.takeIf { it.isNotBlank() }?.let { params.add("until=${URLEncoder.encode(it, "UTF-8")}") }
            if (f.media) params.add("media=true")
            if (f.video) params.add("video=true")
            if (f.following) params.add("following=true")
            if (f.fromMe) params.add("from=me")
            if (f.replies != null) params.add("replies=${f.replies}")

            return if (params.isEmpty()) {
                "https://bsky.app/search"
            } else {
                "https://bsky.app/search?${params.joinToString("&")}"
            }
        }

        private fun fetchTabFirstPage(tab: SearchTab) {
            launchTabFetch(tab, cursor = null)
        }

        private fun launchTabFetch(
            tab: SearchTab,
            cursor: String?,
        ) {
            tabFetchJobs[tab]?.cancel()
            tabFetchJobs[tab] =
                viewModelScope.launch {
                    setTabLoading(tab, isLoadMore = cursor != null)
                    fetchTab(tab, cursor)
                }
        }

        private suspend fun fetchTab(
            tab: SearchTab,
            cursor: String?,
        ) {
            when (tab) {
                SearchTab.TOP -> fetchPostsTab(tab, sort = "top", cursor = cursor, errorFallback = TOP_POSTS_ERROR)
                SearchTab.LATEST -> fetchPostsTab(tab, sort = "recent", cursor = cursor, errorFallback = LATEST_POSTS_ERROR)
                SearchTab.PEOPLE ->
                    fetchTabPage(
                        cursor = cursor,
                        keySelector = ProfileView::did,
                        errorFallback = PEOPLE_ERROR,
                        updateState = { transform, _ -> copy(people = people.transform()) },
                        load = { state ->
                            searchRepository.searchActors(query = state.query, cursor = cursor).map {
                                PageFetchResult(items = it.items, cursor = it.cursor, hasMore = it.hasMore)
                            }
                        },
                    )
                SearchTab.FEEDS ->
                    fetchTabPage(
                        cursor = cursor,
                        keySelector = FeedGenerator::uri,
                        errorFallback = FEEDS_ERROR,
                        updateState = { transform, _ -> copy(feeds = feeds.transform()) },
                        load = { state ->
                            searchRepository.searchFeeds(query = state.query, cursor = cursor).map {
                                PageFetchResult(items = it.items, cursor = it.cursor, hasMore = it.hasMore)
                            }
                        },
                    )
                SearchTab.STARTER_PACKS ->
                    fetchTabPage(
                        cursor = cursor,
                        keySelector = StarterPackItem::uri,
                        errorFallback = STARTER_PACKS_ERROR,
                        updateState = { transform, _ -> copy(starterPacks = starterPacks.transform()) },
                        load = { state ->
                            searchRepository.searchStarterPacks(query = state.query, cursor = cursor).map {
                                PageFetchResult(items = it.items, cursor = it.cursor, hasMore = it.hasMore)
                            }
                        },
                    )
            }
        }

        private suspend fun fetchPostsTab(
            tab: SearchTab,
            sort: String,
            cursor: String?,
            errorFallback: PageErrorFallback,
        ) {
            fetchTabPage(
                cursor = cursor,
                keySelector = FeedPost::uri,
                errorFallback = errorFallback,
                updateState = { transform, detectedQueryLanguages ->
                    val detected =
                        if (cursor == null && detectedQueryLanguages != null) {
                            detectedQueryLanguages.filter { lang -> filters.lang != lang }
                        } else {
                            detectedLanguages
                        }
                    if (tab == SearchTab.TOP) {
                        copy(topPosts = topPosts.transform(), detectedLanguages = detected)
                    } else {
                        copy(latestPosts = latestPosts.transform(), detectedLanguages = detected)
                    }
                },
                load = { state ->
                    searchRepository
                        .searchPosts(
                            query = state.query,
                            filters = state.filters,
                            sort = sort,
                            cursor = cursor,
                        ).map { page ->
                            PageFetchResult(
                                items = page.posts.mapNotNull(postShadowManager::mergeInto),
                                cursor = page.cursor,
                                hasMore = page.hasMore,
                                detectedLanguages = page.detectedQueryLanguages,
                            )
                        }
                },
            )
        }

        private suspend fun <T> fetchTabPage(
            cursor: String?,
            keySelector: (T) -> Any,
            errorFallback: PageErrorFallback,
            updateState: SearchUiState.(TabPage<T>.() -> TabPage<T>, List<String>?) -> SearchUiState,
            load: suspend (SearchUiState) -> Result<PageFetchResult<T>>,
        ) {
            val result = load(_uiState.value)
            currentCoroutineContext().ensureActive()
            result
                .onSuccess { page ->
                    _uiState.update { curr ->
                        curr.updateState(
                            {
                                withLoadedPage(
                                    newItems = page.items,
                                    requestCursor = cursor,
                                    nextCursor = page.cursor,
                                    hasMore = page.hasMore,
                                    keySelector = keySelector,
                                )
                            },
                            page.detectedLanguages,
                        )
                    }
                }.onFailure { err ->
                    Timber.w(err, errorFallback.logMessage)
                    val uiError =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = errorFallback.fallbackTitle,
                            fallbackMessage = errorFallback.fallbackMessage,
                        )
                    _uiState.update { curr ->
                        curr.updateState(
                            { withLoadError(error = uiError, failedCursor = cursor) },
                            null,
                        )
                    }
                }
        }

        private fun getPageForTab(tab: SearchTab): TabPage<*> =
            when (tab) {
                SearchTab.TOP -> _uiState.value.topPosts
                SearchTab.LATEST -> _uiState.value.latestPosts
                SearchTab.PEOPLE -> _uiState.value.people
                SearchTab.FEEDS -> _uiState.value.feeds
                SearchTab.STARTER_PACKS -> _uiState.value.starterPacks
            }

        private fun setTabLoading(
            tab: SearchTab,
            isLoadMore: Boolean,
        ) {
            _uiState.update { curr ->
                when (tab) {
                    SearchTab.TOP -> curr.copy(topPosts = curr.topPosts.asLoading(isLoadMore))
                    SearchTab.LATEST -> curr.copy(latestPosts = curr.latestPosts.asLoading(isLoadMore))
                    SearchTab.PEOPLE -> curr.copy(people = curr.people.asLoading(isLoadMore))
                    SearchTab.FEEDS -> curr.copy(feeds = curr.feeds.asLoading(isLoadMore))
                    SearchTab.STARTER_PACKS -> curr.copy(starterPacks = curr.starterPacks.asLoading(isLoadMore))
                }
            }
        }

        private data class PageFetchResult<T>(
            val items: List<T>,
            val cursor: String?,
            val hasMore: Boolean,
            val detectedLanguages: List<String>? = null,
        )

        private data class PageErrorFallback(
            val logMessage: String,
            val fallbackTitle: String,
            val fallbackMessage: String,
        )

        companion object {
            private val TOP_POSTS_ERROR =
                PageErrorFallback(
                    logMessage = "Top post search failed",
                    fallbackTitle = "Couldn't search posts",
                    fallbackMessage = "We couldn't load post results right now. Please try again.",
                )
            private val LATEST_POSTS_ERROR =
                PageErrorFallback(
                    logMessage = "Latest post search failed",
                    fallbackTitle = "Couldn't search posts",
                    fallbackMessage = "We couldn't load latest post results right now. Please try again.",
                )
            private val PEOPLE_ERROR =
                PageErrorFallback(
                    logMessage = "People search failed",
                    fallbackTitle = "Couldn't search people",
                    fallbackMessage = "We couldn't load people results right now. Please try again.",
                )
            private val FEEDS_ERROR =
                PageErrorFallback(
                    logMessage = "Feeds search failed",
                    fallbackTitle = "Couldn't search feeds",
                    fallbackMessage = "We couldn't load feed results right now. Please try again.",
                )
            private val STARTER_PACKS_ERROR =
                PageErrorFallback(
                    logMessage = "Starter packs search failed",
                    fallbackTitle = "Couldn't search starter packs",
                    fallbackMessage = "We couldn't load starter pack results right now. Please try again.",
                )

            fun computeVisibleTabs(
                filters: SearchFilters,
                fixedAuthor: String?,
            ): List<SearchTab> {
                return if (filters.hasPostOnlyFilters || filters.fromMe || fixedAuthor != null) {
                    listOf(SearchTab.TOP, SearchTab.LATEST)
                } else {
                    listOf(
                        SearchTab.TOP,
                        SearchTab.LATEST,
                        SearchTab.PEOPLE,
                        SearchTab.FEEDS,
                        SearchTab.STARTER_PACKS,
                    )
                }
            }

            fun parseTab(tabStr: String?): SearchTab =
                when (tabStr?.lowercase()) {
                    "latest", "recent" -> SearchTab.LATEST
                    "user", "profile", "people" -> SearchTab.PEOPLE
                    "feed", "feeds" -> SearchTab.FEEDS
                    "starter_packs", "starterpacks", "starter_pack", "starterpack" -> SearchTab.STARTER_PACKS
                    else -> SearchTab.TOP
                }
        }
    }

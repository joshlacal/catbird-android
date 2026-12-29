package blue.catbird.feature.feeds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyUnspeccedGetPopularFeedGeneratorsParameters
import blue.catbird.petrel.generated.getPopularFeedGenerators
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectFeedGenerator
import blue.catbird.services.moderation.ModerationSubjectProfile
import blue.catbird.util.Tid
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class FeedDiscoveryUiState(
    val myFeeds: List<FeedSourceInfo> = emptyList(),
    val popularFeeds: List<AppBskyFeedDefsGeneratorView> = emptyList(),
    val searchResults: List<AppBskyFeedDefsGeneratorView> = emptyList(),
    val savedFeedUris: Set<String> = emptySet(),
    val savingFeedUris: Set<String> = emptySet(),
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: UiError? = null,
    val searchError: UiError? = null,
    val loadMoreError: UiError? = null,
    val cursor: String? = null,
)

sealed interface FeedDiscoveryEvent {
    data class Saved(
        val feedUri: String,
    ) : FeedDiscoveryEvent

    data class SaveFailed(
        val feedUri: String,
        val error: UiError,
    ) : FeedDiscoveryEvent
}

@HiltViewModel
class FeedDiscoveryViewModel
    @Inject
    constructor(
        private val client: ATProtoClient,
        private val feedRepository: FeedRepository,
        private val preferencesRepository: PreferencesRepository,
        private val hydrator: SavedFeedsHydrator,
        private val moderationEngine: ModerationEngine,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(FeedDiscoveryUiState())
        val uiState: StateFlow<FeedDiscoveryUiState> = _uiState.asStateFlow()

        private val _events = MutableSharedFlow<FeedDiscoveryEvent>(extraBufferCapacity = 8)
        val events: SharedFlow<FeedDiscoveryEvent> = _events.asSharedFlow()

        private var searchJob: Job? = null
        private var loadPopularJob: Job? = null
        private var loadMorePopularJob: Job? = null
        private val consumedPopularCursors = mutableSetOf<String>()

        init {
            observeSavedFeedUris()
            observeMyFeeds()
            loadPopularFeeds()
        }

        private fun observeSavedFeedUris() {
            viewModelScope.launch {
                preferencesRepository.preferences.collectLatest { prefs ->
                    val savedUris = prefs.savedFeeds.map { it.value }.toSet()
                    _uiState.update { it.copy(savedFeedUris = savedUris) }
                }
            }
        }

        private fun observeMyFeeds() {
            viewModelScope.launch {
                combine(
                    hydrator.pinnedFeedInfos(),
                    hydrator.savedFeedInfos(),
                ) { pinnedRes, savedRes ->
                    val pinned = pinnedRes.getOrDefault(emptyList())
                    val saved = savedRes.getOrDefault(emptyList())
                    pinned + saved
                }.collectLatest { allMyFeeds ->
                    _uiState.update { it.copy(myFeeds = allMyFeeds) }
                }
            }
        }

        fun onSearchQueryChanged(query: String) {
            searchJob?.cancel()
            if (query.trim().length <= 1) {
                _uiState.update {
                    it.copy(
                        searchQuery = query,
                        isSearching = false,
                        searchResults = emptyList(),
                        searchError = null,
                    )
                }
                return
            }

            _uiState.update {
                it.copy(
                    searchQuery = query,
                    isSearching = true,
                    searchError = null,
                )
            }
            launchFeedSearch(query = query, debounceMs = 500L)
        }

        fun retrySearch() {
            val query = _uiState.value.searchQuery
            if (query.trim().length <= 1) return
            searchJob?.cancel()
            _uiState.update { it.copy(isSearching = true, searchError = null) }
            launchFeedSearch(query = query, debounceMs = 0L)
        }

        private fun launchFeedSearch(
            query: String,
            debounceMs: Long,
        ) {
            searchJob =
                viewModelScope.launch {
                    if (debounceMs > 0L) {
                        delay(debounceMs)
                    }
                    _uiState.update { it.copy(isSearching = true, searchError = null) }
                    try {
                        val response =
                            client.app.bsky.unspecced.getPopularFeedGenerators(
                                AppBskyUnspeccedGetPopularFeedGeneratorsParameters(
                                    query = query.trim(),
                                    limit = 15,
                                ),
                            )
                        currentCoroutineContext().ensureActive()
                        val results = response.data?.feeds ?: emptyList()
                        val filtered =
                            results
                                .filter { gen ->
                                    !isFeedFiltered(gen)
                                }.distinctBy { it.uri.value }
                        _uiState.update {
                            it.copy(
                                searchResults = filtered,
                                isSearching = false,
                                searchError = null,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        Timber.w(e, "Search feeds failed for query $query")
                        _uiState.update {
                            it.copy(
                                searchResults = emptyList(),
                                isSearching = false,
                                searchError =
                                    UiErrorMapper.map(
                                        throwable = e,
                                        fallbackTitle = "Couldn't search feeds",
                                        fallbackMessage = "We couldn't search feeds right now. Please try again.",
                                    ),
                            )
                        }
                    }
                }
        }

        fun loadPopularFeeds(isRefresh: Boolean = false) {
            val current = _uiState.value
            if (loadPopularJob?.isActive == true || current.isLoading || current.isRefreshing) return
            if (!isRefresh && (loadMorePopularJob?.isActive == true || current.isLoadingMore)) return
            loadMorePopularJob?.cancel()
            loadMorePopularJob = null
            consumedPopularCursors.clear()
            _uiState.update {
                it.copy(
                    isLoading = !isRefresh,
                    isRefreshing = isRefresh,
                    isLoadingMore = false,
                    error = null,
                    loadMoreError = null,
                )
            }
            loadPopularJob =
                viewModelScope.launch {
                    try {
                        val response =
                            client.app.bsky.unspecced.getPopularFeedGenerators(
                                AppBskyUnspeccedGetPopularFeedGeneratorsParameters(limit = 15),
                            )
                        currentCoroutineContext().ensureActive()
                        val filtered = filterPopularFeeds(response.data?.feeds ?: emptyList())
                        val initialCursor = response.data?.cursor?.takeIf { it.isNotBlank() }
                        _uiState.update {
                            it.copy(
                                popularFeeds = filtered,
                                cursor = initialCursor,
                                isLoading = false,
                                isRefreshing = false,
                                error = null,
                                loadMoreError = null,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        Timber.w(e, "loadPopularFeeds failed")
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                error =
                                    UiErrorMapper.map(
                                        throwable = e,
                                        fallbackTitle = "Couldn't load feeds",
                                        fallbackMessage = "We couldn't load popular feeds right now. Please try again.",
                                    ),
                            )
                        }
                    }
                }
        }

        fun loadMorePopular() {
            val current = _uiState.value
            val nextCursor = current.cursor?.takeIf { it.isNotBlank() } ?: return
            val isBusy =
                loadPopularJob?.isActive == true ||
                    loadMorePopularJob?.isActive == true ||
                    current.isLoading ||
                    current.isRefreshing ||
                    current.isLoadingMore
            if (isBusy || current.searchQuery.isNotBlank()) return
            if (nextCursor in consumedPopularCursors) {
                _uiState.update { it.copy(cursor = null) }
            } else {
                _uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
                loadMorePopularJob =
                    viewModelScope.launch {
                        try {
                            val response =
                                client.app.bsky.unspecced.getPopularFeedGenerators(
                                    AppBskyUnspeccedGetPopularFeedGeneratorsParameters(
                                        limit = 15,
                                        cursor = nextCursor,
                                    ),
                                )
                            currentCoroutineContext().ensureActive()
                            consumedPopularCursors.add(nextCursor)
                            val filtered = filterPopularFeeds(response.data?.feeds ?: emptyList())
                            val updatedCursor =
                                response.data?.cursor?.takeIf { it.isNotBlank() && it !in consumedPopularCursors }
                            _uiState.update {
                                it.copy(
                                    popularFeeds = (it.popularFeeds + filtered).distinctBy { gen -> gen.uri.value },
                                    cursor = updatedCursor,
                                    isLoadingMore = false,
                                    loadMoreError = null,
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            Timber.w(e, "loadMorePopular failed")
                            _uiState.update {
                                it.copy(
                                    isLoadingMore = false,
                                    loadMoreError =
                                        UiErrorMapper.map(
                                            throwable = e,
                                            fallbackTitle = "Couldn't load more feeds",
                                            fallbackMessage = "Couldn't load more feeds",
                                        ),
                                )
                            }
                        }
                    }
            }
        }

        private fun filterPopularFeeds(feeds: List<AppBskyFeedDefsGeneratorView>): List<AppBskyFeedDefsGeneratorView> {
            val savedUris =
                preferencesRepository.preferences.value.savedFeeds
                    .map { it.value }
                    .toSet()
            return feeds
                .filter { gen -> gen.uri.value !in savedUris && !isFeedFiltered(gen) }
                .distinctBy { it.uri.value }
        }

        fun pinOrSaveFeed(feedUri: String) {
            val current = _uiState.value
            if (feedUri in current.savingFeedUris || feedUri in current.savedFeedUris) return
            _uiState.update { it.copy(savingFeedUris = it.savingFeedUris + feedUri) }

            viewModelScope.launch {
                try {
                    val newSaved =
                        SavedFeed(
                            id = Tid.next(),
                            type = SavedFeedType.FEED,
                            value = feedUri,
                            pinned = true,
                        )
                    val result = preferencesRepository.addSavedFeeds(listOf(newSaved))
                    result.fold(
                        onSuccess = {
                            _uiState.update {
                                it.copy(
                                    savedFeedUris = it.savedFeedUris + feedUri,
                                    savingFeedUris = it.savingFeedUris - feedUri,
                                )
                            }
                            _events.emit(FeedDiscoveryEvent.Saved(feedUri))
                        },
                        onFailure = { throwable ->
                            Timber.w(throwable, "pinOrSaveFeed failed for $feedUri")
                            _uiState.update { it.copy(savingFeedUris = it.savingFeedUris - feedUri) }
                            _events.emit(
                                FeedDiscoveryEvent.SaveFailed(
                                    feedUri = feedUri,
                                    error =
                                        UiErrorMapper.map(
                                            throwable = throwable,
                                            fallbackTitle = "Couldn't save feed",
                                            fallbackMessage = "Couldn't save feed. Please try again.",
                                        ),
                                ),
                            )
                        },
                    )
                } catch (e: CancellationException) {
                    _uiState.update { it.copy(savingFeedUris = it.savingFeedUris - feedUri) }
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "pinOrSaveFeed failed for $feedUri")
                    _uiState.update { it.copy(savingFeedUris = it.savingFeedUris - feedUri) }
                    _events.emit(
                        FeedDiscoveryEvent.SaveFailed(
                            feedUri = feedUri,
                            error =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't save feed",
                                    fallbackMessage = "Couldn't save feed. Please try again.",
                                ),
                        ),
                    )
                }
            }
        }

        private fun isFeedFiltered(gen: AppBskyFeedDefsGeneratorView): Boolean {
            val subject =
                ModerationSubjectFeedGenerator(
                    uri = gen.uri.value,
                    creator =
                        ModerationSubjectProfile(
                            did = gen.creator.did.toString(),
                            handle = gen.creator.handle.toString(),
                            displayName = gen.creator.displayName,
                            labels = gen.creator.labels ?: emptyList(),
                        ),
                    labels = gen.labels ?: emptyList(),
                )
            val decision = moderationEngine.moderateProfile(subject.creator)
            return decision.ui(ModerationContext.CONTENT_LIST).filter
        }
    }

package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.search.SearchFilters
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

enum class ProfileSearchSort(
    val apiValue: String,
) {
    TOP("top"),
    LATEST("latest"),
}

data class ProfileSearchUiState(
    val did: String = "",
    val profile: ProfileDetailed? = null,
    val query: String = "",
    val sort: ProfileSearchSort = ProfileSearchSort.TOP,
    val results: List<FeedPost> = emptyList(),
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isInitial: Boolean = true,
    val error: UiError? = null,
    val failedLoadMore: Boolean = false,
) {
    val canLoadMore: Boolean
        get() = hasMore && !isLoading && error == null
}

@HiltViewModel
class ProfileSearchViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val searchRepository: SearchRepository,
        private val profileRepository: ProfileRepository,
        private val postShadowManager: PostShadowManager,
        private val postInteractionService: PostInteractionService,
    ) : ViewModel() {
        private val did: String = savedStateHandle["did"] ?: ""
        private val _rawState = MutableStateFlow(ProfileSearchUiState(did = did))
        private val rawPosts = MutableStateFlow<List<FeedPost>>(emptyList())
        private var searchJob: Job? = null
        private var debounceJob: Job? = null

        val uiState: StateFlow<ProfileSearchUiState> =
            combine(_rawState, rawPosts, postShadowManager.revision) { state, posts, _ ->
                state.copy(
                    results = posts.mapNotNull { postShadowManager.mergeInto(it) },
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileSearchUiState(did = did))

        init {
            loadProfile()
        }

        private fun loadProfile() {
            viewModelScope.launch {
                profileRepository.getProfile(did).onSuccess { p ->
                    _rawState.update { it.copy(profile = p) }
                }
            }
        }

        fun onQueryChanged(newQuery: String) {
            if (newQuery == _rawState.value.query) return
            debounceJob?.cancel()
            searchJob?.cancel()
            rawPosts.value = emptyList()
            if (newQuery.isBlank()) {
                _rawState.update {
                    it.copy(
                        query = newQuery,
                        isInitial = true,
                        isLoading = false,
                        isLoadingMore = false,
                        error = null,
                        failedLoadMore = false,
                        cursor = null,
                        hasMore = false,
                    )
                }
                return
            }
            _rawState.update {
                it.copy(
                    query = newQuery,
                    isLoading = false,
                    isLoadingMore = false,
                    cursor = null,
                    hasMore = false,
                    error = null,
                    failedLoadMore = false,
                )
            }
            debounceJob =
                viewModelScope.launch {
                    delay(300)
                    search(reset = true)
                }
        }

        fun onSortChanged(sort: ProfileSearchSort) {
            if (sort == _rawState.value.sort) return
            debounceJob?.cancel()
            searchJob?.cancel()
            rawPosts.value = emptyList()
            _rawState.update {
                it.copy(
                    sort = sort,
                    cursor = null,
                    hasMore = false,
                    isLoading = false,
                    isLoadingMore = false,
                    error = null,
                    failedLoadMore = false,
                )
            }
            if (_rawState.value.query.isNotBlank()) {
                search(reset = true)
            }
        }

        fun search(reset: Boolean = true) {
            searchJob?.cancel()
            searchJob =
                viewModelScope.launch {
                    val currentState = _rawState.value
                    val q = currentState.query.trim()
                    if (q.isBlank()) return@launch

                    val author = currentState.profile?.handle ?: did
                    val sort = currentState.sort.apiValue
                    val cursor = if (reset) null else currentState.cursor

                    beginSearchState(reset)

                    searchRepository
                        .searchPosts(
                            query = q,
                            filters = SearchFilters(author = author),
                            sort = sort,
                            cursor = cursor,
                        ).onSuccess { page ->
                            currentCoroutineContext().ensureActive()
                            val current = if (reset) emptyList() else rawPosts.value
                            rawPosts.value = (current + page.posts).distinctBy { it.uri }
                            _rawState.update {
                                it.copy(
                                    isLoading = false,
                                    isLoadingMore = false,
                                    cursor = page.cursor,
                                    hasMore = page.hasMore && !page.cursor.isNullOrBlank() && page.cursor != cursor,
                                    error = null,
                                    failedLoadMore = false,
                                )
                            }
                        }.onFailure { e ->
                            currentCoroutineContext().ensureActive()
                            handleSearchFailure(e, reset)
                        }
                }
        }

        private fun beginSearchState(reset: Boolean) {
            if (reset) {
                rawPosts.value = emptyList()
                _rawState.update {
                    it.copy(
                        isLoading = true,
                        isLoadingMore = false,
                        error = null,
                        failedLoadMore = false,
                        isInitial = false,
                        cursor = null,
                        hasMore = false,
                    )
                }
            } else {
                _rawState.update {
                    it.copy(
                        isLoading = true,
                        isLoadingMore = true,
                        error = null,
                        failedLoadMore = false,
                    )
                }
            }
        }

        private fun handleSearchFailure(
            e: Throwable,
            reset: Boolean,
        ) {
            if (e is CancellationException) throw e
            Timber.e(e, "Failed to search profile posts")
            val mapped =
                UiErrorMapper.map(
                    throwable = e,
                    fallbackTitle = "Couldn't search posts",
                    fallbackMessage = "We couldn't search posts right now. Please try again.",
                )
            _rawState.update {
                it.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    error = mapped,
                    failedLoadMore = !reset,
                )
            }
        }

        fun loadMore() {
            val state = _rawState.value
            if (state.isLoading || state.isLoadingMore || !state.hasMore) return
            search(reset = false)
        }

        fun retry() {
            if (_rawState.value.failedLoadMore) {
                loadMore()
            } else {
                search(reset = true)
            }
        }

        fun onLike(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleLike(post)
            }
        }

        fun onRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepost(post)
            }
        }

        fun onBookmark(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleBookmark(post)
            }
        }
    }

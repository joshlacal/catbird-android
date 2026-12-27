package blue.catbird.feature.search.tag

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.TopicSearchMode
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.search.SearchFilters
import blue.catbird.feature.search.TabPage
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URLDecoder
import java.net.URLEncoder
import javax.inject.Inject

enum class TagSort { TOP, LATEST }

data class TagFeedUiState(
    val title: String = "",
    val subtitle: String? = null,
    val sort: TagSort = TagSort.TOP,
    val top: TabPage<FeedPost> = TabPage(),
    val latest: TabPage<FeedPost> = TabPage(),
    val isHashtag: Boolean = true,
) {
    val page: TabPage<FeedPost> get() = if (sort == TagSort.TOP) top else latest
}

@HiltViewModel
class TagFeedViewModel
    @Inject
    constructor(
        private val searchRepository: SearchRepository,
        private val postInteractionService: PostInteractionService,
        private val postShadowManager: PostShadowManager,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val rawTag: String? = savedStateHandle.get<String>("tag")
        private val authorParam: String? = savedStateHandle.get<String>("author")
        private val rawTopic: String? = savedStateHandle.get<String>("topic")

        private val isHashtag: Boolean = rawTag != null
        private val query: String
        private val filters: SearchFilters

        private val _uiState: MutableStateFlow<TagFeedUiState>
        val uiState: StateFlow<TagFeedUiState>

        private val topicModes = mutableMapOf<TagSort, TopicSearchMode>()
        private val fetchJobs = mutableMapOf<TagSort, Job>()

        init {
            val (formattedTitle, computedQuery, computedFilters, subtitle) =
                if (isHashtag) {
                    val tag = rawTag ?: ""
                    val isCashtag = tag.startsWith("$")
                    val cleanTag = if (isCashtag) tag.substring(1).uppercase() else tag.removePrefix("#").lowercase()
                    val fullDisplay = if (isCashtag) "$$cleanTag" else "#$cleanTag"
                    val ellipsizedTitle = ellipsizeMiddle(fullDisplay, 24)
                    val q = if (isCashtag) "#$$cleanTag" else "#$cleanTag"
                    val f = if (authorParam != null) SearchFilters(author = authorParam) else SearchFilters()
                    val sub = if (authorParam != null) "From @$authorParam" else null
                    Quad(ellipsizedTitle, q, f, sub)
                } else {
                    val decoded =
                        try {
                            URLDecoder.decode(rawTopic ?: "", "UTF-8")
                        } catch (_: Exception) {
                            rawTopic ?: ""
                        }
                    Quad(decoded, decoded, SearchFilters(), null)
                }

            query = computedQuery
            filters = computedFilters

            _uiState =
                MutableStateFlow(
                    TagFeedUiState(
                        title = formattedTitle,
                        subtitle = subtitle,
                        sort = TagSort.TOP,
                        isHashtag = isHashtag,
                    ),
                )
            uiState = _uiState.asStateFlow()

            observeShadowRevisions()
            fetchPosts(null)
        }

        private fun observeShadowRevisions() {
            viewModelScope.launch {
                postShadowManager.revision.collect {
                    _uiState.update { state ->
                        state.copy(
                            top = state.top.withShadows(),
                            latest = state.latest.withShadows(),
                        )
                    }
                }
            }
        }

        private fun TabPage<FeedPost>.withShadows() = copy(items = items.mapNotNull(postShadowManager::mergeInto))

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

        fun selectSort(sort: TagSort) {
            if (_uiState.value.sort == sort) return
            _uiState.update { it.copy(sort = sort) }
            val page = _uiState.value.page
            if (!page.isFetched && !page.isLoading) fetchPosts(null)
        }

        fun loadMore() {
            val page = _uiState.value.page
            if (!page.hasMore || page.isLoadingMore || page.isLoading || page.cursor == null) return
            fetchPosts(page.cursor)
        }

        fun refresh() {
            fetchPosts(null)
        }

        fun buildShareUrl(): String {
            return if (isHashtag) {
                val tag = rawTag.orEmpty()
                if (authorParam != null) {
                    "https://bsky.app/hashtag/${URLEncoder.encode(tag, "UTF-8")}?author=${URLEncoder.encode(authorParam, "UTF-8")}"
                } else {
                    "https://bsky.app/hashtag/${URLEncoder.encode(tag, "UTF-8")}"
                }
            } else {
                val topic = rawTopic.orEmpty()
                "https://bsky.app/topic/${URLEncoder.encode(topic, "UTF-8")}"
            }
        }

        private fun updatePage(
            sort: TagSort,
            transform: (TabPage<FeedPost>) -> TabPage<FeedPost>,
        ) {
            _uiState.update { state ->
                when (sort) {
                    TagSort.TOP -> state.copy(top = transform(state.top))
                    TagSort.LATEST -> state.copy(latest = transform(state.latest))
                }
            }
        }

        private fun fetchPosts(cursor: String?) {
            // A tab switch must not cancel or redirect the other tab's in-flight page.
            val sort = _uiState.value.sort
            fetchJobs[sort]?.cancel()
            updatePage(sort) { page ->
                page.copy(isLoading = cursor == null, isLoadingMore = cursor != null)
            }
            fetchJobs[sort] =
                viewModelScope.launch {
                    val order = if (sort == TagSort.LATEST) "recent" else "top"
                    val result =
                        if (isHashtag) {
                            searchRepository.searchPosts(query, filters, order, cursor)
                        } else {
                            val mode = if (cursor == null) TopicSearchMode.DECLARED else topicModes.getValue(sort)
                            searchRepository.searchTopicPosts(query, order, cursor, mode).map { response ->
                                ensureActive()
                                // A failed refresh leaves the old page and its cursor mode intact.
                                topicModes[sort] = response.mode
                                response.page
                            }
                        }

                    ensureActive()
                    result
                        .onSuccess { response ->
                            val posts = response.posts.mapNotNull(postShadowManager::mergeInto)
                            updatePage(sort) { page ->
                                page.copy(
                                    items = if (cursor == null) posts else (page.items + posts).distinctBy { it.uri },
                                    cursor = response.cursor,
                                    hasMore = response.hasMore && response.cursor != cursor,
                                    isLoading = false,
                                    isLoadingMore = false,
                                    error = null,
                                    failedCursor = null,
                                    isFetched = true,
                                )
                            }
                        }.onFailure { failure ->
                            updatePage(sort) { page ->
                                page.copy(
                                    isLoading = false,
                                    isLoadingMore = false,
                                    failedCursor = cursor,
                                    error = failure.message ?: "Failed to load posts",
                                )
                            }
                        }
                }
        }

        private data class Quad<A, B, C, D>(
            val a: A,
            val b: B,
            val c: C,
            val d: D,
        )

        companion object {
            fun ellipsizeMiddle(
                text: String,
                maxLength: Int,
            ): String {
                if (text.length <= maxLength) return text
                val half = (maxLength - 1) / 2
                val start = text.take(half)
                val end = text.takeLast(half)
                return "$start…$end"
            }
        }
    }

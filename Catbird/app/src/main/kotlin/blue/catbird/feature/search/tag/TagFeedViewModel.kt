package blue.catbird.feature.search.tag

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.TopicSearchMode
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.search.SearchFilters
import blue.catbird.feature.search.TabPage
import blue.catbird.feature.search.asLoading
import blue.catbird.feature.search.canLoadMore
import blue.catbird.feature.search.withLoadError
import blue.catbird.feature.search.withLoadedPage
import blue.catbird.navigation.Routes
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.ui.richtext.HashtagUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.net.URLEncoder
import javax.inject.Inject

enum class TagSort { TOP, LATEST }

sealed interface TagMuteEvent {
    data class Muted(
        val displayTag: String,
    ) : TagMuteEvent

    data class Unmuted(
        val displayTag: String,
    ) : TagMuteEvent

    data class Error(
        val displayTag: String,
    ) : TagMuteEvent
}

data class TagFeedUiState(
    val title: String = "",
    val displayTag: String = "",
    val authorHandle: String? = null,
    val sort: TagSort = TagSort.TOP,
    val top: TabPage<FeedPost> = TabPage(),
    val latest: TabPage<FeedPost> = TabPage(),
    val isHashtag: Boolean = true,
    val isMuted: Boolean = false,
    val isMuteUpdating: Boolean = false,
    val topicModes: Map<TagSort, TopicSearchMode> = emptyMap(),
) {
    val page: TabPage<FeedPost> get() = if (sort == TagSort.TOP) top else latest
    val showingKeywordMatches: Boolean
        get() = !isHashtag && topicModes[sort] == TopicSearchMode.KEYWORD && page.items.isNotEmpty()
}

@HiltViewModel
class TagFeedViewModel
    @Inject
    constructor(
        private val searchRepository: SearchRepository,
        private val postInteractionService: PostInteractionService,
        private val postShadowManager: PostShadowManager,
        private val preferencesRepository: PreferencesRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val rawTag: String? = savedStateHandle.get<String>("tag")
        private val authorParam: String? = savedStateHandle.get<String>("author")
        private val rawTopic: String? = savedStateHandle.get<String>("topic")

        private val isHashtag: Boolean = rawTag != null
        private val fullDisplayTag: String
        private val query: String
        private val filters: SearchFilters

        private val _uiState: MutableStateFlow<TagFeedUiState>
        val uiState: StateFlow<TagFeedUiState>

        private val _muteEvents = MutableSharedFlow<TagMuteEvent>(extraBufferCapacity = 4)
        val muteEvents: SharedFlow<TagMuteEvent> = _muteEvents.asSharedFlow()

        private val fetchJobs = mutableMapOf<TagSort, Job>()

        init {
            val (formattedTitle, computedQuery, computedFilters) =
                if (isHashtag) {
                    val tag = rawTag ?: ""
                    val isCashtag = tag.startsWith("$")
                    val cleanTag = if (isCashtag) tag.substring(1).uppercase() else tag.removePrefix("#").lowercase()
                    val fullDisplay = if (isCashtag) "$$cleanTag" else "#$cleanTag"
                    fullDisplayTag = fullDisplay
                    val ellipsizedTitle = ellipsizeMiddle(fullDisplay, 24)
                    val q = if (isCashtag) "#$$cleanTag" else "#$cleanTag"
                    val f = if (authorParam != null) SearchFilters(author = authorParam) else SearchFilters()
                    Triple(ellipsizedTitle, q, f)
                } else {
                    val decoded = Routes.decodeRouteParam(rawTopic.orEmpty())
                    fullDisplayTag = ""
                    Triple(decoded, decoded, SearchFilters())
                }

            query = computedQuery
            filters = computedFilters

            _uiState =
                MutableStateFlow(
                    TagFeedUiState(
                        title = formattedTitle,
                        displayTag = fullDisplayTag,
                        authorHandle = authorParam.takeIf { isHashtag },
                        sort = TagSort.TOP,
                        isHashtag = isHashtag,
                        isMuted =
                            if (isHashtag) {
                                HashtagUtils.isTagMuted(
                                    preferencesRepository.preferences.value.moderationPrefs.mutedWords,
                                    rawTag.orEmpty(),
                                )
                            } else {
                                false
                            },
                    ),
                )
            uiState = _uiState.asStateFlow()

            observeExternalState()
            fetchPosts(null)
        }

        private fun observeExternalState() {
            viewModelScope.launch {
                postShadowManager.revision.collect {
                    _uiState.update { state ->
                        state.copy(
                            top = state.top.copy(items = state.top.items.mapNotNull(postShadowManager::mergeInto)),
                            latest = state.latest.copy(items = state.latest.items.mapNotNull(postShadowManager::mergeInto)),
                        )
                    }
                }
            }
            if (isHashtag) {
                val tag = rawTag.orEmpty()
                viewModelScope.launch {
                    preferencesRepository.preferences.collect { prefs ->
                        val muted = HashtagUtils.isTagMuted(prefs.moderationPrefs.mutedWords, tag)
                        _uiState.update { state ->
                            if (state.isMuted == muted) state else state.copy(isMuted = muted)
                        }
                    }
                }
            }
        }

        fun toggleMuteTag() {
            if (!isHashtag || _uiState.value.isMuteUpdating) return
            val tag = rawTag.orEmpty()
            if (HashtagUtils.normalizeTagForMute(tag).isBlank()) return

            _uiState.update { it.copy(isMuteUpdating = true) }
            viewModelScope.launch {
                try {
                    val matching =
                        HashtagUtils.matchingMutedWords(
                            preferencesRepository.preferences.value.moderationPrefs.mutedWords,
                            tag,
                        )
                    if (matching.isNotEmpty()) {
                        preferencesRepository.removeMutedWords(matching).fold(
                            onSuccess = { _muteEvents.emit(TagMuteEvent.Unmuted(fullDisplayTag)) },
                            onFailure = { failure ->
                                Timber.e(failure, "Failed to unmute tag %s", fullDisplayTag)
                                _muteEvents.emit(TagMuteEvent.Error(fullDisplayTag))
                            },
                        )
                    } else {
                        preferencesRepository.upsertMutedWords(listOf(HashtagUtils.newMutedTagWord(tag))).fold(
                            onSuccess = { _muteEvents.emit(TagMuteEvent.Muted(fullDisplayTag)) },
                            onFailure = { failure ->
                                Timber.e(failure, "Failed to mute tag %s", fullDisplayTag)
                                _muteEvents.emit(TagMuteEvent.Error(fullDisplayTag))
                            },
                        )
                    }
                } finally {
                    _uiState.update { it.copy(isMuteUpdating = false) }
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

        fun selectSort(sort: TagSort) {
            if (_uiState.value.sort == sort) return
            _uiState.update { it.copy(sort = sort) }
            val page = _uiState.value.page
            if (!page.isFetched && !page.isLoading) fetchPosts(null)
        }

        fun loadMore() {
            val page = _uiState.value.page
            if (!page.canLoadMore) return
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
                Routes.topicShareUrl(query)
            }
        }

        private fun updatePage(
            sort: TagSort,
            mode: TopicSearchMode? = null,
            transform: (TabPage<FeedPost>) -> TabPage<FeedPost>,
        ) {
            _uiState.update { state ->
                val updated =
                    when (sort) {
                        TagSort.TOP -> state.copy(top = transform(state.top))
                        TagSort.LATEST -> state.copy(latest = transform(state.latest))
                    }
                // Publish the page and its cursor mode together, keeping both on a failed refresh.
                if (mode == null) updated else updated.copy(topicModes = updated.topicModes + (sort to mode))
            }
        }

        private fun fetchPosts(cursor: String?) {
            // A tab switch must not cancel or redirect the other tab's in-flight page.
            val sort = _uiState.value.sort
            fetchJobs[sort]?.cancel()
            updatePage(sort) { page -> page.asLoading(isLoadMore = cursor != null) }
            fetchJobs[sort] =
                viewModelScope.launch {
                    val order = if (sort == TagSort.LATEST) "recent" else "top"
                    val result =
                        if (isHashtag) {
                            searchRepository.searchPosts(query, filters, order, cursor).map { it to null }
                        } else {
                            val mode = if (cursor == null) TopicSearchMode.DECLARED else _uiState.value.topicModes.getValue(sort)
                            searchRepository.searchTopicPosts(query, order, cursor, mode).map { it.page to it.mode }
                        }

                    ensureActive()
                    result
                        .onSuccess { (response, mode) ->
                            val posts = response.posts.mapNotNull(postShadowManager::mergeInto)
                            updatePage(sort, mode) { page ->
                                page.withLoadedPage(
                                    newItems = posts,
                                    requestCursor = cursor,
                                    nextCursor = response.cursor,
                                    hasMore = response.hasMore,
                                    keySelector = FeedPost::uri,
                                )
                            }
                        }.onFailure { failure ->
                            Timber.e(failure, "Failed to load tag feed posts")
                            updatePage(sort) { page ->
                                page.withLoadError(
                                    error = UiErrorMapper.map(failure, fallbackMessage = "Failed to load posts"),
                                    failedCursor = cursor,
                                )
                            }
                        }
                }
        }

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

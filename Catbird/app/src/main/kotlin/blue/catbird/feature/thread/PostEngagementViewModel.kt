package blue.catbird.feature.thread

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.data.repository.toFeedPost
import blue.catbird.di.DefaultDispatcher
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LikeUser
import blue.catbird.domain.model.RepostUser
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.forContentList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.URLDecoder
import java.util.Locale
import javax.inject.Inject

enum class EngagementKind(
    @StringRes val title: Int,
    @StringRes val emptyMessage: Int,
    @StringRes val pageFailure: Int,
) {
    LIKES(R.string.engagement_likes, R.string.engagement_empty_likes, R.string.engagement_more_likes),
    REPOSTS(R.string.engagement_reposts, R.string.engagement_empty_reposts, R.string.engagement_more_reposts),
    QUOTES(R.string.engagement_quotes, R.string.engagement_empty_quotes, R.string.engagement_more_quotes),
}

data class EngagementUiState<T>(
    val items: List<T> = emptyList(),
    val cursor: String? = null,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
)

private data class EngagementPage<T>(
    val items: List<T>,
    val cursor: String?,
)

@HiltViewModel
class PostEngagementViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val threadRepository: ThreadRepository,
        private val postInteractionRepository: PostInteractionRepository,
        private val postShadow: PostShadowManager,
        preferences: PreferencesRepository,
        private val moderationEngine: ModerationEngine,
        @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        val postUri: String =
            URLDecoder.decode(
                savedStateHandle["postUri"] ?: "",
                "UTF-8",
            )

        private val _likedBy = MutableStateFlow(EngagementUiState<LikeUser>())
        val likedBy: StateFlow<EngagementUiState<LikeUser>> = _likedBy.asStateFlow()

        private val _repostedBy = MutableStateFlow(EngagementUiState<RepostUser>())
        val repostedBy: StateFlow<EngagementUiState<RepostUser>> = _repostedBy.asStateFlow()

        private val _quotes = MutableStateFlow(EngagementUiState<FeedPost>())
        private val moderatedQuotes =
            combine(_quotes, preferences.preferences.map { it.moderationPrefs }.distinctUntilChanged()) { state, _ ->
                state.copy(items = state.items.mapNotNull(moderationEngine::forContentList))
            }.flowOn(defaultDispatcher)

        val quotes: StateFlow<EngagementUiState<FeedPost>> =
            combine(moderatedQuotes, postShadow.revision) { state, _ ->
                state.copy(items = state.items.mapNotNull(postShadow::mergeInto))
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EngagementUiState())

        private val actionErrors = Channel<String>(Channel.BUFFERED)
        val quoteActionErrors = actionErrors.receiveAsFlow()

        fun toggleLike(post: FeedPost) = runQuoteAction("Couldn’t update like") { postInteractionRepository.toggleLike(post) }

        fun toggleRepost(post: FeedPost) = runQuoteAction("Couldn’t update repost") { postInteractionRepository.toggleRepost(post) }

        fun toggleBookmark(post: FeedPost) = runQuoteAction("Couldn’t update bookmark") { postInteractionRepository.toggleBookmark(post) }

        private fun runQuoteAction(
            message: String,
            action: suspend () -> Result<Unit>,
        ) {
            viewModelScope.launch {
                action().onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    actionErrors.send(message)
                }
            }
        }

        private val started = mutableSetOf<EngagementKind>()
        private val visitedCursors = mutableMapOf<EngagementKind, MutableSet<String>>()

        fun loadInitial(kind: EngagementKind) {
            // A page can have zero visible rows after filtering and still have a retryable cursor.
            if (started.add(kind)) refresh(kind)
        }

        private fun nextCursor(
            kind: EngagementKind,
            reset: Boolean,
            current: String?,
            next: String?,
        ): String? {
            val visited = visitedCursors.getOrPut(kind) { mutableSetOf() }
            if (reset) visited.clear()
            current?.let(visited::add)
            return next?.takeIf { it.isNotBlank() && it !in visited }
        }

        fun refresh(kind: EngagementKind) {
            load(kind = kind, reset = true)
        }

        private val stateFlows: Map<EngagementKind, MutableStateFlow<out EngagementUiState<*>>> =
            mapOf(
                EngagementKind.LIKES to _likedBy,
                EngagementKind.REPOSTS to _repostedBy,
                EngagementKind.QUOTES to _quotes,
            )

        fun loadMore(kind: EngagementKind) {
            val state = stateFlows.getValue(kind).value
            if (state.isLoadingMore || state.isLoading || state.cursor == null) return
            load(kind = kind, reset = false)
        }

        private fun load(
            kind: EngagementKind,
            reset: Boolean,
        ) {
            if (postUri.isBlank()) return
            viewModelScope.launch {
                when (kind) {
                    EngagementKind.LIKES ->
                        loadPage(
                            kind = kind,
                            flow = _likedBy,
                            reset = reset,
                            itemKey = LikeUser::did,
                        ) { cursor ->
                            threadRepository
                                .getPostLikes(postUri, cursor = cursor, limit = 50)
                                .map { EngagementPage(it.users, it.cursor) }
                        }
                    EngagementKind.REPOSTS ->
                        loadPage(
                            kind = kind,
                            flow = _repostedBy,
                            reset = reset,
                            itemKey = RepostUser::did,
                        ) { cursor ->
                            threadRepository
                                .getPostReposts(postUri, cursor = cursor, limit = 50)
                                .map { EngagementPage(it.users, it.cursor) }
                        }
                    EngagementKind.QUOTES ->
                        loadPage(
                            kind = kind,
                            flow = _quotes,
                            reset = reset,
                            itemKey = FeedPost::uri,
                        ) { cursor ->
                            threadRepository
                                .getPostQuotes(postUri, cursor = cursor, limit = 50)
                                .map { res ->
                                    val mapped =
                                        withContext(defaultDispatcher) {
                                            res.posts.mapNotNull { it.toFeedPost(includeAuthorModeration = true) }
                                        }
                                    EngagementPage(mapped, res.cursor)
                                }
                        }
                }
            }
        }

        private suspend fun <T> loadPage(
            kind: EngagementKind,
            flow: MutableStateFlow<EngagementUiState<T>>,
            reset: Boolean,
            itemKey: (T) -> String,
            fetchPage: suspend (cursor: String?) -> Result<EngagementPage<T>>,
        ) {
            val cursor = if (reset) null else flow.value.cursor
            flow.update {
                if (reset) {
                    it.copy(isLoading = true, error = null)
                } else {
                    it.copy(isLoadingMore = true, error = null)
                }
            }
            fetchPage(cursor)
                .onSuccess { page ->
                    val next = nextCursor(kind, reset, cursor, page.cursor)
                    flow.update { current ->
                        val newItems = (if (reset) page.items else current.items + page.items).distinctBy(itemKey)
                        current.copy(
                            items = newItems,
                            cursor = next,
                            isLoading = false,
                            isLoadingMore = false,
                            error = null,
                        )
                    }
                }.onFailure { e ->
                    Timber.e(e, "Failed to load %s", kind.name.lowercase(Locale.ROOT))
                    flow.update {
                        it.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            error = UiErrorMapper.map(e).message,
                        )
                    }
                }
        }
    }

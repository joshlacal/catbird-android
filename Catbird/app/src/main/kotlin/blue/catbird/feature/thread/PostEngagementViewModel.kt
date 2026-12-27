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

        fun loadMore(kind: EngagementKind) {
            when (kind) {
                EngagementKind.LIKES -> {
                    if (_likedBy.value.isLoadingMore || _likedBy.value.isLoading || _likedBy.value.cursor == null) return
                    load(kind = kind, reset = false)
                }
                EngagementKind.REPOSTS -> {
                    if (_repostedBy.value.isLoadingMore || _repostedBy.value.isLoading || _repostedBy.value.cursor == null) return
                    load(kind = kind, reset = false)
                }
                EngagementKind.QUOTES -> {
                    if (_quotes.value.isLoadingMore || _quotes.value.isLoading || _quotes.value.cursor == null) return
                    load(kind = kind, reset = false)
                }
            }
        }

        private fun load(
            kind: EngagementKind,
            reset: Boolean,
        ) {
            if (postUri.isBlank()) return
            viewModelScope.launch {
                when (kind) {
                    EngagementKind.LIKES -> {
                        val cursor = if (reset) null else _likedBy.value.cursor
                        _likedBy.update {
                            if (reset) {
                                it.copy(isLoading = true, error = null)
                            } else {
                                it.copy(isLoadingMore = true, error = null)
                            }
                        }
                        threadRepository
                            .getPostLikes(postUri, cursor = cursor, limit = 50)
                            .onSuccess { res ->
                                val next = nextCursor(kind, reset, cursor, res.cursor)
                                _likedBy.update { current ->
                                    val newItems = (if (reset) res.users else current.items + res.users).distinctBy { it.did }
                                    current.copy(
                                        items = newItems,
                                        cursor = next,
                                        isLoading = false,
                                        isLoadingMore = false,
                                        error = null,
                                    )
                                }
                            }.onFailure { e ->
                                Timber.e(e, "Failed to load likes")
                                _likedBy.update {
                                    it.copy(
                                        isLoading = false,
                                        isLoadingMore = false,
                                        error = e.message ?: "Failed to load likes",
                                    )
                                }
                            }
                    }
                    EngagementKind.REPOSTS -> {
                        val cursor = if (reset) null else _repostedBy.value.cursor
                        _repostedBy.update {
                            if (reset) {
                                it.copy(isLoading = true, error = null)
                            } else {
                                it.copy(isLoadingMore = true, error = null)
                            }
                        }
                        threadRepository
                            .getPostReposts(postUri, cursor = cursor, limit = 50)
                            .onSuccess { res ->
                                val next = nextCursor(kind, reset, cursor, res.cursor)
                                _repostedBy.update { current ->
                                    val newItems = (if (reset) res.users else current.items + res.users).distinctBy { it.did }
                                    current.copy(
                                        items = newItems,
                                        cursor = next,
                                        isLoading = false,
                                        isLoadingMore = false,
                                        error = null,
                                    )
                                }
                            }.onFailure { e ->
                                Timber.e(e, "Failed to load reposts")
                                _repostedBy.update {
                                    it.copy(
                                        isLoading = false,
                                        isLoadingMore = false,
                                        error =
                                            e.message ?: "Failed to load reposts",
                                    )
                                }
                            }
                    }
                    EngagementKind.QUOTES -> {
                        val cursor = if (reset) null else _quotes.value.cursor
                        _quotes.update {
                            if (reset) {
                                it.copy(isLoading = true, error = null)
                            } else {
                                it.copy(isLoadingMore = true, error = null)
                            }
                        }
                        threadRepository
                            .getPostQuotes(postUri, cursor = cursor, limit = 50)
                            .onSuccess { res ->
                                val mapped =
                                    withContext(defaultDispatcher) {
                                        res.posts.mapNotNull { it.toFeedPost(includeAuthorModeration = true) }
                                    }
                                val next = nextCursor(kind, reset, cursor, res.cursor)
                                _quotes.update { current ->
                                    val newItems = (if (reset) mapped else current.items + mapped).distinctBy { it.uri }
                                    current.copy(
                                        items = newItems,
                                        cursor = next,
                                        isLoading = false,
                                        isLoadingMore = false,
                                        error = null,
                                    )
                                }
                            }.onFailure { e ->
                                Timber.e(e, "Failed to load quotes")
                                _quotes.update {
                                    it.copy(
                                        isLoading = false,
                                        isLoadingMore = false,
                                        error = e.message ?: "Failed to load quotes",
                                    )
                                }
                            }
                    }
                }
            }
        }
    }

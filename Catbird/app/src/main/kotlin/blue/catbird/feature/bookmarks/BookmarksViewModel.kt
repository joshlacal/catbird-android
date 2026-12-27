package blue.catbird.feature.bookmarks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.toFeedPost
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkViewItemUnion
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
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

enum class BookmarkLoadFailure { Refresh, More }

data class BookmarksUiState(
    val posts: List<FeedPost> = emptyList(),
    val cursor: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isRefreshing: Boolean = false,
    val loadFailure: BookmarkLoadFailure? = null,
    val error: String? = null,
    /** One-shot: a bookmark was just removed; the screen offers Undo, then calls [BookmarksViewModel.consumeRemoval]. */
    val recentlyRemoved: FeedPost? = null,
) {
    val hasMore: Boolean get() = cursor != null
}

@HiltViewModel
class BookmarksViewModel
    @Inject
    constructor(
        private val bookmarkRepository: BookmarkRepository,
        private val postInteractionRepository: PostInteractionRepository,
        private val postInteractionService: PostInteractionService,
        private val postShadowManager: PostShadowManager,
    ) : ViewModel() {
        private val _rawPosts = MutableStateFlow<List<FeedPost>>(emptyList())
        private val _uiState = MutableStateFlow(BookmarksUiState(isLoading = true))
        val uiState: StateFlow<BookmarksUiState> =
            combine(_uiState, _rawPosts, postShadowManager.revision) { state, rawPosts, _ ->
                // Shadow state is flipped optimistically by BookmarkRepository.toggle and rolled back on
                // failure, so filtering on it removes a post at once and restores it if the delete fails.
                val merged = rawPosts.mapNotNull { postShadowManager.mergeInto(it) }.filter { it.isBookmarked }
                state.copy(posts = merged)
            }.stateIn(viewModelScope, SharingStarted.Eagerly, BookmarksUiState(isLoading = true))

        private var loadJob: Job? = null

        init {
            viewModelScope.launch {
                bookmarkRepository
                    .migrateLocalBookmarksIfNeeded()
                    .onSuccess { count ->
                        if (count > 0) Timber.i("Migrated $count local bookmarks to server")
                    }.onFailure { Timber.w(it, "Bookmark migration failed") }
            }
            loadBookmarks(reset = true)
        }

        fun refresh() {
            loadBookmarks(reset = true, isPullRefresh = true)
        }

        fun loadMore() {
            val state = _uiState.value
            val busy = state.isLoadingMore || state.isLoading || state.isRefreshing
            if (state.cursor == null || busy) return
            loadBookmarks(reset = false)
        }

        private fun loadBookmarks(
            reset: Boolean,
            isPullRefresh: Boolean = false,
        ) {
            // Flip the in-flight flags synchronously so a second loadMore() before the coroutine
            // starts cannot fetch the same cursor twice.
            val cursor = if (reset) null else _uiState.value.cursor
            _uiState.update {
                when {
                    isPullRefresh -> it.copy(isRefreshing = true, isLoadingMore = false, loadFailure = null)
                    reset -> it.copy(isLoading = true, isLoadingMore = false, loadFailure = null)
                    else -> it.copy(isLoadingMore = true, loadFailure = null)
                }
            }
            // A reset supersedes any page still in flight, so a stale page never appends to fresh data.
            if (reset) loadJob?.cancel()
            loadJob =
                viewModelScope.launch {
                    bookmarkRepository
                        .getBookmarks(cursor = cursor, limit = PAGE_SIZE)
                        .also { ensureActive() }
                        .onSuccess { page ->
                            // Every item from getBookmarks is bookmarked by definition; the server may omit
                            // viewer.bookmarked, and toggle() reads this flag to decide create vs delete.
                            val domainPosts =
                                page.items.mapNotNull { bookmarkView ->
                                    when (val itemUnion = bookmarkView.item) {
                                        is AppBskyBookmarkDefsBookmarkViewItemUnion.PostView ->
                                            itemUnion.value.toFeedPost()?.copy(isBookmarked = true)
                                        else -> null
                                    }
                                }

                            if (reset) {
                                _rawPosts.value = domainPosts.distinctBy { it.uri }
                            } else {
                                _rawPosts.update { current ->
                                    (current + domainPosts).distinctBy { it.uri }
                                }
                            }

                            _uiState.update {
                                it.copy(
                                    cursor = page.cursor?.takeUnless { it.isBlank() || it == cursor },
                                    isLoading = false,
                                    isLoadingMore = false,
                                    isRefreshing = false,
                                    loadFailure = null,
                                )
                            }
                        }.onFailure { e ->
                            Timber.e(e, "Failed to load bookmarks")
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    isLoadingMore = false,
                                    isRefreshing = false,
                                    loadFailure = if (reset) BookmarkLoadFailure.Refresh else BookmarkLoadFailure.More,
                                )
                            }
                        }
                }
        }

        fun removeBookmark(post: FeedPost) {
            // toggle() is direction-blind: only call it while the post is still bookmarked, so a
            // double tap or swipe-after-tap cannot turn a removal into a re-add.
            val current = postShadowManager.mergeInto(post) ?: return
            if (!current.isBookmarked) return
            viewModelScope.launch {
                postInteractionService
                    .toggleBookmark(current)
                    .onSuccess { _uiState.update { it.copy(recentlyRemoved = current) } }
                    .onFailure { e ->
                        Timber.e(e, "Failed to remove bookmark")
                        _uiState.update { it.copy(error = e.message ?: "Couldn't remove bookmark") }
                    }
            }
        }

        fun undoRemove(post: FeedPost) {
            val current = postShadowManager.mergeInto(post) ?: return
            if (current.isBookmarked) return
            viewModelScope.launch {
                postInteractionService
                    .toggleBookmark(current)
                    .onFailure { e ->
                        Timber.e(e, "Failed to restore bookmark")
                        _uiState.update { it.copy(error = e.message ?: "Couldn't restore bookmark") }
                    }
            }
        }

        fun consumeRemoval() {
            _uiState.update { it.copy(recentlyRemoved = null) }
        }

        fun toggleLike(post: FeedPost) {
            viewModelScope.launch {
                postInteractionRepository.toggleLike(post)
            }
        }

        fun toggleRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionRepository.toggleRepost(post)
            }
        }

        fun clearError() {
            _uiState.update { it.copy(error = null) }
        }

        private companion object {
            const val PAGE_SIZE = 50
        }
    }

internal fun List<FeedPost>.matchingBookmarks(query: String): List<FeedPost> {
    val term = query.trim()
    if (term.isEmpty()) return this
    return filter { post ->
        post.text.contains(term, ignoreCase = true) ||
            post.author.displayName?.contains(term, ignoreCase = true) == true ||
            "@${post.author.handle}".contains(term, ignoreCase = true)
    }
}

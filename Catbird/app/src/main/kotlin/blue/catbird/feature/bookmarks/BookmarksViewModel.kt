package blue.catbird.feature.bookmarks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.toDomainModel
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkView
import blue.catbird.data.repository.toFeedPost
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkViewItemUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class BookmarksUiState(
    val posts: List<FeedPost> = emptyList(),
    val cursor: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class BookmarksViewModel @Inject constructor(
    private val bookmarkRepository: BookmarkRepository,
    private val postInteractionRepository: PostInteractionRepository,
    private val postInteractionService: PostInteractionService,
    private val postShadowManager: PostShadowManager,
) : ViewModel() {

    private val _rawPosts = MutableStateFlow<List<FeedPost>>(emptyList())
    private val _uiState = MutableStateFlow(BookmarksUiState())
    val uiState: StateFlow<BookmarksUiState> = combine(_uiState, _rawPosts, postShadowManager.revision) { state, rawPosts, _ ->
        val merged = rawPosts.mapNotNull { postShadowManager.mergeInto(it) }
        state.copy(posts = merged)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BookmarksUiState(isLoading = true))

    init {
        viewModelScope.launch {
            bookmarkRepository.migrateLocalBookmarksIfNeeded()
                .onSuccess { count ->
                    if (count > 0) Timber.i("Migrated $count local bookmarks to server")
                }
                .onFailure { Timber.w(it, "Bookmark migration failed") }
        }
        loadBookmarks(reset = true)
    }

    fun refresh() {
        loadBookmarks(reset = true)
    }

    fun loadMore() {
        val currentCursor = _uiState.value.cursor ?: return
        if (_uiState.value.isLoadingMore || _uiState.value.isLoading) return
        loadBookmarks(reset = false)
    }

    private fun loadBookmarks(reset: Boolean) {
        viewModelScope.launch {
            val cursor = if (reset) null else _uiState.value.cursor
            _uiState.update {
                if (reset) it.copy(isLoading = true, error = null)
                else it.copy(isLoadingMore = true, error = null)
            }

            bookmarkRepository.getBookmarks(cursor = cursor, limit = 50)
                .onSuccess { page ->
                    val domainPosts = page.items.mapNotNull { bookmarkView ->
                        when (val itemUnion = bookmarkView.item) {
                            is AppBskyBookmarkDefsBookmarkViewItemUnion.PostView -> itemUnion.value.toFeedPost()
                            else -> null
                        }
                    }

                    if (reset) {
                        _rawPosts.value = domainPosts
                    } else {
                        _rawPosts.update { current ->
                            (current + domainPosts).distinctBy { it.uri }
                        }
                    }

                    _uiState.update {
                        it.copy(
                            cursor = page.cursor,
                            isLoading = false,
                            isLoadingMore = false,
                            error = null
                        )
                    }
                }
                .onFailure { e ->
                    Timber.e(e, "Failed to load bookmarks")
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            error = e.message ?: "Failed to load bookmarks"
                        )
                    }
                }
        }
    }

    fun removeBookmark(post: FeedPost) {
        viewModelScope.launch {
            postInteractionService.toggleBookmark(post)
                .onFailure { e ->
                    Timber.e(e, "Failed to remove bookmark")
                }
        }
    }

    fun undoRemove(post: FeedPost) {
        viewModelScope.launch {
            postInteractionService.toggleBookmark(post)
                .onFailure { e ->
                    Timber.e(e, "Failed to restore bookmark")
                }
        }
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
}

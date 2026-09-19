package blue.catbird.feature.thread

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.LikeUser
import blue.catbird.domain.model.RepostUser
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.net.URLDecoder
import javax.inject.Inject

enum class EngagementKind { LIKES, REPOSTS, QUOTES }

data class EngagementUiState<T>(
    val items: List<T> = emptyList(),
    val cursor: String? = null,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class PostEngagementViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val threadRepository: ThreadRepository,
    private val postInteractionRepository: PostInteractionRepository,
) : ViewModel() {

    val postUri: String = URLDecoder.decode(
        savedStateHandle["postUri"] ?: "",
        "UTF-8"
    )

    private val _likedBy = MutableStateFlow(EngagementUiState<LikeUser>())
    val likedBy: StateFlow<EngagementUiState<LikeUser>> = _likedBy.asStateFlow()

    private val _repostedBy = MutableStateFlow(EngagementUiState<RepostUser>())
    val repostedBy: StateFlow<EngagementUiState<RepostUser>> = _repostedBy.asStateFlow()

    private val _quotes = MutableStateFlow(EngagementUiState<AppBskyFeedDefsPostView>())
    val quotes: StateFlow<EngagementUiState<AppBskyFeedDefsPostView>> = _quotes.asStateFlow()

    fun loadInitial(kind: EngagementKind) {
        when (kind) {
            EngagementKind.LIKES -> if (_likedBy.value.items.isEmpty()) refresh(kind)
            EngagementKind.REPOSTS -> if (_repostedBy.value.items.isEmpty()) refresh(kind)
            EngagementKind.QUOTES -> if (_quotes.value.items.isEmpty()) refresh(kind)
        }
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

    private fun load(kind: EngagementKind, reset: Boolean) {
        if (postUri.isBlank()) return
        viewModelScope.launch {
            when (kind) {
                EngagementKind.LIKES -> {
                    val cursor = if (reset) null else _likedBy.value.cursor
                    _likedBy.update {
                        if (reset) it.copy(isLoading = true, error = null)
                        else it.copy(isLoadingMore = true, error = null)
                    }
                    threadRepository.getPostLikes(postUri, cursor = cursor, limit = 50)
                        .onSuccess { res ->
                            _likedBy.update { current ->
                                val newItems = if (reset) res.users else (current.items + res.users).distinctBy { it.did }
                                current.copy(
                                    items = newItems,
                                    cursor = res.cursor,
                                    isLoading = false,
                                    isLoadingMore = false,
                                    error = null
                                )
                            }
                        }
                        .onFailure { e ->
                            Timber.e(e, "Failed to load likes")
                            _likedBy.update { it.copy(isLoading = false, isLoadingMore = false, error = e.message ?: "Failed to load likes") }
                        }
                }
                EngagementKind.REPOSTS -> {
                    val cursor = if (reset) null else _repostedBy.value.cursor
                    _repostedBy.update {
                        if (reset) it.copy(isLoading = true, error = null)
                        else it.copy(isLoadingMore = true, error = null)
                    }
                    threadRepository.getPostReposts(postUri, cursor = cursor, limit = 50)
                        .onSuccess { res ->
                            _repostedBy.update { current ->
                                val newItems = if (reset) res.users else (current.items + res.users).distinctBy { it.did }
                                current.copy(
                                    items = newItems,
                                    cursor = res.cursor,
                                    isLoading = false,
                                    isLoadingMore = false,
                                    error = null
                                )
                            }
                        }
                        .onFailure { e ->
                            Timber.e(e, "Failed to load reposts")
                            _repostedBy.update { it.copy(isLoading = false, isLoadingMore = false, error = e.message ?: "Failed to load reposts") }
                        }
                }
                EngagementKind.QUOTES -> {
                    val cursor = if (reset) null else _quotes.value.cursor
                    _quotes.update {
                        if (reset) it.copy(isLoading = true, error = null)
                        else it.copy(isLoadingMore = true, error = null)
                    }
                    threadRepository.getPostQuotes(postUri, cursor = cursor, limit = 50)
                        .onSuccess { res ->
                            _quotes.update { current ->
                                val newItems = if (reset) res.posts else (current.items + res.posts).distinctBy { it.uri.value }
                                current.copy(
                                    items = newItems,
                                    cursor = res.cursor,
                                    isLoading = false,
                                    isLoadingMore = false,
                                    error = null
                                )
                            }
                        }
                        .onFailure { e ->
                            Timber.e(e, "Failed to load quotes")
                            _quotes.update { it.copy(isLoading = false, isLoadingMore = false, error = e.message ?: "Failed to load quotes") }
                        }
                }
            }
        }
    }
}

package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.LikeUser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class LabelerLikedByUiState(
    val likes: List<LikeUser> = emptyList(),
    val cursor: String? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class LabelerLikedByViewModel
    @Inject
    constructor(
        private val threadRepository: ThreadRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        val did: String = savedStateHandle.get<String>("did") ?: ""
        val uri = "at://$did/app.bsky.labeler.service/self"

        private val _uiState = MutableStateFlow(LabelerLikedByUiState())
        val uiState: StateFlow<LabelerLikedByUiState> = _uiState.asStateFlow()

        init {
            loadLikes(reset = true)
        }

        fun loadLikes(
            reset: Boolean,
            isRefresh: Boolean = false,
        ) {
            if (did.isBlank()) return
            viewModelScope.launch {
                val cursor = if (reset) null else _uiState.value.cursor
                _uiState.update {
                    it.copy(
                        isLoading = reset && !isRefresh,
                        isRefreshing = reset && isRefresh,
                        isLoadingMore = !reset,
                        error = null,
                    )
                }

                threadRepository
                    .getPostLikes(uri = uri, cursor = cursor)
                    .onSuccess { likesList ->
                        _uiState.update { state ->
                            state.copy(
                                likes = if (reset) likesList.users else state.likes + likesList.users,
                                cursor = likesList.cursor,
                                isLoading = false,
                                isRefreshing = false,
                                isLoadingMore = false,
                            )
                        }
                    }.onFailure { e ->
                        Timber.e(e, "Failed to load likes for labeler $did")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Couldn't load likes",
                                fallbackMessage = "We couldn't load likes right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isLoadingMore = false,
                                error = mapped.message,
                            )
                        }
                    }
            }
        }

        fun loadMore() {
            val state = _uiState.value
            if (state.cursor == null || state.isLoadingMore) return
            loadLikes(reset = false)
        }
    }

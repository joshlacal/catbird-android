package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.LikeUser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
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

        private var initialLoadJob: Job? = null
        private var loadMoreJob: Job? = null

        init {
            loadLikes(reset = true)
        }

        fun loadLikes(
            reset: Boolean,
            isRefresh: Boolean = false,
        ) {
            if (did.isBlank()) return
            val current = _uiState.value
            if (!canStartLoad(reset = reset, current = current)) return

            if (reset) {
                loadMoreJob?.cancel()
                loadMoreJob = null
            }

            val requestCursor = if (reset) null else current.cursor
            _uiState.update {
                it.copy(
                    isLoading = reset && !isRefresh,
                    isRefreshing = reset && isRefresh,
                    isLoadingMore = !reset,
                    error = null,
                )
            }

            val job =
                viewModelScope.launch {
                    val result = threadRepository.getPostLikes(uri = uri, cursor = requestCursor)
                    ensureActive()
                    result
                        .onSuccess { likesList ->
                            val nextCursor = likesList.cursor?.takeUnless { !reset && it == requestCursor }
                            _uiState.update { state ->
                                val updatedLikes =
                                    if (reset) {
                                        likesList.users.distinctBy { it.did }
                                    } else {
                                        (state.likes + likesList.users).distinctBy { it.did }
                                    }
                                state.copy(
                                    likes = updatedLikes,
                                    cursor = nextCursor,
                                    isLoading = false,
                                    isRefreshing = false,
                                    isLoadingMore = false,
                                )
                            }
                        }.onFailure(::handleLikesFailure)
                }
            if (reset) {
                initialLoadJob = job
            } else {
                loadMoreJob = job
            }
        }

        private fun handleLikesFailure(e: Throwable) {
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

        private fun canStartLoad(
            reset: Boolean,
            current: LabelerLikedByUiState,
        ): Boolean =
            if (reset) {
                initialLoadJob?.isActive != true
            } else {
                val hasActiveJob = initialLoadJob?.isActive == true || loadMoreJob?.isActive == true
                val isStateBusy = current.isLoading || current.isRefreshing || current.isLoadingMore
                !hasActiveJob && !isStateBusy && current.cursor != null
            }

        fun loadMore() {
            val state = _uiState.value
            val isBusy = state.isLoading || state.isRefreshing || state.isLoadingMore
            if (state.cursor == null || isBusy) return
            loadLikes(reset = false)
        }
    }

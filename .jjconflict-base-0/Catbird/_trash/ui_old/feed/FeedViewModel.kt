package blue.catbird.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedType
import blue.catbird.services.feed.FeedStateManager
import blue.catbird.services.feed.FeedStateStore
import blue.catbird.services.feed.FeedTuner
import blue.catbird.services.feed.PostShadowManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class FeedViewModel @Inject constructor(
  private val feedStateStore: FeedStateStore,
  private val feedRepository: FeedRepository,
  private val postShadowManager: PostShadowManager,
  private val sessionManager: SessionManager,
) : ViewModel() {

  companion object {
    private const val TAG = "FeedViewModel"
  }

  private var currentManager: FeedStateManager? = null

  private val _slices = MutableStateFlow<List<FeedTuner.FeedSlice>>(emptyList())
  val slices: StateFlow<List<FeedTuner.FeedSlice>> = _slices.asStateFlow()

  private val _uiState = MutableStateFlow<FeedUiState>(FeedUiState.Loading)
  val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

  init {
    setFeedType(FeedType.Timeline)
  }

  fun setFeedType(feedType: FeedType) {
    val userDID = sessionManager.getSession()?.did ?: "anonymous"
    val manager = feedStateStore.getManager(feedType, userDID, viewModelScope)
    currentManager = manager

    viewModelScope.launch {
      combine(
        manager.slices,
        manager.loadingState,
        manager.hasReachedEnd,
        manager.errorMessage,
      ) { slices, loadingState, hasReachedEnd, errorMessage ->
        _slices.value = slices
        when (loadingState) {
          FeedStateManager.LoadingState.LOADING -> {
            if (slices.isEmpty()) FeedUiState.Loading
            else toSuccess(slices, isRefreshing = false, isLoadingMore = false, hasReachedEnd)
          }
          FeedStateManager.LoadingState.REFRESHING ->
            toSuccess(slices, isRefreshing = true, isLoadingMore = false, hasReachedEnd)
          FeedStateManager.LoadingState.LOADING_MORE ->
            toSuccess(slices, isRefreshing = false, isLoadingMore = true, hasReachedEnd)
          FeedStateManager.LoadingState.ERROR ->
            if (slices.isEmpty()) FeedUiState.Error(errorMessage ?: "Unknown error")
            else toSuccess(slices, isRefreshing = false, isLoadingMore = false, hasReachedEnd)
          FeedStateManager.LoadingState.IDLE ->
            toSuccess(slices, isRefreshing = false, isLoadingMore = false, hasReachedEnd)
        }
      }.collect { state ->
        _uiState.value = state
      }
    }

    if (manager.slices.value.isEmpty() && manager.loadingState.value == FeedStateManager.LoadingState.IDLE) {
      manager.loadInitialData()
    }
  }

  fun refresh() {
    currentManager?.refresh()
  }

  fun loadMore() {
    currentManager?.loadMore()
  }

  fun switchFeed(feedUri: String?) {
    val feedType = if (feedUri != null) FeedType.CustomFeed(feedUri) else FeedType.Timeline
    setFeedType(feedType)
  }

  fun getPostViewModel(post: FeedPost): FeedPostViewModel {
    return currentManager?.getPostViewModel(post)
      ?: FeedPostViewModel(post, postShadowManager)
  }

  fun onLikeToggle(post: FeedPost) {
    val vm = getPostViewModel(post)
    val wasLiked = vm.isLiked
    val originalCount = vm.likeCount
    val originalUri = postShadowManager.getShadow(post.uri)?.likeUri
    vm.optimisticToggleLike()

    viewModelScope.launch {
      if (wasLiked) {
        val likeUri = originalUri ?: post.likeUri ?: return@launch
        feedRepository.unlikePost(likeUri).onFailure {
          Timber.e(it, "Unlike failed, reverting")
          vm.revertLike(true, originalCount, originalUri)
        }
      } else {
        feedRepository.likePost(post.uri, post.cid).fold(
          onSuccess = { newLikeUri -> vm.confirmLike(newLikeUri) },
          onFailure = {
            Timber.e(it, "Like failed, reverting")
            vm.revertLike(false, originalCount, null)
          },
        )
      }
    }
  }

  fun onRepostToggle(post: FeedPost) {
    val vm = getPostViewModel(post)
    val wasReposted = vm.isReposted
    val originalCount = vm.repostCount
    val originalUri = postShadowManager.getShadow(post.uri)?.repostUri
    vm.optimisticToggleRepost()

    viewModelScope.launch {
      if (wasReposted) {
        val repostUri = originalUri ?: post.repostUri ?: return@launch
        feedRepository.deleteRepost(repostUri).onFailure {
          Timber.e(it, "Delete repost failed, reverting")
          vm.revertRepost(true, originalCount, originalUri)
        }
      } else {
        feedRepository.repost(post.uri, post.cid).fold(
          onSuccess = { newUri -> vm.confirmRepost(newUri) },
          onFailure = {
            Timber.e(it, "Repost failed, reverting")
            vm.revertRepost(false, originalCount, null)
          },
        )
      }
    }
  }

  fun onDeletePost(post: FeedPost) {
    viewModelScope.launch {
      val current = _slices.value
      _slices.value = current.map { slice ->
        slice.copy(items = slice.items.filter { it.post.uri != post.uri })
      }.filter { it.items.isNotEmpty() }

      feedRepository.deletePost(post.uri).onFailure {
        Timber.e(it, "Delete post failed, restoring")
        _slices.value = current
      }
    }
  }

  private fun toSuccess(
    slices: List<FeedTuner.FeedSlice>,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    hasReachedEnd: Boolean,
  ): FeedUiState.Success {
    val posts = slices.flatMap { slice -> slice.items.map { it.post } }
    return FeedUiState.Success(
      posts = posts,
      slices = slices,
      isRefreshing = isRefreshing,
      isLoadingMore = isLoadingMore,
      hasMore = !hasReachedEnd,
    )
  }
}

sealed class FeedUiState {
  data object Loading : FeedUiState()
  data class Success(
    val posts: List<FeedPost>,
    val slices: List<FeedTuner.FeedSlice> = emptyList(),
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
  ) : FeedUiState()
  data class Error(val message: String) : FeedUiState()
}

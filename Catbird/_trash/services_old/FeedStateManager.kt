package blue.catbird.services.feed

import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedState
import blue.catbird.domain.model.FeedType
import blue.catbird.services.moderation.ContentFilterService
import blue.catbird.ui.feed.FeedPostViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

class FeedStateManager(
  val feedType: FeedType,
  private val feedRepository: FeedRepository,
  private val feedTuner: FeedTuner,
  private val contentFilterService: ContentFilterService,
  private val postShadowManager: PostShadowManager,
  private val coroutineScope: CoroutineScope,
) {
  companion object {
    private const val TAG = "FeedStateManager"
  }

  enum class LoadingState { IDLE, LOADING, REFRESHING, LOADING_MORE, ERROR }

  private val _slices = MutableStateFlow<List<FeedTuner.FeedSlice>>(emptyList())
  val slices: StateFlow<List<FeedTuner.FeedSlice>> = _slices.asStateFlow()

  private val _loadingState = MutableStateFlow(LoadingState.IDLE)
  val loadingState: StateFlow<LoadingState> = _loadingState.asStateFlow()

  private val _hasReachedEnd = MutableStateFlow(false)
  val hasReachedEnd: StateFlow<Boolean> = _hasReachedEnd.asStateFlow()

  private val _errorMessage = MutableStateFlow<String?>(null)
  val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

  private var currentCursor: String? = null
  private val rawPosts = mutableListOf<FeedPost>()
  private val viewModelCache = ConcurrentHashMap<String, FeedPostViewModel>()

  fun loadInitialData() {
    currentCursor = null
    rawPosts.clear()
    feedTuner.resetDeduplication()
    _loadingState.value = LoadingState.LOADING
    loadFeed(cursor = null, append = false)
  }

  fun loadMore() {
    if (_loadingState.value == LoadingState.LOADING_MORE || _hasReachedEnd.value) return
    _loadingState.value = LoadingState.LOADING_MORE
    loadFeed(cursor = currentCursor, append = true)
  }

  fun refresh() {
    currentCursor = null
    rawPosts.clear()
    feedTuner.resetDeduplication()
    _loadingState.value = LoadingState.REFRESHING
    loadFeed(cursor = null, append = false)
  }

  fun getPostViewModel(post: FeedPost): FeedPostViewModel {
    return viewModelCache.getOrPut(post.uri) {
      FeedPostViewModel(post, postShadowManager).also { it.initializeShadow() }
    }
  }

  fun onCleared() {
    viewModelCache.clear()
  }

  private fun loadFeed(cursor: String?, append: Boolean) {
    coroutineScope.launch {
      val feedFlow = when (feedType) {
        is FeedType.Timeline -> feedRepository.getTimeline(cursor)
        is FeedType.CustomFeed -> feedRepository.getCustomFeed(feedType.uri, cursor)
        is FeedType.AuthorFeed -> feedRepository.getAuthorFeed(feedType.did, cursor)
        is FeedType.AuthorLikes -> feedRepository.getAuthorFeed(feedType.did, cursor)
        is FeedType.ListFeed -> feedRepository.getCustomFeed(feedType.listUri, cursor)
      }

      feedFlow.collect { feedState ->
        when (feedState) {
          is FeedState.Loading -> { /* already set */ }
          is FeedState.Success -> {
            currentCursor = feedState.cursor
            _hasReachedEnd.value = !feedState.hasMore

            if (append) {
              rawPosts.addAll(feedState.posts)
            } else {
              rawPosts.clear()
              rawPosts.addAll(feedState.posts)
            }

            val tunerSettings = FeedTuner.TunerSettings()
            val newSlices = feedTuner.tune(
              if (append) feedState.posts else rawPosts,
              tunerSettings,
            )

            if (append) {
              _slices.value = _slices.value + newSlices
            } else {
              _slices.value = newSlices
            }

            _loadingState.value = LoadingState.IDLE
            _errorMessage.value = null
          }
          is FeedState.Error -> {
            Timber.e("Feed load error: ${feedState.message}")
            _errorMessage.value = feedState.message
            _loadingState.value = LoadingState.ERROR
          }
        }
      }
    }
  }
}

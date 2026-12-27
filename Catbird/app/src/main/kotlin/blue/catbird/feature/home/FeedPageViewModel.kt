package blue.catbird.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.data.feed.FeedPageState
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.projectSmartFilterRows
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.smartfilters.SmartFilterStore
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.interactions.toggleLikeWithFeedback
import blue.catbird.services.interactions.toggleRepostWithFeedback
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class FeedPageViewModel
    @Inject
    constructor(
        private val pagerFactory: FeedPagerFactory,
        private val feedbackManager: FeedFeedbackManager,
        private val postInteractionService: PostInteractionService,
        private val preferencesRepository: PreferencesRepository,
        private val smartFilters: SmartFilterStore,
    ) : ViewModel() {
        private var pager: FeedPager? = null
        private var feedbackSession: FeedFeedbackSession? = null
        private var feedbackErrorJob: Job? = null

        private val _state = MutableStateFlow(FeedPageState(isLoading = true))
        val state: StateFlow<FeedPageState> = _state.asStateFlow()

        private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val messages: SharedFlow<String> = _messages.asSharedFlow()

        private val revealedFilters = MutableStateFlow(emptySet<FeedRow.CollapsedByFilter>())

        private val _hasNew = MutableStateFlow(false)
        val hasNew: StateFlow<Boolean> = _hasNew.asStateFlow()

        private val _feedbackEnabled = MutableStateFlow(false)
        val feedbackEnabled: StateFlow<Boolean> = _feedbackEnabled.asStateFlow()

        private var isFocused = false
        private var pollJob: Job? = null
        private var lastFetchTime = 0L

        fun initDescriptor(
            descriptor: FeedDescriptor,
            sourceInfo: FeedSourceInfo? = null,
            userDid: String = "",
            followingFallbackToDiscover: Boolean = false,
        ) {
            if (pager != null) {
                if (sourceInfo != null) {
                    updateSourceInfo(sourceInfo)
                }
                return
            }

            val p =
                pagerFactory.create(
                    scope = viewModelScope,
                    descriptor = descriptor,
                    userDid = userDid,
                    followingFallbackToDiscover = followingFallbackToDiscover,
                )
            pager = p
            if (sourceInfo != null || feedbackSession == null) {
                attachFeedbackSession(sourceInfo)
            }
            lastFetchTime = System.currentTimeMillis()

            viewModelScope.launch {
                val pages =
                    if (descriptor == FeedDescriptor.Following && userDid.isNotBlank()) {
                        val rules =
                            smartFilters.observe(userDid).catch {
                                Timber.w(it, "Could not read Following filters")
                                emit(emptyList())
                            }
                        combine(p.state, rules, revealedFilters) { page, filters, revealed ->
                            val rows = projectSmartFilterRows(page.rows, userDid, filters, revealed)
                            if (rows === page.rows) page else page.copy(rows = rows)
                        }.flowOn(Dispatchers.Default)
                    } else {
                        p.state
                    }
                pages.collect { pagerState ->
                    if (_state.value.isLoading && !pagerState.isLoading) {
                        lastFetchTime = System.currentTimeMillis()
                    }
                    _state.value = pagerState
                }
            }
        }

        fun updateSourceInfo(sourceInfo: FeedSourceInfo?) {
            attachFeedbackSession(sourceInfo)
        }

        private fun attachFeedbackSession(sourceInfo: FeedSourceInfo?) {
            val session = feedbackManager.sessionFor(sourceInfo)
            _feedbackEnabled.value = session.enabled
            if (feedbackSession === session) return
            feedbackSession?.flush()
            feedbackSession = session
            feedbackErrorJob?.cancel()
            feedbackErrorJob =
                if (session.enabled) {
                    viewModelScope.launch {
                        session.errors.collect { error ->
                            val message =
                                when (error.event) {
                                    FeedInteractionEvent.REQUEST_LESS -> "Couldn't send Show less feedback"
                                    FeedInteractionEvent.REQUEST_MORE -> "Couldn't send Show more feedback"
                                    else -> null
                                }
                            if (message != null) {
                                _messages.tryEmit(message)
                            }
                        }
                    }
                } else {
                    null
                }
        }

        fun setPageFocused(focused: Boolean) {
            isFocused = focused
            pollJob?.cancel()
            if (focused) {
                val elapsed = System.currentTimeMillis() - lastFetchTime
                if (lastFetchTime > 0L && elapsed > 60_000 && !_hasNew.value && !_state.value.isLoading) {
                    checkNewPosts()
                }
                startPolling()
            }
        }

        fun revealFilter(row: FeedRow.CollapsedByFilter) {
            revealedFilters.update { it + row }
        }

        fun refresh() {
            lastFetchTime = System.currentTimeMillis()
            pager?.refresh(truncate = true)
            _hasNew.value = false
        }

        fun loadMore() {
            pager?.loadMore()
        }

        fun retryLoadMore() {
            pager?.retryLoadMore()
        }

        fun onLoadLatest() {
            refresh()
        }

        fun onItemVisible(row: FeedRow) {
            if (row is FeedRow.Slice) {
                val itemPost = row.slice.items.getOrNull(row.indexInSlice) ?: row.slice.post
                feedbackSession?.onItemSeen(
                    postUri = itemPost.uri,
                    feedContext = itemPost.feedContext ?: row.slice.feedContext,
                    reqId = itemPost.reqId ?: row.slice.reqId,
                )
            }
        }

        fun toggleLike(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleLikeWithFeedback(post, feedbackSession)
            }
        }

        fun toggleRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepostWithFeedback(post, feedbackSession)
            }
        }

        fun toggleBookmark(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleBookmark(post)
            }
        }

        fun showLess(
            postUri: String,
            feedContext: String? = null,
            reqId: String? = null,
        ) {
            pager?.showLess(postUri)
            feedbackSession?.send(
                event = FeedInteractionEvent.REQUEST_LESS,
                postUri = postUri,
                feedContext = feedContext,
                reqId = reqId,
            )
            feedbackSession?.flush()
        }

        fun showMore(
            postUri: String,
            feedContext: String? = null,
            reqId: String? = null,
        ) {
            feedbackSession?.send(
                event = FeedInteractionEvent.REQUEST_MORE,
                postUri = postUri,
                feedContext = feedContext,
                reqId = reqId,
            )
            feedbackSession?.flush()
            if (feedbackSession?.enabled == true) {
                _messages.tryEmit(SHOW_MORE_CONFIRMATION_MESSAGE)
            }
        }

        override fun onCleared() {
            feedbackSession?.flush()
        }

        fun removeFeed(feedUri: String) {
            viewModelScope.launch {
                val prefs = preferencesRepository.preferences.value
                val match = prefs.savedFeeds.firstOrNull { it.value == feedUri }
                if (match != null) {
                    preferencesRepository.removeSavedFeeds(listOf(match.id))
                }
            }
        }

        private fun startPolling() {
            pollJob =
                viewModelScope.launch {
                    while (isActive && isFocused) {
                        delay(60_000)
                        if (!_hasNew.value) {
                            checkNewPosts()
                        }
                    }
                }
        }

        private fun checkNewPosts() {
            viewModelScope.launch {
                val p = pager ?: return@launch
                val hasNew = p.hasNewPosts()
                if (hasNew) {
                    if (_state.value.isEmpty) {
                        // Empty feed silently refetches
                        p.refresh(truncate = true)
                    } else {
                        _hasNew.value = true
                    }
                }
            }
        }

        companion object {
            const val SHOW_MORE_CONFIRMATION_MESSAGE = "We'll show more posts like this."
        }
    }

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
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

        private val _state = MutableStateFlow(FeedPageState(isLoading = true))
        val state: StateFlow<FeedPageState> = _state.asStateFlow()

        private val revealedFilters = MutableStateFlow(emptySet<FeedRow.CollapsedByFilter>())

        private val _hasNew = MutableStateFlow(false)
        val hasNew: StateFlow<Boolean> = _hasNew.asStateFlow()

        private var isFocused = false
        private var pollJob: Job? = null
        private var lastFetchTime = 0L

        fun initDescriptor(
            descriptor: FeedDescriptor,
            sourceInfo: FeedSourceInfo? = null,
            userDid: String = "",
            followingFallbackToDiscover: Boolean = false,
        ) {
            if (pager != null) return

            val p =
                pagerFactory.create(
                    scope = viewModelScope,
                    descriptor = descriptor,
                    userDid = userDid,
                    followingFallbackToDiscover = followingFallbackToDiscover,
                )
            pager = p
            feedbackSession = feedbackManager.sessionFor(sourceInfo)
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
                postInteractionService.toggleLike(post)
                feedbackSession?.send(
                    event = FeedInteractionEvent.LIKE,
                    postUri = post.uri,
                    feedContext = post.feedContext,
                    reqId = post.reqId,
                )
            }
        }

        fun toggleRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepost(post)
                feedbackSession?.send(
                    event = FeedInteractionEvent.REPOST,
                    postUri = post.uri,
                    feedContext = post.feedContext,
                    reqId = post.reqId,
                )
            }
        }

        fun toggleBookmark(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleBookmark(post)
            }
        }

        fun showLess(postUri: String) {
            pager?.showLess(postUri)
            feedbackSession?.send(
                event = FeedInteractionEvent.REQUEST_LESS,
                postUri = postUri,
                feedContext = null,
                reqId = null,
            )
        }

        fun showMore(postUri: String) {
            feedbackSession?.send(
                event = FeedInteractionEvent.REQUEST_MORE,
                postUri = postUri,
                feedContext = null,
                reqId = null,
            )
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
    }

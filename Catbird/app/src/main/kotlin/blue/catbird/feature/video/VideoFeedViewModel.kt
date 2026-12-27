package blue.catbird.feature.video

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.feed.AuthorFilter
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.interactions.toggleLikeWithFeedback
import blue.catbird.services.interactions.toggleRepostWithFeedback
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

data class VideoFeedItem(
    val post: FeedPost,
    val playlistUrl: String,
    val thumbnailUrl: String?,
    val altText: String?,
    val aspectRatio: Pair<Int, Int>?,
    val feedContext: String?,
    val reqId: String?,
)

data class VideoFeedUiState(
    val items: List<VideoFeedItem> = emptyList(),
    val currentIndex: Int = 0,
    val isLoading: Boolean = true,
    val error: String? = null,
    val errorTitle: String? = null,
)

data class VideoInteractionError(
    val message: String,
    val retry: () -> Unit,
)

@HiltViewModel
class VideoFeedViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        pagerFactory: FeedPagerFactory,
        feedbackManager: FeedFeedbackManager,
        savedFeedsHydrator: SavedFeedsHydrator,
        postInteractionService: PostInteractionService,
        profileShadowManager: ProfileShadowManager,
    ) : VideoPagerViewModel(
            savedStateHandle,
            pagerFactory,
            feedbackManager,
            savedFeedsHydrator,
            postInteractionService,
            profileShadowManager,
        )

/** Owned by the Search back stack entry. Both previews and playback use this exact moderated page. */
@HiltViewModel
class TrendingVideosViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        pagerFactory: FeedPagerFactory,
        feedbackManager: FeedFeedbackManager,
        savedFeedsHydrator: SavedFeedsHydrator,
        postInteractionService: PostInteractionService,
        profileShadowManager: ProfileShadowManager,
    ) : VideoPagerViewModel(
            savedStateHandle,
            pagerFactory,
            feedbackManager,
            savedFeedsHydrator,
            postInteractionService,
            profileShadowManager,
            FeedConstants.THE_VIDS_FEED_URI,
        )

abstract class VideoPagerViewModel
    protected constructor(
        private val savedStateHandle: SavedStateHandle,
        private val pagerFactory: FeedPagerFactory,
        private val feedbackManager: FeedFeedbackManager,
        private val savedFeedsHydrator: SavedFeedsHydrator,
        private val postInteractionService: PostInteractionService,
        private val profileShadowManager: ProfileShadowManager,
        val feedUri: String? = savedStateHandle.get<String>("feedUri"),
    ) : ViewModel() {
        val authorDid: String? = savedStateHandle.get<String>("authorDid")
        val filterWire: String? = savedStateHandle.get<String>("filter")
        val startPostUri: String? = savedStateHandle.get<String>("startPostUri")

        private val _uiState = MutableStateFlow(VideoFeedUiState())
        val uiState: StateFlow<VideoFeedUiState> = _uiState.asStateFlow()

        private val _interactionErrors = MutableSharedFlow<VideoInteractionError>(extraBufferCapacity = 4)
        val interactionErrors: SharedFlow<VideoInteractionError> = _interactionErrors.asSharedFlow()

        private var pager: FeedPager? = null
        private var feedbackSession: FeedFeedbackSession? = null
        private var hasInitializedStartIndex = false

        init {
            val descriptor =
                when {
                    !feedUri.isNullOrBlank() -> FeedDescriptor.Feedgen(feedUri)
                    !authorDid.isNullOrBlank() ->
                        FeedDescriptor.Author(
                            did = authorDid,
                            filter = if (filterWire != null) AuthorFilter.fromWire(filterWire) else AuthorFilter.POSTS_WITH_VIDEO,
                        )
                    else -> FeedDescriptor.Following
                }

            val p =
                pagerFactory.create(
                    scope = viewModelScope,
                    descriptor = descriptor,
                )
            pager = p

            if (!feedUri.isNullOrBlank()) {
                viewModelScope.launch {
                    val sourceInfo =
                        savedFeedsHydrator
                            .hydrateGenerators(listOf(feedUri))
                            .getOrNull()
                            ?.firstOrNull()
                    val session = feedbackManager.sessionFor(sourceInfo)
                    feedbackSession = session
                    val currentState = _uiState.value
                    currentState.items.getOrNull(currentState.currentIndex)?.let { activeItem ->
                        session.onItemSeen(
                            postUri = activeItem.post.uri,
                            feedContext = activeItem.feedContext,
                            reqId = activeItem.reqId,
                        )
                    }
                }
            }

            viewModelScope.launch {
                combine(p.state, profileShadowManager.filteredAuthorDids, ::Pair).collect { (pageState, hiddenDids) ->
                    val videoItems = mutableListOf<VideoFeedItem>()
                    val seenUris = mutableSetOf<String>()

                    for (slice in pageState.slices) {
                        val post = slice.post
                        if (post.author.did in hiddenDids) continue

                        val videoEmbed =
                            when (val embed = post.embed) {
                                is FeedEmbed.Video -> embed
                                is FeedEmbed.RecordWithMedia -> embed.media as? FeedEmbed.Video
                                is FeedEmbed.LinkedRecord -> embed.media as? FeedEmbed.Video
                                else -> null
                            }
                        if (videoEmbed != null && seenUris.add(post.uri)) {
                            videoItems.add(
                                VideoFeedItem(
                                    post = post,
                                    playlistUrl = videoEmbed.playlist,
                                    thumbnailUrl = videoEmbed.thumbnail,
                                    altText = videoEmbed.alt,
                                    aspectRatio = videoEmbed.aspectRatio,
                                    feedContext = post.feedContext ?: slice.feedContext,
                                    reqId = post.reqId ?: slice.reqId,
                                ),
                            )
                        }
                    }

                    val targetIndex =
                        if (!hasInitializedStartIndex && startPostUri != null) {
                            val matching = videoItems.indexOfFirst { it.post.uri == startPostUri }
                            if (matching >= 0) {
                                hasInitializedStartIndex = true
                                matching
                            } else {
                                _uiState.value.currentIndex
                            }
                        } else {
                            _uiState.value.currentIndex.coerceIn(0, (videoItems.size - 1).coerceAtLeast(0))
                        }

                    val mappedError = pageState.error?.let(UiErrorMapper::mapFeedError)
                    _uiState.value =
                        _uiState.value.copy(
                            items = videoItems,
                            currentIndex = targetIndex,
                            isLoading = pageState.isLoading && videoItems.isEmpty(),
                            error = mappedError?.message,
                            errorTitle = mappedError?.title,
                        )
                }
            }
        }

        /** Resolve by URI at tap time, since a hidden author can shift the indices between frames. */
        fun selectPreview(postUri: String?): Boolean {
            val state = _uiState.value
            val index = if (postUri == null) 0 else state.items.indexOfFirst { it.post.uri == postUri }
            if (index < 0) return false
            savedStateHandle["startPostUri"] = postUri
            hasInitializedStartIndex = true
            _uiState.value = state.copy(currentIndex = index)
            return true
        }

        fun retry() {
            pager?.refresh()
        }

        fun onPageChanged(index: Int) {
            val items = _uiState.value.items
            if (index in items.indices) {
                _uiState.value = _uiState.value.copy(currentIndex = index)
                val currentItem = items[index]
                savedStateHandle["startPostUri"] = currentItem.post.uri
                hasInitializedStartIndex = true
                feedbackSession?.onItemSeen(
                    postUri = currentItem.post.uri,
                    feedContext = currentItem.feedContext,
                    reqId = currentItem.reqId,
                )

                // Auto load more when within 3 items of the end
                if (index >= items.size - 3) {
                    pager?.loadMore()
                }
            }
        }

        fun toggleLike(post: FeedPost) {
            val item = itemFor(post.uri)
            val wasLiked = post.isLiked || post.likeUri != null
            viewModelScope.launch {
                postInteractionService
                    .toggleLikeWithFeedback(
                        post = post,
                        feedbackSession = feedbackSession,
                        feedContext = item?.feedContext ?: post.feedContext,
                        reqId = item?.reqId ?: post.reqId,
                    ).onFailure {
                        _interactionErrors.tryEmit(
                            VideoInteractionError(
                                message = if (wasLiked) "Couldn't remove like" else "Couldn't like post",
                                retry = { toggleLike(latestPost(post)) },
                            ),
                        )
                    }
            }
        }

        fun toggleRepost(post: FeedPost) {
            val item = itemFor(post.uri)
            val wasReposted = post.isReposted || post.repostUri != null
            viewModelScope.launch {
                postInteractionService
                    .toggleRepostWithFeedback(
                        post = post,
                        feedbackSession = feedbackSession,
                        feedContext = item?.feedContext ?: post.feedContext,
                        reqId = item?.reqId ?: post.reqId,
                    ).onFailure {
                        _interactionErrors.tryEmit(
                            VideoInteractionError(
                                message = if (wasReposted) "Couldn't undo repost" else "Couldn't repost",
                                retry = { toggleRepost(latestPost(post)) },
                            ),
                        )
                    }
            }
        }

        fun toggleBookmark(post: FeedPost) {
            val wasBookmarked = post.isBookmarked
            viewModelScope.launch {
                postInteractionService
                    .toggleBookmark(post)
                    .onFailure {
                        _interactionErrors.tryEmit(
                            VideoInteractionError(
                                message = if (wasBookmarked) "Couldn't remove bookmark" else "Couldn't save bookmark",
                                retry = { toggleBookmark(latestPost(post)) },
                            ),
                        )
                    }
            }
        }

        fun showMore(post: FeedPost) {
            val session = feedbackSession ?: return
            if (!session.enabled) return
            val item = itemFor(post.uri)
            session.send(
                event = FeedInteractionEvent.REQUEST_MORE,
                postUri = post.uri,
                feedContext = item?.feedContext ?: post.feedContext,
                reqId = item?.reqId ?: post.reqId,
            )
        }

        fun showLess(post: FeedPost) {
            pager?.showLess(post.uri)
            val session = feedbackSession ?: return
            if (!session.enabled) return
            val item = itemFor(post.uri)
            session.send(
                event = FeedInteractionEvent.REQUEST_LESS,
                postUri = post.uri,
                feedContext = item?.feedContext ?: post.feedContext,
                reqId = item?.reqId ?: post.reqId,
            )
        }

        override fun onCleared() {
            feedbackSession?.flush()
            super.onCleared()
        }

        private fun itemFor(postUri: String): VideoFeedItem? = _uiState.value.items.firstOrNull { it.post.uri == postUri }

        private fun latestPost(fallback: FeedPost): FeedPost = itemFor(fallback.uri)?.post ?: fallback
    }

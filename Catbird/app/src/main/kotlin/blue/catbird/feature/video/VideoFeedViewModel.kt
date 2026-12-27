package blue.catbird.feature.video

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.feed.toFeedSourceInfo
import blue.catbird.data.repository.FeedRepository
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import timber.log.Timber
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

@HiltViewModel
class VideoFeedViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        pagerFactory: FeedPagerFactory,
        feedbackManager: FeedFeedbackManager,
        feedRepository: FeedRepository,
        postInteractionService: PostInteractionService,
        profileShadowManager: ProfileShadowManager,
    ) : VideoPagerViewModel(
            savedStateHandle,
            pagerFactory,
            feedbackManager,
            feedRepository,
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
        feedRepository: FeedRepository,
        postInteractionService: PostInteractionService,
        profileShadowManager: ProfileShadowManager,
    ) : VideoPagerViewModel(
            savedStateHandle,
            pagerFactory,
            feedbackManager,
            feedRepository,
            postInteractionService,
            profileShadowManager,
            FeedConstants.THE_VIDS_FEED_URI,
        )

abstract class VideoPagerViewModel
    protected constructor(
        private val savedStateHandle: SavedStateHandle,
        private val pagerFactory: FeedPagerFactory,
        private val feedbackManager: FeedFeedbackManager,
        private val feedRepository: FeedRepository,
        private val postInteractionService: PostInteractionService,
        private val profileShadowManager: ProfileShadowManager,
        val feedUri: String? = savedStateHandle.get<String>("feedUri"),
    ) : ViewModel() {
        val authorDid: String? = savedStateHandle.get<String>("authorDid")
        val filterWire: String? = savedStateHandle.get<String>("filter")
        val startPostUri: String? = savedStateHandle.get<String>("startPostUri")

        private val _uiState = MutableStateFlow(VideoFeedUiState())
        val uiState: StateFlow<VideoFeedUiState> = _uiState.asStateFlow()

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
                    feedRepository
                        .getFeedGenerator(feedUri)
                        .onSuccess { generator ->
                            feedbackSession = feedbackManager.sessionFor(generator.toFeedSourceInfo())
                        }.onFailure { err ->
                            Timber.w(err, "Failed to load feed generator metadata for video feed $feedUri")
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
            viewModelScope.launch {
                postInteractionService.toggleLikeWithFeedback(post, feedbackSession)
            }
        }

        fun toggleRepost(post: FeedPost) {
            viewModelScope.launch {
                postInteractionService.toggleRepostWithFeedback(post, feedbackSession)
            }
        }

        override fun onCleared() {
            feedbackSession?.flush()
            super.onCleared()
        }
    }

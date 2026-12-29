package blue.catbird.feature.video

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.feed.FeedConstants
import blue.catbird.data.feed.FeedFeedbackManager
import blue.catbird.data.feed.FeedFeedbackSession
import blue.catbird.data.feed.FeedInteractionEvent
import blue.catbird.data.feed.FeedPager
import blue.catbird.data.feed.FeedPagerFactory
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.feed.AuthorFilter
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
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
import kotlinx.coroutines.flow.update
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
    val followingUri: String? = post.authorModeration.followingUri,
    val isFollowingAuthor: Boolean = followingUri != null,
    val isFollowPending: Boolean = false,
    val canFollowAuthor: Boolean = true,
)

data class VideoFeedUiState(
    val items: List<VideoFeedItem> = emptyList(),
    val currentIndex: Int = 0,
    val isLoading: Boolean = true,
    val error: UiError? = null,
) {
    val errorTitle: String?
        get() = error?.title
}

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
        profileRepository: ProfileRepository,
        sessionManager: SessionManager,
    ) : VideoPagerViewModel(
            savedStateHandle,
            pagerFactory,
            feedbackManager,
            savedFeedsHydrator,
            postInteractionService,
            profileShadowManager,
            profileRepository,
            sessionManager,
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
        profileRepository: ProfileRepository,
        sessionManager: SessionManager,
    ) : VideoPagerViewModel(
            savedStateHandle,
            pagerFactory,
            feedbackManager,
            savedFeedsHydrator,
            postInteractionService,
            profileShadowManager,
            profileRepository,
            sessionManager,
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
        private val profileRepository: ProfileRepository,
        private val sessionManager: SessionManager,
        val feedUri: String? = savedStateHandle.get<String>("feedUri"),
    ) : ViewModel() {
        val authorDid: String? = savedStateHandle.get<String>("authorDid")
        val filterWire: String? = savedStateHandle.get<String>("filter")
        val startPostUri: String? = savedStateHandle.get<String>("startPostUri")

        private val _uiState = MutableStateFlow(VideoFeedUiState())
        val uiState: StateFlow<VideoFeedUiState> = _uiState.asStateFlow()

        private val _interactionErrors = MutableSharedFlow<VideoInteractionError>(extraBufferCapacity = 4)
        val interactionErrors: SharedFlow<VideoInteractionError> = _interactionErrors.asSharedFlow()

        private val pendingFollowDids = MutableStateFlow<Set<String>>(emptySet())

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
                combine(
                    p.state,
                    profileShadowManager.filteredAuthorDids,
                    profileShadowManager.revision,
                    pendingFollowDids,
                ) { pageState, hiddenDids, _, pendingDids ->
                    Triple(pageState, hiddenDids, pendingDids)
                }.collect { (pageState, hiddenDids, pendingDids) ->
                    val currentUserDid = sessionManager.getSession()?.did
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
                            val shadowFollowing = profileShadowManager.shadow(post.author.did)?.followingUri
                            val effectiveFollowingUri =
                                when (shadowFollowing) {
                                    null -> post.authorModeration.followingUri
                                    is ShadowUri.Pending -> null
                                    is ShadowUri.Set -> shadowFollowing.uri
                                    ShadowUri.Cleared -> null
                                }
                            val isFollowPending =
                                shadowFollowing is ShadowUri.Pending || post.author.did in pendingDids
                            val isFollowingAuthor =
                                when (shadowFollowing) {
                                    null -> post.authorModeration.followingUri != null
                                    is ShadowUri.Pending -> true
                                    is ShadowUri.Set -> true
                                    ShadowUri.Cleared -> false
                                }
                            videoItems.add(
                                VideoFeedItem(
                                    post = post,
                                    playlistUrl = videoEmbed.playlist,
                                    thumbnailUrl = videoEmbed.thumbnail,
                                    altText = videoEmbed.alt,
                                    aspectRatio = videoEmbed.aspectRatio,
                                    feedContext = post.feedContext ?: slice.feedContext,
                                    reqId = post.reqId ?: slice.reqId,
                                    followingUri = effectiveFollowingUri,
                                    isFollowingAuthor = isFollowingAuthor,
                                    isFollowPending = isFollowPending,
                                    canFollowAuthor = post.author.did != currentUserDid,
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
                            error = mappedError,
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
            val item = _uiState.value.items.itemFor(post.uri)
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
                                retry = { toggleLike(_uiState.value.items.latestPost(post)) },
                            ),
                        )
                    }
            }
        }

        fun toggleRepost(post: FeedPost) {
            val item = _uiState.value.items.itemFor(post.uri)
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
                                retry = { toggleRepost(_uiState.value.items.latestPost(post)) },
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
                                retry = { toggleBookmark(_uiState.value.items.latestPost(post)) },
                            ),
                        )
                    }
            }
        }

        fun toggleFollow(post: FeedPost) {
            val authorDid = post.author.did
            val shadowFollowing = profileShadowManager.shadow(authorDid)?.followingUri
            val blocked =
                authorDid == sessionManager.getSession()?.did ||
                    authorDid in pendingFollowDids.value ||
                    shadowFollowing is ShadowUri.Pending
            if (blocked) return

            val latest = _uiState.value.items.latestPost(post)
            val resolvedFollowUri =
                when (shadowFollowing) {
                    null -> latest.authorModeration.followingUri
                    is ShadowUri.Set -> shadowFollowing.uri
                    ShadowUri.Cleared -> null
                }
            if (resolvedFollowUri == "pending") return

            pendingFollowDids.update { it + authorDid }
            val optimisticUri = if (resolvedFollowUri != null) ShadowUri.Cleared else ShadowUri.Pending
            profileShadowManager.update(authorDid) { it.copy(followingUri = optimisticUri) }
            viewModelScope.launch {
                try {
                    if (resolvedFollowUri != null) {
                        profileRepository.unfollowUser(resolvedFollowUri).onFailure {
                            profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Set(resolvedFollowUri)) }
                            _interactionErrors.tryEmit(
                                VideoInteractionError(
                                    message = "Couldn't unfollow @${latest.author.handle}",
                                    retry = { toggleFollow(_uiState.value.items.latestPost(latest)) },
                                ),
                            )
                        }
                    } else {
                        profileRepository
                            .followUser(authorDid)
                            .onSuccess { newUri ->
                                profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Set(newUri)) }
                            }.onFailure {
                                profileShadowManager.update(authorDid) { it.copy(followingUri = ShadowUri.Cleared) }
                                _interactionErrors.tryEmit(
                                    VideoInteractionError(
                                        message = "Couldn't follow @${latest.author.handle}",
                                        retry = { toggleFollow(_uiState.value.items.latestPost(latest)) },
                                    ),
                                )
                            }
                    }
                } finally {
                    pendingFollowDids.update { it - authorDid }
                }
            }
        }

        fun showMore(post: FeedPost) {
            val session = feedbackSession ?: return
            if (!session.enabled) return
            val item = _uiState.value.items.itemFor(post.uri)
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
            val item = _uiState.value.items.itemFor(post.uri)
            session.send(
                event = FeedInteractionEvent.REQUEST_LESS,
                postUri = post.uri,
                feedContext = item?.feedContext ?: post.feedContext,
                reqId = item?.reqId ?: post.reqId,
            )
        }

        override fun onCleared() {
            feedbackSession?.flush()
        }
    }

private fun List<VideoFeedItem>.itemFor(postUri: String): VideoFeedItem? = firstOrNull { it.post.uri == postUri }

private fun List<VideoFeedItem>.latestPost(fallback: FeedPost): FeedPost = itemFor(fallback.uri)?.post ?: fallback

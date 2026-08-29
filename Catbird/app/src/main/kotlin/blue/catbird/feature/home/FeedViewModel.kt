package blue.catbird.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.FeedRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.dedupeThreadSlices
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.FeedState
import blue.catbird.domain.model.SavedFeed
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.interactions.PostInteractionService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Post-fetch feed filter toggles (QA-10, mirrors iOS FeedFilterSettings). */
data class FeedFilterState(
    val hideReplies: Boolean = false,
    val hideReposts: Boolean = false,
    val hideQuotePosts: Boolean = false,
)

data class FeedUiState(
    val posts: List<FeedPost> = emptyList(),
    val feedName: String = "Following",
    val feedUri: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val cursor: String? = null,
    val savedFeeds: List<SavedFeed> = emptyList(),
    val userAvatarUrl: String? = null,
    val filter: FeedFilterState = FeedFilterState(),
)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val profileRepository: ProfileRepository,
    private val atProtoClient: ATProtoClient,
    private val postInteractionRepository: blue.catbird.data.repository.PostInteractionRepository,
    private val postInteractionService: PostInteractionService,
    private val postShadowManager: blue.catbird.services.feed.PostShadowManager,
    private val preferencesRepository: blue.catbird.data.prefs.PreferencesRepository,
    private val bookmarkRepository: BookmarkRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState
    private var feedJob: Job? = null
    private var loadMoreJob: Job? = null

    /**
     * Canonical, unfiltered list of fetched posts. [FeedUiState.posts] is the
     * filtered projection of this list under [currentFilter]; keeping the raw
     * list lets us re-apply the filter reactively when a toggle changes without
     * refetching, and preserves optimistic like/repost state across re-filters.
     */
    private var rawPosts: List<FeedPost> = emptyList()
    private var currentFilter = FeedFilterState()

    init {
        observeFilterSettings()
        observeShadowRevisions()
        loadFeed(null)
        loadSavedFeeds()
        loadUserAvatar()
    }

    private fun observeShadowRevisions() {
        viewModelScope.launch {
            postShadowManager.revision.collect {
                republishPosts()
            }
        }
    }
    private fun observeFilterSettings() {
        viewModelScope.launch {
            preferencesRepository.preferences.collect { prefs ->
                val feedPrefs = prefs.feedViewPrefs
                currentFilter = FeedFilterState(
                    hideReplies = feedPrefs.hideReplies,
                    hideReposts = feedPrefs.hideReposts,
                    hideQuotePosts = feedPrefs.hideQuotePosts
                )
                republishPosts()
            }
        }
    }

    /**
     * Recomputes [FeedUiState.posts] from [rawPosts] under [currentFilter].
     * Filter FIRST, then dedupe thread context — so a top-level post folded
     * into a reply's slice re-expands as its own row when "hide replies"
     * removes the host reply, instead of vanishing from the feed entirely.
     */
    private fun republishPosts() {
        val merged = rawPosts.mapNotNull { postShadowManager.mergeInto(it) }
        _uiState.value = _uiState.value.copy(
            posts = dedupeThreadSlices(applyFilter(merged, currentFilter)),
            filter = currentFilter,
        )
    }

    fun loadFeed(feedUri: String?, feedName: String = "Following") {
        feedJob?.cancel()
        loadMoreJob?.cancel()
        feedJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                feedUri = feedUri, feedName = feedName, isLoading = true, error = null,
            )
            val flow = if (feedUri != null) {
                feedRepository.getCustomFeed(feedUri)
            } else {
                feedRepository.getTimeline()
            }
            flow.collect { state ->
                when (state) {
                    is FeedState.Loading ->
                        _uiState.value = _uiState.value.copy(isLoading = true)
                    is FeedState.Success -> {
                        rawPosts = state.posts
                        _uiState.value = _uiState.value.copy(
                            cursor = state.cursor,
                            isLoading = false,
                        )
                        republishPosts()
                    }
                    is FeedState.Error ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false, error = state.message,
                        )
                }
            }
        }
    }

    fun refresh() {
        loadFeed(_uiState.value.feedUri, _uiState.value.feedName)
    }

    fun loadMore() {
        val current = _uiState.value
        val cursor = current.cursor ?: return
        if (current.isLoadingMore) return
        if (loadMoreJob?.isActive == true) return

        loadMoreJob = viewModelScope.launch {
            _uiState.value = current.copy(isLoadingMore = true)
            val flow = if (current.feedUri != null) {
                feedRepository.getCustomFeed(current.feedUri, cursor)
            } else {
                feedRepository.getTimeline(cursor)
            }
            flow.collect { state ->
                when (state) {
                    is FeedState.Loading -> {}
                    is FeedState.Success -> {
                        rawPosts = rawPosts + state.posts
                        _uiState.value = _uiState.value.copy(
                            cursor = state.cursor,
                            isLoadingMore = false,
                        )
                        republishPosts()
                    }
                    is FeedState.Error ->
                        _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
            }
        }
    }

    private fun loadSavedFeeds() {
        viewModelScope.launch {
            feedRepository.observeSavedFeeds().collect { feeds ->
                _uiState.value = _uiState.value.copy(savedFeeds = feeds)
            }
        }
    }

    private fun loadUserAvatar() {
        val did = atProtoClient.getDid() ?: return
        viewModelScope.launch {
            profileRepository.getProfile(did)
                .onSuccess { profile ->
                    _uiState.value = _uiState.value.copy(userAvatarUrl = profile.avatarUrl)
                }
        }
    }

    // -- Feed filtering (QA-10) ----------------------------------------------

    fun setHideReplies(hide: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setFeedViewPrefs { it.copy(hideReplies = hide) }
        }
    }

    fun setHideReposts(hide: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setFeedViewPrefs { it.copy(hideReposts = hide) }
        }
    }

    fun setHideQuotePosts(hide: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setFeedViewPrefs { it.copy(hideQuotePosts = hide) }
        }
    }

    /**
     * Toggles the like state of the post identified by [postUri].
     *
     * Takes a URI (not a [FeedPost]) so we always resolve the *current* post
     * from [rawPosts] rather than a snapshot the caller captured earlier. A
     * memoized Compose lambda can otherwise close over a stale post from before
     * the previous toggle, making [wasLiked] read false when the post is already
     * liked — which would create a duplicate like record on the PDS instead of
     * unliking (QA: repeated heart taps kept incrementing the like count).
     */
    fun toggleLike(postUri: String) {
        val post = rawPosts.firstOrNull { it.uri == postUri } ?: return
        viewModelScope.launch {
            postInteractionRepository.toggleLike(post)
        }
    }

    /** Toggles repost state for [postUri]; resolves the live post — see [toggleLike]. */
    fun toggleRepost(postUri: String) {
        val post = rawPosts.firstOrNull { it.uri == postUri } ?: return
        viewModelScope.launch {
            postInteractionRepository.toggleRepost(post)
        }
    }

    /** Toggles local bookmark state for [postUri]. */
    fun toggleBookmark(postUri: String) {
        val post = rawPosts.firstOrNull { it.uri == postUri } ?: return
        viewModelScope.launch {
            postInteractionService.toggleBookmark(post)
        }
    }

    /** Mutes the author identified by [did]. */
    fun muteAuthor(did: String) {
        viewModelScope.launch {
            profileRepository.muteUser(did).onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    error = error.message ?: "Failed to mute author"
                )
            }
        }
    }

    /** Blocks the author identified by [did]. */
    fun blockAuthor(did: String) {
        viewModelScope.launch {
            profileRepository.blockUser(did).onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    error = error.message ?: "Failed to block author"
                )
            }
        }
    }

    companion object {
        /**
         * Post-fetch filter mirroring iOS `FeedFilterSettings`.
         *  - Reposts are detected via the [FeedReason.Repost] reason.
         *  - Replies are detected via the reply/parent ref ([FeedPost.reply]),
         *    but a repost is only ever subject to the repost toggle (a reposted
         *    reply is not additionally hidden by "hide replies").
         *  - Quote posts are detected via a record embed
         *    ([FeedEmbed.Record] / [FeedEmbed.RecordWithMedia]).
         */
        internal fun applyFilter(posts: List<FeedPost>, filter: FeedFilterState): List<FeedPost> {
            if (!filter.hideReplies && !filter.hideReposts && !filter.hideQuotePosts) {
                return posts
            }
            return posts.filter { post ->
                val isRepost = post.reason is FeedReason.Repost
                if (filter.hideReposts && isRepost) return@filter false
                if (filter.hideReplies && !isRepost && post.reply != null) return@filter false
                if (filter.hideQuotePosts && isQuotePost(post)) return@filter false
                true
            }
        }

        private fun isQuotePost(post: FeedPost): Boolean =
            post.embed is FeedEmbed.Record || post.embed is FeedEmbed.RecordWithMedia
    }
}

package blue.catbird.data.feed

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedError
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.FeedSlice
import blue.catbird.domain.feed.FeedTuner
import blue.catbird.domain.feed.FeedTuners
import blue.catbird.domain.feed.InterstitialKind
import blue.catbird.domain.feed.classifyFeedError
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectPost
import blue.catbird.ui.components.toPostCardData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import blue.catbird.util.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

data class FeedPageState(
    val rows: List<FeedRow> = emptyList(),
    val slices: List<FeedSlice> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: FeedError? = null,
    val loadMoreError: Boolean = false,
    val hasMore: Boolean = true,
    val isEmpty: Boolean = false,
    val endOfFeed: Boolean = false,
)

data class FeedPagerDeps(
    val feedSource: FeedSource,
    val preferencesRepository: PreferencesRepository,
    val settingsRepository: SettingsRepository,
    val moderationEngine: ModerationEngine,
    val postShadowManager: PostShadowManager,
    val profileShadowManager: ProfileShadowManager,
    val userDid: String = "",
)

@Singleton
class FeedPagerFactory @Inject constructor(
    private val feedSourceFactory: FeedSourceFactory,
    private val preferencesRepository: PreferencesRepository,
    private val settingsRepository: SettingsRepository,
    private val moderationEngine: ModerationEngine,
    private val postShadowManager: PostShadowManager,
    private val profileShadowManager: ProfileShadowManager,
) {
    fun create(
        scope: CoroutineScope,
        descriptor: FeedDescriptor,
        userDid: String = "",
        followingFallbackToDiscover: Boolean = false,
    ): FeedPager {
        val source = feedSourceFactory.create(descriptor, followingFallbackToDiscover)
        val deps = FeedPagerDeps(
            feedSource = source,
            preferencesRepository = preferencesRepository,
            settingsRepository = settingsRepository,
            moderationEngine = moderationEngine,
            postShadowManager = postShadowManager,
            profileShadowManager = profileShadowManager,
            userDid = userDid,
        )
        return FeedPager(scope + Dispatchers.Default, descriptor, deps)
    }
}

class FeedPager(
    private val scope: CoroutineScope,
    val descriptor: FeedDescriptor,
    private val deps: FeedPagerDeps,
) {
    private val generationCounter = AtomicInteger(0)
    private var currentTuner = FeedTuner()
    private var nextCursor: String? = null
    private val rawPosts = MutableStateFlow<List<FeedPost>>(emptyList())
    private val showLessUris = MutableStateFlow<Set<String>>(emptySet())
    private var refreshJob: Job? = null
    private var loadMoreJob: Job? = null
    private var autoFillingGeneration: Int? = null

    private data class InternalState(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val error: FeedError? = null,
        val loadMoreError: Boolean = false,
        val hasMore: Boolean = true,
    )

    private data class RowCalcInput(
        val posts: List<FeedPost>,
        val feedViewPrefs: blue.catbird.data.prefs.model.FeedViewPrefs,
        val langs: Set<String>,
        val hiddenDids: Set<String>,
        val hiddenFromShowLess: Set<String>,
        val loadMoreError: Boolean,
        val postShadowRev: Long,
        val profileShadowRev: Long,
    )

    private val internalState = MutableStateFlow(InternalState())
    private var currentLangs: Set<String> = emptySet()
    private val rowCalcLock = Any()
    private var lastRowCalcInput: RowCalcInput? = null
    private var lastRowCalcResult: Pair<List<FeedSlice>, List<FeedRow>>? = null

    private val _state = MutableStateFlow(FeedPageState(isLoading = true))
    val state: StateFlow<FeedPageState> = _state.asStateFlow()

    private fun updateState() {
        val calcInput = RowCalcInput(
            posts = rawPosts.value,
            feedViewPrefs = deps.preferencesRepository.preferences.value.feedViewPrefs,
            langs = currentLangs,
            hiddenDids = deps.profileShadowManager.filteredAuthorDids.value,
            hiddenFromShowLess = showLessUris.value,
            loadMoreError = internalState.value.loadMoreError,
            postShadowRev = deps.postShadowManager.revision.value,
            profileShadowRev = deps.profileShadowManager.revision.value,
        )
        val (slices, rows) = synchronized(rowCalcLock) {
            val cachedResult = lastRowCalcResult
            if (cachedResult != null && lastRowCalcInput == calcInput) {
                cachedResult
            } else {
                recalculateRows(
                    posts = calcInput.posts,
                    feedViewPrefs = calcInput.feedViewPrefs,
                    langs = calcInput.langs,
                    hiddenDids = calcInput.hiddenDids,
                    hiddenFromShowLess = calcInput.hiddenFromShowLess,
                    loadMoreError = calcInput.loadMoreError,
                ).also {
                    lastRowCalcInput = calcInput
                    lastRowCalcResult = it
                }
            }
        }
        val iState = internalState.value
        _state.value = FeedPageState(
            rows = rows,
            slices = slices,
            isLoading = iState.isLoading,
            isRefreshing = iState.isRefreshing,
            isLoadingMore = iState.isLoadingMore,
            error = iState.error,
            loadMoreError = iState.loadMoreError,
            hasMore = iState.hasMore,
            isEmpty = rows.isEmpty() && !iState.isLoading && !iState.isRefreshing,
            endOfFeed = !iState.hasMore && rows.isNotEmpty(),
        )
    }

    init {
        scope.launch {
            deps.preferencesRepository.preferences.drop(1).collect { updateState() }
        }
        scope.launch {
            var isFirst = true
            deps.settingsRepository.observeContentLanguages().collect {
                val newLangs = it.toSet()
                val changed = newLangs != currentLangs
                currentLangs = newLangs
                if (!isFirst && changed) {
                    updateState()
                }
                isFirst = false
            }
        }
        scope.launch {
            deps.postShadowManager.revision.drop(1).collect { updateState() }
        }
        scope.launch {
            deps.profileShadowManager.revision.drop(1).collect { updateState() }
        }

        // Initial fetch
        refresh(truncate = true)
    }

    fun refresh(truncate: Boolean = true): Job {
        loadMoreJob?.cancel()
        refreshJob?.cancel()
        val job = scope.launch {
            doRefresh(truncate)
        }
        refreshJob = job
        return job
    }

    internal suspend fun doRefresh(truncate: Boolean = true) {
        loadMoreJob?.cancel()
        val gen = generationCounter.incrementAndGet()
        internalState.value = internalState.value.copy(
            isRefreshing = true,
            isLoading = state.value.rows.isEmpty(),
            isLoadingMore = false,
            error = null,
            loadMoreError = false,
        )
        if (truncate) {
            currentTuner = FeedTuner()
            nextCursor = null
            rawPosts.value = emptyList()
        }
        updateState()

        try {
            val result = deps.feedSource.fetch(cursor = null, limit = 30)
            if (gen != generationCounter.get()) return

            nextCursor = result.cursor
            rawPosts.value = result.posts

            val hasMore = result.cursor != null
            internalState.value = internalState.value.copy(
                isRefreshing = false,
                isLoading = false,
                hasMore = hasMore,
                error = null,
            )
            updateState()

            autoFillingGeneration = gen
            try {
                autoFillIfNeeded(gen, attempt = 1)
            } finally {
                if (autoFillingGeneration == gen) {
                    autoFillingGeneration = null
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Timber.e(e, "FeedPager refresh failed for ${descriptor.key}")
            if (gen == generationCounter.get()) {
                val error = classifyFeedError(descriptor, null, null, e.message)
                internalState.value = internalState.value.copy(
                    isRefreshing = false,
                    isLoading = false,
                    error = error,
                )
                updateState()
            }
        } finally {
            if (gen == generationCounter.get()) {
                if (internalState.value.isRefreshing || internalState.value.isLoading) {
                    internalState.value = internalState.value.copy(
                        isRefreshing = false,
                        isLoading = false,
                    )
                    updateState()
                }
            }
        }
    }

    fun loadMore() {
        val currentInternal = internalState.value
        val isAutoFilling = autoFillingGeneration == generationCounter.get()
        if (currentInternal.isLoadingMore ||
            currentInternal.isRefreshing ||
            isAutoFilling ||
            !currentInternal.hasMore ||
            currentInternal.loadMoreError
        ) {
            return
        }

        val gen = generationCounter.get()
        internalState.value = internalState.value.copy(isLoadingMore = true, loadMoreError = false)
        updateState()

        loadMoreJob = scope.launch {
            try {
                val result = deps.feedSource.fetch(cursor = nextCursor, limit = 30)
                if (gen != generationCounter.get()) return@launch

                nextCursor = result.cursor
                val updatedPosts = rawPosts.value + result.posts
                rawPosts.value = updatedPosts

                val hasMore = result.cursor != null
                internalState.value = internalState.value.copy(
                    isLoadingMore = false,
                    hasMore = hasMore,
                    loadMoreError = false,
                )
                updateState()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.w(e, "FeedPager loadMore failed for ${descriptor.key}")
                if (gen == generationCounter.get()) {
                    internalState.value = internalState.value.copy(
                        isLoadingMore = false,
                        loadMoreError = true,
                    )
                    updateState()
                }
            } finally {
                if (gen == generationCounter.get()) {
                    if (internalState.value.isLoadingMore) {
                        internalState.value = internalState.value.copy(isLoadingMore = false)
                        updateState()
                    }
                }
            }
        }
    }

    fun retryLoadMore() {
        internalState.value = internalState.value.copy(loadMoreError = false)
        updateState()
        loadMore()
    }

    fun showLess(postUri: String) {
        showLessUris.value = showLessUris.value + postUri
        updateState()
    }

    suspend fun hasNewPosts(): Boolean {
        return try {
            val peeked = deps.feedSource.peekLatest() ?: return false
            if (descriptor is FeedDescriptor.Feedgen && descriptor.uri == FeedConstants.DISCOVER_FEED_URI) {
                return true
            }
            val pipeline = FeedTuners.forDescriptor(
                descriptor = descriptor,
                feedViewPrefs = deps.preferencesRepository.preferences.value.feedViewPrefs,
                userDid = deps.userDid,
                contentLanguages = emptySet(),
            )
            val dryTuner = FeedTuner(pipeline)
            dryTuner.tune(listOf(peeked), dryRun = true).isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun autoFillIfNeeded(generation: Int, attempt: Int) {
        if (attempt > 50 || generation != generationCounter.get()) return
        val currentSlices = state.value.slices.size
        if (currentSlices < 30 && nextCursor != null && internalState.value.hasMore) {
            try {
                val result = deps.feedSource.fetch(cursor = nextCursor, limit = 30)
                if (generation != generationCounter.get()) return
                nextCursor = result.cursor
                val updatedPosts = rawPosts.value + result.posts
                rawPosts.value = updatedPosts
                internalState.value = internalState.value.copy(hasMore = result.cursor != null)
                updateState()
                autoFillIfNeeded(generation, attempt + 1)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.w(e, "FeedPager autoFill failed for ${descriptor.key}")
                if (generation == generationCounter.get()) {
                    internalState.value = internalState.value.copy(
                        loadMoreError = true,
                    )
                    updateState()
                }
            }
        }
    }

    internal fun recalculateRows(
        posts: List<FeedPost>,
        feedViewPrefs: blue.catbird.data.prefs.model.FeedViewPrefs,
        langs: Set<String>,
        hiddenDids: Set<String>,
        hiddenFromShowLess: Set<String>,
        loadMoreError: Boolean = false,
    ): Pair<List<FeedSlice>, List<FeedRow>> {
        val pipeline = FeedTuners.forDescriptor(
            descriptor = descriptor,
            feedViewPrefs = feedViewPrefs,
            userDid = deps.userDid,
            contentLanguages = langs,
        )

        // 1. FeedTuner tuning (slicing + dedupe + pipeline filters)
        val tuner = FeedTuner(pipeline)
        val tunedSlices = tuner.tune(posts)

        // 2. Moderation filter & Shadow filters
        val isAuthorFeed = descriptor is FeedDescriptor.Author
        val filteredSlices = tunedSlices.mapNotNull { slice ->
            if (slice.isFallbackMarker) return@mapNotNull slice

            // Drop slice if author is hidden via profile shadow (unless author feed of own profile)
            if (!isAuthorFeed && slice.authors().any { it in hiddenDids }) {
                return@mapNotNull null
            }

            // Moderation list filter
            val anyFiltered = slice.items.any { item ->
                val subject = ModerationSubjectPost(
                    uri = item.uri,
                    authorDid = item.author.did,
                    text = item.text,
                    tags = emptyList(),
                    altTexts = emptyList(),
                    labels = emptyList(),
                )
                deps.moderationEngine.moderatePost(subject)
                    .ui(ModerationContext.CONTENT_LIST)
                    .filter
            }
            if (anyFiltered) return@mapNotNull null

            // Merge post shadows (likes, reposts, tombstones)
            val updatedItems = slice.items.mapNotNull { item ->
                deps.postShadowManager.mergeInto(item)
            }
            if (updatedItems.isEmpty()) return@mapNotNull null

            slice.copy(items = updatedItems)
        }

        // 3. Assemble typed FeedRow items
        val rows = mutableListOf<FeedRow>()

        if (descriptor is FeedDescriptor.Feedgen && descriptor.uri in FeedConstants.KNOWN_SHUTDOWN_FEEDS) {
            rows.add(FeedRow.ShutdownNotice(descriptor.uri, "shutdown-notice-${descriptor.uri}"))
        }

        val isHomeOrDiscover = descriptor is FeedDescriptor.Following ||
            (descriptor is FeedDescriptor.Feedgen && descriptor.uri == FeedConstants.DISCOVER_FEED_URI)

        if (isHomeOrDiscover) {
            if (descriptor is FeedDescriptor.Feedgen && descriptor.uri == FeedConstants.DISCOVER_FEED_URI) {
                rows.add(FeedRow.InterstitialSlot(0, InterstitialKind.PROGRESS_GUIDE, "interstitial-progress-guide"))
            }
            rows.add(FeedRow.InterstitialSlot(0, InterstitialKind.COMPOSER_PROMPT, "interstitial-composer-prompt"))
        }

        var sliceIndex = 0
        for (slice in filteredSlices) {
            if (slice.isFallbackMarker) {
                rows.add(FeedRow.FallbackMarker())
                continue
            }

            if (slice.post.uri in hiddenFromShowLess) {
                rows.add(FeedRow.ShowLessFollowup(slice.post.uri, "show-less-${slice.post.uri}"))
                sliceIndex++
                continue
            }

            val itemsCount = slice.items.size
            when {
                itemsCount == 1 -> {
                    rows.add(
                        FeedRow.Slice(
                            slice = slice,
                            indexInSlice = 0,
                            showReplyTo = slice.isReply && slice.post.reply?.parentAuthor != null,
                            key = "row-${slice.key}-0",
                            cardData = slice.items[0].toPostCardData(),
                        )
                    )
                }
                itemsCount == 2 -> {
                    rows.add(FeedRow.Slice(slice, indexInSlice = 0, showReplyTo = false, key = "row-${slice.key}-0", cardData = slice.items[0].toPostCardData()))
                    rows.add(FeedRow.Slice(slice, indexInSlice = 1, showReplyTo = false, key = "row-${slice.key}-1", cardData = slice.items[1].toPostCardData()))
                }
                itemsCount >= 3 -> {
                    rows.add(FeedRow.Slice(slice, indexInSlice = 0, showReplyTo = false, key = "row-${slice.key}-0", cardData = slice.items[0].toPostCardData()))
                    if (slice.isIncompleteThread) {
                        rows.add(FeedRow.ViewFullThread(slice.rootUri, "view-thread-${slice.key}"))
                    }
                    rows.add(FeedRow.Slice(slice, indexInSlice = 1, showReplyTo = false, key = "row-${slice.key}-1", cardData = slice.items[1].toPostCardData()))
                    rows.add(FeedRow.Slice(slice, indexInSlice = 2, showReplyTo = false, key = "row-${slice.key}-2", cardData = slice.items[2].toPostCardData()))
                }
            }

            sliceIndex++

            if (isHomeOrDiscover) {
                when (sliceIndex) {
                    5 -> rows.add(FeedRow.InterstitialSlot(5, InterstitialKind.TRENDING_TOPICS, "interstitial-trending-topics"))
                    15 -> rows.add(FeedRow.InterstitialSlot(15, InterstitialKind.SUGGESTED_FOLLOWS, "interstitial-suggested-follows"))
                    30 -> rows.add(FeedRow.InterstitialSlot(30, InterstitialKind.TRENDING_VIDEOS, "interstitial-trending-videos"))
                }
            }
        }

        if (loadMoreError) {
            rows.add(FeedRow.LoadMoreError())
        }

        return Pair(filteredSlices, rows)
    }
}

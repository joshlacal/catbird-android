package blue.catbird.data.feed

import androidx.annotation.VisibleForTesting
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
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
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.forContentList
import blue.catbird.ui.components.toPostCardData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** Timeline content and load state exposed to feed screens. */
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
    private val rawPostsEpochCounter = AtomicLong(0L)
    private var currentTuner = FeedTuner()
    private var nextCursor: String? = null

    private data class RawPostsSnapshot(
        val posts: List<FeedPost> = emptyList(),
        val epoch: Long = 0L,
    )

    private val rawPostsState = MutableStateFlow(RawPostsSnapshot())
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

    private data class StageAKey(
        val feedViewPrefs: FeedViewPrefs,
        val langs: Set<String>,
        val moderationPrefs: ModerationPrefs,
    )

    private val internalState = MutableStateFlow(InternalState())
    @Volatile
    private var currentLangs: Set<String> = emptySet()
    private val rowCalcLock = Any()

    // Stage A cached state (guarded by rowCalcLock): tuned + moderated base slices (before shadows)
    private var stageAKey: StageAKey? = null
    private var stageATunedEpoch: Long = -1L
    private var stageATunedPostCount: Int = 0
    private val stageABaseSlices = mutableListOf<FeedSlice>()
    private val stageAAuthorDids = HashSet<String>()
    private val stageASliceIndicesByUri = HashMap<String, MutableList<Int>>()

    // Stage B cached state (guarded by rowCalcLock): shadow-merged slices + assembled FeedRows
    private var stageBInitialized: Boolean = false
    private var stageBHiddenDids: Set<String> = emptySet()
    private var stageBShowLessUris: Set<String> = emptySet()
    private var stageBLoadMoreError: Boolean = false
    private var stageBPostShadowRev: Long = -1L
    private var stageBSliceIndex: Int = 0
    private val stageBSourceBaseSlices = mutableListOf<FeedSlice>()
    private val stageBVisibleSlices = mutableListOf<FeedSlice>()
    private val stageBRows = mutableListOf<FeedRow>()
    private val stageBVisibleSliceIndicesByUri = HashMap<String, MutableList<Int>>()
    private val stageBRowIndicesByVisibleSlice = mutableListOf<MutableList<Int>>()
    private var stageBCachedResult: Pair<List<FeedSlice>, List<FeedRow>> = Pair(emptyList(), emptyList())

    @VisibleForTesting
    internal var stageBRebuildCount: Int = 0
        private set

    @VisibleForTesting
    internal var targetedShadowUpdateCount: Int = 0
        private set

    private val _state = MutableStateFlow(FeedPageState(isLoading = true))
    val state: StateFlow<FeedPageState> = _state.asStateFlow()

    private fun replaceRawPosts(posts: List<FeedPost>) {
        val nextEpoch = rawPostsEpochCounter.incrementAndGet()
        rawPostsState.value = RawPostsSnapshot(posts = posts, epoch = nextEpoch)
    }

    private fun appendRawPosts(newPosts: List<FeedPost>) {
        if (newPosts.isEmpty()) return
        rawPostsState.update { current ->
            current.copy(posts = current.posts + newPosts)
        }
    }

    private fun updateState() {
        synchronized(rowCalcLock) {
            val snapshot = rawPostsState.value
            val prefs = deps.preferencesRepository.preferences.value
            val newStageAKey = StageAKey(
                feedViewPrefs = prefs.feedViewPrefs,
                langs = currentLangs,
                moderationPrefs = prefs.moderationPrefs,
            )
            val hiddenDids = deps.profileShadowManager.filteredAuthorDids.value
            val hiddenFromShowLess = showLessUris.value
            val iState = internalState.value
            val loadMoreError = iState.loadMoreError
            // Read postShadowRev BEFORE reading shadows so concurrent writes are never missed.
            val postShadowRev = deps.postShadowManager.revision.value

            var stageBNeedsFullRebuild = !stageBInitialized
            var appendedBaseSlices: List<FeedSlice>? = null

            // --- Stage A: Tuning and Moderation ---
            val needsFullStageA = stageAKey != newStageAKey ||
                stageATunedEpoch != snapshot.epoch ||
                snapshot.posts.size < stageATunedPostCount

            if (needsFullStageA) {
                rebuildStageALocked(snapshot, newStageAKey)
                stageBNeedsFullRebuild = true
            } else if (snapshot.posts.size > stageATunedPostCount) {
                val newPage = snapshot.posts.subList(stageATunedPostCount, snapshot.posts.size)
                val hadFallbackBefore = !currentTuner.hasMatchedPreferredLang && stageABaseSlices.isNotEmpty()
                val newTuned = currentTuner.tune(newPage)
                if (hadFallbackBefore && currentTuner.hasMatchedPreferredLang) {
                    // Preferred-language fallback flipped from unfiltered to matched: rebuild full Stage A.
                    rebuildStageALocked(snapshot, newStageAKey)
                    stageBNeedsFullRebuild = true
                } else {
                    val newModerated = moderateSlices(newTuned)
                    appendBaseSlicesLocked(newModerated)
                    stageATunedPostCount = snapshot.posts.size
                    appendedBaseSlices = newModerated
                }
            }

            // --- Stage B: Profile/Post Shadow Overlay and Row Assembly ---
            if (stageBNeedsFullRebuild) {
                rebuildStageBLocked(hiddenDids, hiddenFromShowLess, loadMoreError, postShadowRev)
            } else if (appendedBaseSlices != null) {
                val otherStageBChanged = hiddenDids != stageBHiddenDids ||
                    hiddenFromShowLess != stageBShowLessUris ||
                    postShadowRev != stageBPostShadowRev
                if (otherStageBChanged) {
                    rebuildStageBLocked(hiddenDids, hiddenFromShowLess, loadMoreError, postShadowRev)
                } else {
                    appendStageBLocked(appendedBaseSlices, hiddenDids, hiddenFromShowLess, loadMoreError)
                }
            } else {
                var rebuilt = false

                if (hiddenFromShowLess != stageBShowLessUris) {
                    rebuildStageBLocked(hiddenDids, hiddenFromShowLess, loadMoreError, postShadowRev)
                    rebuilt = true
                }

                if (!rebuilt && hiddenDids != stageBHiddenDids) {
                    val isAuthorFeed = descriptor is FeedDescriptor.Author
                    if (!isAuthorFeed && hasAnyAffectedAuthorLocked(stageBHiddenDids, hiddenDids)) {
                        rebuildStageBLocked(hiddenDids, hiddenFromShowLess, loadMoreError, postShadowRev)
                        rebuilt = true
                    } else {
                        stageBHiddenDids = hiddenDids
                    }
                }

                if (!rebuilt && postShadowRev != stageBPostShadowRev) {
                    val changedUris = deps.postShadowManager.changedUrisSince(stageBPostShadowRev, postShadowRev)
                    if (changedUris == null) {
                        rebuildStageBLocked(hiddenDids, hiddenFromShowLess, loadMoreError, postShadowRev)
                        rebuilt = true
                    } else {
                        val affectedUris = changedUris.filter { it in stageASliceIndicesByUri }
                        if (affectedUris.isEmpty()) {
                            stageBPostShadowRev = postShadowRev
                        } else if (!applyTargetedShadowUpdatesLocked(affectedUris, hiddenDids, postShadowRev)) {
                            rebuildStageBLocked(hiddenDids, hiddenFromShowLess, loadMoreError, postShadowRev)
                            rebuilt = true
                        }
                    }
                }

                if (!rebuilt && loadMoreError != stageBLoadMoreError) {
                    updateLoadMoreErrorRowLocked(loadMoreError)
                }
            }

            val (slices, rows) = stageBCachedResult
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
    }

    private fun rebuildStageALocked(snapshot: RawPostsSnapshot, newStageAKey: StageAKey) {
        val pipeline = FeedTuners.forDescriptor(
            descriptor = descriptor,
            feedViewPrefs = newStageAKey.feedViewPrefs,
            userDid = deps.userDid,
            contentLanguages = newStageAKey.langs,
        )
        val tuner = FeedTuner(pipeline)
        val tunedSlices = tuner.tune(snapshot.posts)
        currentTuner = tuner

        val moderated = moderateSlices(tunedSlices)
        stageABaseSlices.clear()
        stageAAuthorDids.clear()
        stageASliceIndicesByUri.clear()
        appendBaseSlicesLocked(moderated)

        stageAKey = newStageAKey
        stageATunedEpoch = snapshot.epoch
        stageATunedPostCount = snapshot.posts.size
    }

    private fun appendBaseSlicesLocked(slices: List<FeedSlice>) {
        for (slice in slices) {
            val baseIndex = stageABaseSlices.size
            stageABaseSlices.add(slice)
            if (!slice.isFallbackMarker) {
                for (item in slice.items) {
                    stageAAuthorDids.add(item.author.did)
                    stageASliceIndicesByUri.getOrPut(item.uri) { mutableListOf() }.add(baseIndex)
                }
            }
        }
    }

    /**
     * Thread rows are rendered together. Filtering a parent must also withhold the surrounding
     * slice, while a warning on a visible row stays associated with that particular post.
     */
    private fun moderateSlices(tunedSlices: List<FeedSlice>): List<FeedSlice> =
        tunedSlices.mapNotNull { slice ->
            if (slice.isFallbackMarker) return@mapNotNull slice

            val posts =
                slice.items.map { post ->
                    deps.moderationEngine.forContentList(post) ?: return@mapNotNull null
                }

            // The pager also caches clean slices for incremental shadow updates.
            if (posts == slice.items) {
                slice
            } else {
                slice.copy(items = posts)
            }
        }

    private fun hasAnyAffectedAuthorLocked(oldHidden: Set<String>, newHidden: Set<String>): Boolean {
        for (did in newHidden) {
            if (did !in oldHidden && did in stageAAuthorDids) return true
        }
        for (did in oldHidden) {
            if (did !in newHidden && did in stageAAuthorDids) return true
        }
        return false
    }

    private fun isHomeOrDiscover(): Boolean =
        descriptor is FeedDescriptor.Following ||
            (descriptor is FeedDescriptor.Feedgen && descriptor.uri == FeedConstants.DISCOVER_FEED_URI)

    private fun rebuildStageBLocked(
        hiddenDids: Set<String>,
        hiddenFromShowLess: Set<String>,
        loadMoreError: Boolean,
        postShadowRev: Long,
    ) {
        stageBSourceBaseSlices.clear()
        stageBVisibleSlices.clear()
        stageBRows.clear()
        stageBVisibleSliceIndicesByUri.clear()
        stageBRowIndicesByVisibleSlice.clear()
        stageBSliceIndex = 0

        if (descriptor is FeedDescriptor.Feedgen && descriptor.uri in FeedConstants.KNOWN_SHUTDOWN_FEEDS) {
            stageBRows.add(FeedRow.ShutdownNotice(descriptor.uri, "shutdown-notice-${descriptor.uri}"))
        }

        if (isHomeOrDiscover()) {
            if (descriptor is FeedDescriptor.Feedgen && descriptor.uri == FeedConstants.DISCOVER_FEED_URI) {
                stageBRows.add(FeedRow.InterstitialSlot(0, InterstitialKind.PROGRESS_GUIDE, "interstitial-progress-guide"))
            }
            stageBRows.add(FeedRow.InterstitialSlot(0, InterstitialKind.COMPOSER_PROMPT, "interstitial-composer-prompt"))
        }

        appendSlicesToStageBLocked(stageABaseSlices, hiddenDids, hiddenFromShowLess)

        if (loadMoreError) {
            stageBRows.add(FeedRow.LoadMoreError())
        }

        stageBInitialized = true
        stageBHiddenDids = hiddenDids
        stageBShowLessUris = hiddenFromShowLess
        stageBLoadMoreError = loadMoreError
        stageBPostShadowRev = postShadowRev
        stageBRebuildCount++
        stageBCachedResult = Pair(stageBVisibleSlices.toList(), stageBRows.toList())
    }

    private fun appendStageBLocked(
        newBaseSlices: List<FeedSlice>,
        hiddenDids: Set<String>,
        hiddenFromShowLess: Set<String>,
        loadMoreError: Boolean,
    ) {
        if (stageBRows.lastOrNull() is FeedRow.LoadMoreError) {
            stageBRows.removeAt(stageBRows.lastIndex)
        }

        appendSlicesToStageBLocked(newBaseSlices, hiddenDids, hiddenFromShowLess)

        if (loadMoreError) {
            stageBRows.add(FeedRow.LoadMoreError())
        }

        stageBLoadMoreError = loadMoreError
        stageBCachedResult = Pair(stageBVisibleSlices.toList(), stageBRows.toList())
    }

    private fun appendSlicesToStageBLocked(
        baseSlices: List<FeedSlice>,
        hiddenDids: Set<String>,
        hiddenFromShowLess: Set<String>,
    ) {
        val isAuthorFeed = descriptor is FeedDescriptor.Author
        val homeOrDiscover = isHomeOrDiscover()

        for (baseSlice in baseSlices) {
            if (baseSlice.isFallbackMarker) {
                stageBSourceBaseSlices.add(baseSlice)
                stageBVisibleSlices.add(baseSlice)
                stageBRowIndicesByVisibleSlice.add(mutableListOf())
                stageBRows.add(FeedRow.FallbackMarker())
                continue
            }

            if (!isAuthorFeed && baseSlice.authors().any { it in hiddenDids }) {
                continue
            }

            val updatedItems = baseSlice.items.mapNotNull { item ->
                deps.postShadowManager.mergeInto(item)
            }
            if (updatedItems.isEmpty()) continue

            val mergedSlice = if (updatedItems == baseSlice.items) {
                baseSlice
            } else {
                baseSlice.copy(items = updatedItems)
            }

            val visibleIdx = stageBVisibleSlices.size
            stageBSourceBaseSlices.add(baseSlice)
            stageBVisibleSlices.add(mergedSlice)
            val rowIndices = mutableListOf<Int>()
            stageBRowIndicesByVisibleSlice.add(rowIndices)

            for (item in mergedSlice.items) {
                stageBVisibleSliceIndicesByUri.getOrPut(item.uri) { mutableListOf() }.add(visibleIdx)
            }

            if (mergedSlice.post.uri in hiddenFromShowLess) {
                stageBRows.add(FeedRow.ShowLessFollowup(mergedSlice.post.uri, "show-less-${mergedSlice.post.uri}"))
                stageBSliceIndex++
                continue
            }

            val itemsCount = mergedSlice.items.size
            when {
                itemsCount == 1 -> {
                    rowIndices.add(stageBRows.size)
                    stageBRows.add(
                        FeedRow.Slice(
                            slice = mergedSlice,
                            indexInSlice = 0,
                            showReplyTo = mergedSlice.isReply && mergedSlice.post.reply?.parentAuthor != null,
                            key = "row-${mergedSlice.key}-0",
                            cardData = mergedSlice.items[0].toPostCardData(),
                        )
                    )
                }
                itemsCount == 2 -> {
                    rowIndices.add(stageBRows.size)
                    stageBRows.add(FeedRow.Slice(mergedSlice, indexInSlice = 0, showReplyTo = false, key = "row-${mergedSlice.key}-0", cardData = mergedSlice.items[0].toPostCardData()))
                    rowIndices.add(stageBRows.size)
                    stageBRows.add(FeedRow.Slice(mergedSlice, indexInSlice = 1, showReplyTo = false, key = "row-${mergedSlice.key}-1", cardData = mergedSlice.items[1].toPostCardData()))
                }
                itemsCount >= 3 -> {
                    rowIndices.add(stageBRows.size)
                    stageBRows.add(FeedRow.Slice(mergedSlice, indexInSlice = 0, showReplyTo = false, key = "row-${mergedSlice.key}-0", cardData = mergedSlice.items[0].toPostCardData()))
                    if (mergedSlice.isIncompleteThread) {
                        stageBRows.add(FeedRow.ViewFullThread(mergedSlice.rootUri, "view-thread-${mergedSlice.key}"))
                    }
                    rowIndices.add(stageBRows.size)
                    stageBRows.add(FeedRow.Slice(mergedSlice, indexInSlice = 1, showReplyTo = false, key = "row-${mergedSlice.key}-1", cardData = mergedSlice.items[1].toPostCardData()))
                    rowIndices.add(stageBRows.size)
                    stageBRows.add(FeedRow.Slice(mergedSlice, indexInSlice = 2, showReplyTo = false, key = "row-${mergedSlice.key}-2", cardData = mergedSlice.items[2].toPostCardData()))
                }
            }

            stageBSliceIndex++

            if (homeOrDiscover) {
                when (stageBSliceIndex) {
                    5 -> stageBRows.add(FeedRow.InterstitialSlot(5, InterstitialKind.TRENDING_TOPICS, "interstitial-trending-topics"))
                    15 -> stageBRows.add(FeedRow.InterstitialSlot(15, InterstitialKind.SUGGESTED_FOLLOWS, "interstitial-suggested-follows"))
                    30 -> stageBRows.add(FeedRow.InterstitialSlot(30, InterstitialKind.TRENDING_VIDEOS, "interstitial-trending-videos"))
                }
            }
        }
    }

    /**
     * Updates only affected slices and their corresponding [FeedRow.Slice] rows in place.
     * Returns false when a deletion tombstone added/removed items and requires full Stage B re-assembly.
     */
    private fun applyTargetedShadowUpdatesLocked(
        affectedUris: List<String>,
        hiddenDids: Set<String>,
        postShadowRev: Long,
    ): Boolean {
        val isAuthorFeed = descriptor is FeedDescriptor.Author
        val visibleSliceIndicesToUpdate = LinkedHashSet<Int>()

        for (uri in affectedUris) {
            val baseIndices = stageASliceIndicesByUri[uri] ?: continue
            val visibleIndices = stageBVisibleSliceIndicesByUri[uri]

            if (visibleIndices.isNullOrEmpty()) {
                // Check if any non-author-hidden base slice was previously tombstoned and is now visible again.
                for (baseIdx in baseIndices) {
                    val baseSlice = stageABaseSlices[baseIdx]
                    if (!isAuthorFeed && baseSlice.authors().any { it in hiddenDids }) continue
                    val merged = baseSlice.items.mapNotNull { deps.postShadowManager.mergeInto(it) }
                    if (merged.isNotEmpty()) {
                        return false
                    }
                }
                continue
            }

            for (visibleIdx in visibleIndices) {
                visibleSliceIndicesToUpdate.add(visibleIdx)
            }
        }

        if (visibleSliceIndicesToUpdate.isEmpty()) {
            stageBPostShadowRev = postShadowRev
            return true
        }

        // First validate none of the affected visible slices changed item count (tombstone deletion/restoration).
        val pendingUpdates = ArrayList<Pair<Int, FeedSlice>>(visibleSliceIndicesToUpdate.size)
        for (visibleIdx in visibleSliceIndicesToUpdate) {
            val baseSlice = stageBSourceBaseSlices[visibleIdx]
            val oldVisibleSlice = stageBVisibleSlices[visibleIdx]
            val updatedItems = baseSlice.items.mapNotNull { item ->
                deps.postShadowManager.mergeInto(item)
            }
            if (updatedItems.size != oldVisibleSlice.items.size) {
                return false
            }
            val updatedSlice = baseSlice.copy(items = updatedItems)
            pendingUpdates.add(visibleIdx to updatedSlice)
        }

        for ((visibleIdx, updatedSlice) in pendingUpdates) {
            val oldVisibleSlice = stageBVisibleSlices[visibleIdx]
            stageBVisibleSlices[visibleIdx] = updatedSlice
            val rowIndices = stageBRowIndicesByVisibleSlice[visibleIdx]
            for (rowIdx in rowIndices) {
                val existingRow = stageBRows[rowIdx] as? FeedRow.Slice ?: continue
                val itemIdx = existingRow.indexInSlice
                val oldItem = oldVisibleSlice.items[itemIdx]
                val newItem = updatedSlice.items[itemIdx]
                val newCardData = if (newItem != oldItem) {
                    newItem.toPostCardData()
                } else {
                    existingRow.cardData
                }
                stageBRows[rowIdx] = existingRow.copy(
                    slice = updatedSlice,
                    cardData = newCardData,
                )
            }
        }

        stageBPostShadowRev = postShadowRev
        targetedShadowUpdateCount++
        stageBCachedResult = Pair(stageBVisibleSlices.toList(), stageBRows.toList())
        return true
    }

    private fun updateLoadMoreErrorRowLocked(loadMoreError: Boolean) {
        val hasTrailingError = stageBRows.lastOrNull() is FeedRow.LoadMoreError
        if (loadMoreError && !hasTrailingError) {
            stageBRows.add(FeedRow.LoadMoreError())
        } else if (!loadMoreError && hasTrailingError) {
            stageBRows.removeAt(stageBRows.lastIndex)
        }
        stageBLoadMoreError = loadMoreError
        stageBCachedResult = Pair(stageBVisibleSlices.toList(), stageBRows.toList())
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
            deps.profileShadowManager.filteredAuthorDids.drop(1).collect { updateState() }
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
            synchronized(rowCalcLock) {
                currentTuner = FeedTuner()
            }
            nextCursor = null
            replaceRawPosts(emptyList())
        }
        updateState()

        try {
            val result = deps.feedSource.fetch(cursor = null, limit = 30)
            if (gen != generationCounter.get()) return

            nextCursor = result.cursor
            replaceRawPosts(result.posts)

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
                appendRawPosts(result.posts)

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
            val currentPosts = rawPostsState.value.posts
            if (currentPosts.isEmpty()) return false
            val peeked = deps.feedSource.peekLatest() ?: return false
            if (currentPosts.any { it.uri == peeked.uri }) {
                return false
            }
            if (descriptor is FeedDescriptor.Feedgen && descriptor.uri == FeedConstants.DISCOVER_FEED_URI) {
                return true
            }
            synchronized(rowCalcLock) {
                currentTuner.tune(listOf(peeked), dryRun = true).isNotEmpty()
            }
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
                appendRawPosts(result.posts)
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
        feedViewPrefs: FeedViewPrefs,
        langs: Set<String>,
        hiddenDids: Set<String>,
        hiddenFromShowLess: Set<String>,
        loadMoreError: Boolean = false,
    ): Pair<List<FeedSlice>, List<FeedRow>> = synchronized(rowCalcLock) {
        val pipeline = FeedTuners.forDescriptor(
            descriptor = descriptor,
            feedViewPrefs = feedViewPrefs,
            userDid = deps.userDid,
            contentLanguages = langs,
        )

        // 1. FeedTuner tuning (slicing + dedupe + pipeline filters)
        val tuner = FeedTuner(pipeline)
        val tunedSlices = tuner.tune(posts)
        currentTuner = tuner

        // 2. Moderation filter
        val moderated = moderateSlices(tunedSlices)
        stageABaseSlices.clear()
        stageAAuthorDids.clear()
        stageASliceIndicesByUri.clear()
        appendBaseSlicesLocked(moderated)
        stageAKey = null
        stageATunedEpoch = -1L
        stageATunedPostCount = 0

        // 3. Shadow filter & row assembly
        val postShadowRev = deps.postShadowManager.revision.value
        rebuildStageBLocked(hiddenDids, hiddenFromShowLess, loadMoreError, postShadowRev)
        stageBCachedResult
    }
}

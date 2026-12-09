package blue.catbird.data.feed

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationUi
import java.util.concurrent.atomic.AtomicInteger
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeFeedSource(
    private val fetchHandler: suspend (cursor: String?, limit: Int) -> FeedFetchResult,
    override val descriptor: FeedDescriptor = FeedDescriptor.Following,
    private val peekLatestHandler: suspend () -> FeedPost? = { null },
) : FeedSource {
    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult = fetchHandler(cursor, limit)
    override suspend fun peekLatest(): FeedPost? = peekLatestHandler()
}

@OptIn(ExperimentalCoroutinesApi::class)
class FeedPagerTest {

    private fun fPost(
        uri: String,
        authorDid: String = "did:alice",
        langs: List<String> = emptyList(),
    ) = FeedPost(
        uri = uri,
        cid = "cid-$uri",
        author = FeedAuthor(authorDid, "alice", "Alice", null),
        text = "Post $uri",
        indexedAt = "2026-08-24T12:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = false,
        likeUri = null,
        repostUri = null,
        embed = null,
        labels = emptyList(),
        reason = null,
        reply = null,
        langs = langs,
    )
    private fun createDeps(
        feedSource: FeedSource,
        userDid: String = "did:me",
        postShadow: PostShadowManager = PostShadowManager(),
        profileShadow: ProfileShadowManager = ProfileShadowManager(),
    ): FeedPagerDeps {
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)

        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        return FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = postShadow,
            profileShadowManager = profileShadow,
            userDid = userDid,
        )
    }

    @Test
    fun `test direct recalculateRows`() = runTest {
        val feedSource = FakeFeedSource({ _, _ -> FeedFetchResult(emptyList(), null) })
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        val postShadow = PostShadowManager()
        val profileShadow = ProfileShadowManager()

        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = postShadow,
            profileShadowManager = profileShadow,
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        val posts = (1..10).map { fPost("at://p/$it") }
        val (slices, rows) = pager.recalculateRows(
            posts = posts,
            feedViewPrefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.feedViewPrefs,
            langs = emptySet(),
            hiddenDids = emptySet(),
            hiddenFromShowLess = emptySet(),
        )
        println("DIRECT TEST: slices=${slices.size}, rows=${rows.size}")
        assertEquals(10, slices.size)
    }

    @Test
    fun `auto-fill keeps fetching until 30 visible items`() = runTest {
        val feedSource = FakeFeedSource({ cursor, _ ->
            when (cursor) {
                null -> FeedFetchResult((1..10).map { fPost("at://p/$it") }, cursor = "c1")
                "c1" -> FeedFetchResult((11..20).map { fPost("at://p/$it") }, cursor = "c2")
                "c2" -> FeedFetchResult((21..30).map { fPost("at://p/$it") }, cursor = null)
                else -> FeedFetchResult(emptyList(), null)
            }
        })
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        val postShadow = PostShadowManager()
        val profileShadow = ProfileShadowManager()

        val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { prefsRepo.preferences } returns prefsFlow
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = postShadow,
            profileShadowManager = profileShadow,
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        pager.doRefresh(truncate = true)
        advanceUntilIdle()

        val slices = pager.state.value.slices
        println("AUTOFILL TEST: slices=${slices.size}, rawPosts=${pager.state.value}")
        assertTrue("expected >= 30, got ${slices.size}", slices.size >= 30)
    }

    @Test
    fun `showLess replaces row with followup`() = runTest {
        val feedSource = FakeFeedSource({ _, _ ->
            FeedFetchResult(listOf(fPost("at://p/1"), fPost("at://p/2")), cursor = null)
        })
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        val postShadow = PostShadowManager()
        val profileShadow = ProfileShadowManager()

        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = postShadow,
            profileShadowManager = profileShadow,
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        pager.doRefresh(truncate = true)
        advanceUntilIdle()

        pager.showLess("at://p/1")
        advanceUntilIdle()

        val rows = pager.state.value.rows
        assertTrue(rows.any { it is FeedRow.ShowLessFollowup && it.uri == "at://p/1" })
        assertTrue(rows.any { it is FeedRow.Slice && it.slice.post.uri == "at://p/2" })
    }

    @Test
    fun `shadow-hidden authors are dropped from rows`() = runTest {
        val feedSource = FakeFeedSource({ _, _ ->
            FeedFetchResult(listOf(fPost("at://p/1", authorDid = "did:blocked"), fPost("at://p/2", authorDid = "did:alice")), cursor = null)
        })
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        val postShadow = PostShadowManager()
        val profileShadow = ProfileShadowManager()

        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = postShadow,
            profileShadowManager = profileShadow,
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        pager.doRefresh(truncate = true)
        advanceUntilIdle()

        // Mute author
        profileShadow.update("did:blocked") { it.copy(muted = true) }
        testScheduler.runCurrent()
        advanceUntilIdle()

        val visibleSlices = pager.state.value.slices
        assertEquals(1, visibleSlices.size)
        assertEquals("at://p/2", visibleSlices[0].post.uri)
    }

    @Test
    fun `two queued loadMore calls fetch same cursor only once`() = runTest {
        val fetchedCursors = mutableListOf<String?>()
        val loadMoreGate = CompletableDeferred<Unit>()

        val feedSource = FakeFeedSource({ cursor, _ ->
            fetchedCursors.add(cursor)
            when (cursor) {
                null -> FeedFetchResult((1..30).map { fPost("at://p/$it") }, cursor = "c1")
                "c1" -> {
                    loadMoreGate.await()
                    FeedFetchResult((31..60).map { fPost("at://p/$it") }, cursor = "c2")
                }
                else -> FeedFetchResult(emptyList(), null)
            }
        })
        val deps = createDeps(feedSource)
        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.advanceTimeBy(1000)

        assertEquals(listOf(null), fetchedCursors)

        // Queue two loadMore calls before dispatcher runs them
        pager.loadMore()
        pager.loadMore()

        testScheduler.advanceTimeBy(1000)
        loadMoreGate.complete(Unit)
        testScheduler.advanceTimeBy(1000)
        val c1Fetches = fetchedCursors.count { it == "c1" }
        assertEquals("cursor c1 must be fetched only once for queued loadMore calls", 1, c1Fetches)
    }

    @Test
    fun `refresh preempts loadMore and resets its loading flag so fresh pagination succeeds`() = runTest {
        val loadMoreGate = CompletableDeferred<Unit>()
        val fetchedCursors = mutableListOf<String?>()
        var refreshCount = 0

        val feedSource = FakeFeedSource({ cursor, _ ->
            fetchedCursors.add(cursor)
            when (cursor) {
                null -> {
                    refreshCount++
                    if (refreshCount == 1) {
                        FeedFetchResult((1..30).map { fPost("at://p/$it") }, cursor = "c1")
                    } else {
                        FeedFetchResult((101..130).map { fPost("at://p/$it") }, cursor = "fresh-c1")
                    }
                }
                "c1" -> {
                    loadMoreGate.await()
                    FeedFetchResult((31..60).map { fPost("at://p/$it") }, cursor = "c2")
                }
                "fresh-c1" -> {
                    FeedFetchResult((131..160).map { fPost("at://p/$it") }, cursor = "fresh-c2")
                }
                else -> FeedFetchResult(emptyList(), null)
            }
        })
        val deps = createDeps(feedSource)
        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.advanceTimeBy(1000)

        // Trigger loadMore which suspends on c1
        pager.loadMore()
        testScheduler.advanceTimeBy(1000)
        assertTrue("isLoadingMore should be true while loadMore is suspended", pager.state.value.isLoadingMore)

        // Refresh is triggered, preempting loadMore
        pager.refresh(truncate = true)
        testScheduler.advanceTimeBy(1000)

        // Old loadMore completes suspended fetch, but generation is stale
        loadMoreGate.complete(Unit)
        testScheduler.advanceTimeBy(1000)

        // Fresh pagination: isLoadingMore must NOT be stranded at true
        assertFalse("isLoadingMore must be reset after refresh preempts loadMore", pager.state.value.isLoadingMore)
        assertFalse("isRefreshing must be false", pager.state.value.isRefreshing)

        // Calling loadMore must now succeed and fetch fresh-c1
        pager.loadMore()
        testScheduler.advanceTimeBy(1000)

        assertTrue(
            "fresh pagination should fetch fresh-c1 after refresh preempts previous loadMore",
            fetchedCursors.contains("fresh-c1"),
        )
        assertFalse("isLoadingMore must not be stranded after fresh pagination completes", pager.state.value.isLoadingMore)
    }

    @Test
    fun `auto-fill and manual loadMore must not concurrently consume same cursor`() = runTest {
        val fetchedCursors = mutableListOf<String?>()
        val autoFillGate = CompletableDeferred<Unit>()

        val feedSource = FakeFeedSource({ cursor, _ ->
            fetchedCursors.add(cursor)
            when (cursor) {
                null -> FeedFetchResult((1..10).map { fPost("at://p/$it") }, cursor = "c1")
                "c1" -> {
                    autoFillGate.await()
                    FeedFetchResult((11..40).map { fPost("at://p/$it") }, cursor = "c2")
                }
                else -> FeedFetchResult(emptyList(), null)
            }
        })
        val deps = createDeps(feedSource)
        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }

        // Initial fetch returns 10 items, autoFillIfNeeded is triggered for "c1" and suspends
        testScheduler.runCurrent()
        assertEquals(listOf(null, "c1"), fetchedCursors)

        // User or UI calls loadMore while autoFill is suspended on "c1"
        pager.loadMore()
        testScheduler.runCurrent()

        // Release the autoFill gate
        autoFillGate.complete(Unit)
        advanceUntilIdle()

        // "c1" must not be fetched twice concurrently
        val c1Fetches = fetchedCursors.count { it == "c1" }
        assertEquals("auto-fill and manual loadMore must not concurrently consume cursor c1", 1, c1Fetches)
    }

    @Test
    fun `cancelling refresh does not strand loading or refreshing flags`() = runTest {
        val refreshGate = CompletableDeferred<Unit>()

        val feedSource = FakeFeedSource({ _, _ ->
            refreshGate.await()
            FeedFetchResult((1..30).map { fPost("at://p/$it") }, cursor = null)
        })
        val deps = createDeps(feedSource)
        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        advanceUntilIdle() // Initial refresh suspended on refreshGate

        // Launch an explicit refresh and cancel it while suspended
        val refreshJob = pager.refresh(truncate = true)
        testScheduler.runCurrent()
        assertTrue("isRefreshing should be true while refresh is in flight", pager.state.value.isRefreshing)

        refreshJob.cancel()
        testScheduler.runCurrent()

        assertFalse("isRefreshing must not be stranded after cancellation", pager.state.value.isRefreshing)
        assertFalse("isLoading must not be stranded after cancellation", pager.state.value.isLoading)
    }

    @Test
    fun `cancelling auto-fill propagates cancellation`() = runTest {
        val autoFillGate = CompletableDeferred<Unit>()

        val feedSource = FakeFeedSource({ cursor, _ ->
            when (cursor) {
                null -> FeedFetchResult((1..10).map { fPost("at://p/$it") }, cursor = "c1")
                "c1" -> {
                    autoFillGate.await()
                    FeedFetchResult((11..40).map { fPost("at://p/$it") }, cursor = null)
                }
                else -> FeedFetchResult(emptyList(), null)
            }
        })
        val deps = createDeps(feedSource)
        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.runCurrent() // Init refresh done, autoFill suspended on c1

        var caughtCancellation = false
        val job = backgroundScope.launch {
            try {
                pager.doRefresh(truncate = false)
            } catch (e: CancellationException) {
                caughtCancellation = true
                throw e
            }
        }
        testScheduler.runCurrent()

        // Cancel during autoFill
        job.cancel()
        testScheduler.runCurrent()

        assertTrue("Cancellation must propagate when auto-fill is cancelled", caughtCancellation)
        assertFalse("Cancellation must not set loadMoreError", pager.state.value.loadMoreError)
        assertFalse(
            "Cancellation must not show retry row",
            pager.state.value.rows.any { it is FeedRow.LoadMoreError },
        )
    }

    @Test
    fun `auto-fill failure exposes loadMoreError retry row and retryLoadMore succeeds`() = runTest {
        val autoFillGate = CompletableDeferred<Unit>()
        var c1Attempt = 0

        val feedSource = FakeFeedSource({ cursor, _ ->
            when (cursor) {
                null -> FeedFetchResult((1..10).map { fPost("at://p/$it") }, cursor = "c1")
                "c1" -> {
                    c1Attempt++
                    if (c1Attempt == 1) {
                        autoFillGate.await()
                        throw RuntimeException("Transient auto-fill failure")
                    } else {
                        FeedFetchResult((11..40).map { fPost("at://p/$it") }, cursor = null)
                    }
                }
                else -> FeedFetchResult(emptyList(), null)
            }
        })
        val deps = createDeps(feedSource)
        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.advanceTimeBy(1000) // Init refresh done (10 posts), autoFill suspended on c1

        // User/UI calls loadMore while autoFill is active -> rejected
        pager.loadMore()
        testScheduler.runCurrent()
        assertFalse("loadMore should be rejected while auto-fill is running", pager.state.value.isLoadingMore)

        // Trigger transient failure in auto-fill
        autoFillGate.complete(Unit)
        testScheduler.advanceTimeBy(1000)
        // Auto-fill failed: loadMoreError is set, retry row exists, initial 10 posts preserved
        assertTrue("auto-fill failure must expose loadMoreError", pager.state.value.loadMoreError)
        assertTrue(
            "auto-fill failure must append LoadMoreError retry row",
            pager.state.value.rows.any { it is FeedRow.LoadMoreError },
        )
        assertEquals(10, pager.state.value.slices.size)

        // User triggers retryLoadMore -> succeeds and appends
        pager.retryLoadMore()
        testScheduler.advanceTimeBy(1000)

        assertFalse("loadMoreError must be cleared after successful retry", pager.state.value.loadMoreError)
        assertFalse(
            "LoadMoreError row must be removed after successful retry",
            pager.state.value.rows.any { it is FeedRow.LoadMoreError },
        )
        assertEquals("Retry should fetch remaining posts and append", 40, pager.state.value.slices.size)
    }

    @Test
    fun `hasNewPosts returns false when peeked post is already loaded and true when unseen`() = runTest {
        var latestPost: FeedPost? = fPost("at://p/1")
        val feedSource = FakeFeedSource(
            fetchHandler = { _, _ ->
                FeedFetchResult((1..30).map { fPost("at://p/$it") }, cursor = null)
            },
            peekLatestHandler = { latestPost },
        )
        val deps = createDeps(feedSource)
        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        pager.doRefresh(truncate = true)
        advanceUntilIdle()

        // Latest post on server is at://p/1, which is already in rawPosts
        assertFalse(
            "hasNewPosts must return false when peekLatest returns an already-loaded post",
            pager.hasNewPosts(),
        )

        // New unseen post arrives on server
        latestPost = fPost("at://p/new-999")
        assertTrue(
            "hasNewPosts must return true when peekLatest returns a genuinely unseen post",
            pager.hasNewPosts(),
        )
    }

    @Test
    fun `loading 5 pages via loadMore moderates each post once linearly`() = runTest {
        val moderateCount = AtomicInteger(0)
        val feedSource = FakeFeedSource({ cursor, _ ->
            when (cursor) {
                null -> FeedFetchResult((1..30).map { fPost("at://p/$it") }, cursor = "c1")
                "c1" -> FeedFetchResult((31..60).map { fPost("at://p/$it") }, cursor = "c2")
                "c2" -> FeedFetchResult((61..90).map { fPost("at://p/$it") }, cursor = "c3")
                "c3" -> FeedFetchResult((91..120).map { fPost("at://p/$it") }, cursor = "c4")
                "c4" -> FeedFetchResult((121..150).map { fPost("at://p/$it") }, cursor = null)
                else -> FeedFetchResult(emptyList(), null)
            }
        })
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } answers {
            moderateCount.incrementAndGet()
            ModerationDecision(emptyList(), false)
        }

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = PostShadowManager(),
            profileShadowManager = ProfileShadowManager(),
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.runCurrent()
        assertEquals(30, pager.state.value.slices.size)
        assertEquals(30, moderateCount.get())

        repeat(4) {
            pager.loadMore()
            testScheduler.runCurrent()
        }

        assertEquals(150, pager.state.value.slices.size)
        assertEquals("Each post across 5 pages must be moderated once (linear, not quadratic)", 150, moderateCount.get())
    }

    @Test
    fun `postShadow updates skip unaffected pagers and patch loaded URIs in place without remoderating`() = runTest {
        val moderateCount = AtomicInteger(0)
        val postShadow = PostShadowManager()
        val feedSource = FakeFeedSource({ _, _ ->
            FeedFetchResult((1..30).map { fPost("at://p/$it") }, cursor = null)
        })
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } answers {
            moderateCount.incrementAndGet()
            ModerationDecision(emptyList(), false)
        }

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = postShadow,
            profileShadowManager = ProfileShadowManager(),
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.runCurrent()
        assertEquals(30, pager.state.value.slices.size)

        val initialModCount = moderateCount.get()
        val initialRebuilds = pager.stageBRebuildCount
        val initialTargeted = pager.targetedShadowUpdateCount

        // 1. Unrelated post URI -> zero moderation and zero row rebuilds
        postShadow.update("at://other/999") { it.copy(likeUri = ShadowUri.Pending) }
        testScheduler.runCurrent()
        assertEquals(initialModCount, moderateCount.get())
        assertEquals(initialRebuilds, pager.stageBRebuildCount)
        assertEquals(initialTargeted, pager.targetedShadowUpdateCount)

        // 2. Loaded URI optimistic like -> in-place update without moderation or full Stage B rebuild
        postShadow.update("at://p/1") { it.copy(likeUri = ShadowUri.Pending) }
        testScheduler.runCurrent()
        assertEquals(initialModCount, moderateCount.get())
        assertEquals(initialRebuilds, pager.stageBRebuildCount)
        assertEquals(initialTargeted + 1, pager.targetedShadowUpdateCount)
        val pendingRow = pager.state.value.rows.filterIsInstance<FeedRow.Slice>().first { it.slice.post.uri == "at://p/1" }
        assertEquals(1, pendingRow.cardData?.likeCount)
        assertEquals("optimistic:like:pending", pendingRow.cardData?.likeUri)

        // 3. Confirmed server like URI -> count stays 1 (no double-counting from base slice)
        postShadow.update("at://p/1") { it.copy(likeUri = ShadowUri.Set("at://did/like/1")) }
        testScheduler.runCurrent()
        assertEquals(initialModCount, moderateCount.get())
        assertEquals(initialRebuilds, pager.stageBRebuildCount)
        val confirmedRow = pager.state.value.rows.filterIsInstance<FeedRow.Slice>().first { it.slice.post.uri == "at://p/1" }
        assertEquals(1, confirmedRow.cardData?.likeCount)
        assertEquals("at://did/like/1", confirmedRow.cardData?.likeUri)

        // 4. Deletion tombstone removes slice via Stage B rebuild without re-moderating
        postShadow.update("at://p/1") { it.copy(isDeleted = true) }
        testScheduler.runCurrent()
        assertEquals(initialModCount, moderateCount.get())
        assertEquals(initialRebuilds + 1, pager.stageBRebuildCount)
        assertEquals(29, pager.state.value.slices.size)
        assertFalse(pager.state.value.slices.any { it.post.uri == "at://p/1" })
    }

    @Test
    fun `profileShadow follow toggle and unrelated author mute do not trigger FeedPager rebuild`() = runTest {
        val moderateCount = AtomicInteger(0)
        val profileShadow = ProfileShadowManager()
        val feedSource = FakeFeedSource({ _, _ ->
            FeedFetchResult((1..30).map { fPost("at://p/$it", authorDid = "did:alice") }, cursor = null)
        })
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } answers {
            moderateCount.incrementAndGet()
            ModerationDecision(emptyList(), false)
        }

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = PostShadowManager(),
            profileShadowManager = profileShadow,
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.runCurrent()
        assertEquals(30, pager.state.value.slices.size)

        val initialModCount = moderateCount.get()
        val initialRebuilds = pager.stageBRebuildCount

        // Follow toggle does not change filteredAuthorDids
        profileShadow.update("did:alice") { it.copy(followingUri = ShadowUri.Pending) }
        testScheduler.runCurrent()
        assertEquals(initialModCount, moderateCount.get())
        assertEquals(initialRebuilds, pager.stageBRebuildCount)

        // Muting an author absent from this pager skips Stage B rebuild
        profileShadow.update("did:unrelated") { it.copy(muted = true) }
        testScheduler.runCurrent()
        assertEquals(initialModCount, moderateCount.get())
        assertEquals(initialRebuilds, pager.stageBRebuildCount)

        // Muting a loaded author drops slices via Stage B without re-running Stage A moderation
        profileShadow.update("did:alice") { it.copy(muted = true) }
        testScheduler.runCurrent()
        assertEquals(initialModCount, moderateCount.get())
        assertEquals(initialRebuilds + 1, pager.stageBRebuildCount)
        assertTrue(pager.state.value.slices.isEmpty())
    }

    @Test
    fun `incremental loadMore preserves preferredLangOnly fallback behavior`() = runTest {
        val feedSource = FakeFeedSource(
            descriptor = FeedDescriptor.Feedgen("at://did:plc:gen/app.bsky.feed.generator/custom"),
            fetchHandler = { cursor, _ ->
                when (cursor) {
                    null -> FeedFetchResult((1..30).map { fPost("at://p/en/$it", langs = listOf("en")) }, cursor = "c1")
                    "c1" -> FeedFetchResult((1..30).map { fPost("at://p/ja/$it", langs = listOf("ja")) }, cursor = null)
                    else -> FeedFetchResult(emptyList(), null)
                }
            },
        )
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(listOf("en"))
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        val deps = FeedPagerDeps(
            feedSource = feedSource,
            preferencesRepository = prefsRepo,
            settingsRepository = settingsRepo,
            moderationEngine = modEngine,
            postShadowManager = PostShadowManager(),
            profileShadowManager = ProfileShadowManager(),
            userDid = "did:me",
        )

        val pager = FeedPager(backgroundScope, feedSource.descriptor, deps)
        backgroundScope.launch { pager.state.collect {} }
        testScheduler.runCurrent()
        assertEquals(30, pager.state.value.slices.size)

        pager.loadMore()
        testScheduler.runCurrent()
        assertEquals(
            "Non-matching page 2 must not leak when page 1 already matched preferred language",
            30,
            pager.state.value.slices.size,
        )
        assertTrue(pager.state.value.slices.all { it.post.uri.startsWith("at://p/en/") })
    }
}

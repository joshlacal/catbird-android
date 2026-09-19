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
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationUi
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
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
) : FeedSource {
    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult = fetchHandler(cursor, limit)
    override suspend fun peekLatest(): FeedPost? = null
}

@OptIn(ExperimentalCoroutinesApi::class)
class FeedPagerTest {

    private fun fPost(uri: String, authorDid: String = "did:alice") = FeedPost(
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
    )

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
}

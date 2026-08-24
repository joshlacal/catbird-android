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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `auto-fill keeps fetching until 30 visible items`() = runTest {
        val feedSource = mockk<FeedSource>()
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        val postShadow = PostShadowManager()
        val profileShadow = ProfileShadowManager()

        val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { prefsRepo.preferences } returns prefsFlow
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        // Page 1 has 10 posts
        coEvery { feedSource.fetch(cursor = null, limit = 30) } returns
            FeedFetchResult((1..10).map { fPost("at://p/$it") }, cursor = "c1")
        // Page 2 has 10 posts
        coEvery { feedSource.fetch(cursor = "c1", limit = 30) } returns
            FeedFetchResult((11..20).map { fPost("at://p/$it") }, cursor = "c2")
        // Page 3 has 10 posts
        coEvery { feedSource.fetch(cursor = "c2", limit = 30) } returns
            FeedFetchResult((21..30).map { fPost("at://p/$it") }, cursor = "c3")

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
        advanceUntilIdle()

        val slices = pager.state.value.slices
        assertTrue("expected >= 30, got ${slices.size}", slices.size >= 30)
    }

    @Test
    fun `showLess replaces row with followup`() = runTest {
        val feedSource = mockk<FeedSource>()
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        val postShadow = PostShadowManager()
        val profileShadow = ProfileShadowManager()

        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        coEvery { feedSource.fetch(cursor = null, limit = 30) } returns
            FeedFetchResult(listOf(fPost("at://p/1"), fPost("at://p/2")), cursor = null)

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
        advanceUntilIdle()

        pager.showLess("at://p/1")
        advanceUntilIdle()

        val rows = pager.state.value.rows
        assertTrue(rows.any { it is FeedRow.ShowLessFollowup && it.uri == "at://p/1" })
        assertTrue(rows.any { it is FeedRow.Slice && it.slice.post.uri == "at://p/2" })
    }

    @Test
    fun `shadow-hidden authors are dropped from rows`() = runTest {
        val feedSource = mockk<FeedSource>()
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val modEngine = mockk<ModerationEngine>(relaxed = true)
        val postShadow = PostShadowManager()
        val profileShadow = ProfileShadowManager()

        every { prefsRepo.preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepo.observeContentLanguages() } returns MutableStateFlow(emptyList())
        every { modEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)

        coEvery { feedSource.fetch(cursor = null, limit = 30) } returns
            FeedFetchResult(listOf(fPost("at://p/1", authorDid = "did:blocked"), fPost("at://p/2", authorDid = "did:alice")), cursor = null)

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
        advanceUntilIdle()

        // Mute author
        profileShadow.update("did:blocked") { it.copy(muted = true) }
        advanceUntilIdle()

        val visibleSlices = pager.state.value.slices
        assertEquals(1, visibleSlices.size)
        assertEquals("at://p/2", visibleSlices[0].post.uri)
    }
}

package blue.catbird.data.feed

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.feed.FeedRow
import blue.catbird.domain.feed.InterstitialKind
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedPagerInterstitialTest {
    private fun samplePosts(count: Int): List<FeedPost> =
        (1..count).map { index ->
            FeedPost(
                uri = "at://did:plc:a/app.bsky.feed.post/$index",
                cid = "cid-$index",
                author = FeedAuthor("did:plc:a$index", "user$index.bsky.social", "User $index", null),
                text = "Post $index",
                indexedAt = "2026-12-27T12:00:${index.toString().padStart(2, '0')}Z",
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
        }

    private fun createDeps(feedSource: FeedSource): FeedPagerDeps {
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
            postShadowManager = PostShadowManager(),
            profileShadowManager = ProfileShadowManager(),
            userDid = "did:plc:me",
        )
    }

    @Test
    fun `Home Following feed emits all five interstitial slots`() =
        runTest {
            val source = FakeFeedSource({ _, _ -> FeedFetchResult(emptyList(), null) }, descriptor = FeedDescriptor.Following)
            val pager = FeedPager(backgroundScope, FeedDescriptor.Following, createDeps(source))

            val (_, rows) =
                pager.recalculateRows(
                    posts = samplePosts(32),
                    feedViewPrefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.feedViewPrefs,
                    langs = emptySet(),
                    hiddenDids = emptySet(),
                    hiddenFromShowLess = emptySet(),
                )

            val interstitials = rows.filterIsInstance<FeedRow.InterstitialSlot>()
            assertEquals(
                listOf(
                    InterstitialKind.PROGRESS_GUIDE,
                    InterstitialKind.COMPOSER_PROMPT,
                    InterstitialKind.TRENDING_TOPICS,
                    InterstitialKind.SUGGESTED_FOLLOWS,
                    InterstitialKind.TRENDING_VIDEOS,
                ),
                interstitials.map { it.kind },
            )
        }

    @Test
    fun `Discover feed emits all five interstitial slots`() =
        runTest {
            val descriptor = FeedDescriptor.Feedgen(FeedConstants.DISCOVER_FEED_URI)
            val source = FakeFeedSource({ _, _ -> FeedFetchResult(emptyList(), null) }, descriptor = descriptor)
            val pager = FeedPager(backgroundScope, descriptor, createDeps(source))

            val (_, rows) =
                pager.recalculateRows(
                    posts = samplePosts(32),
                    feedViewPrefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.feedViewPrefs,
                    langs = emptySet(),
                    hiddenDids = emptySet(),
                    hiddenFromShowLess = emptySet(),
                )

            val interstitials = rows.filterIsInstance<FeedRow.InterstitialSlot>()
            assertEquals(
                listOf(
                    InterstitialKind.PROGRESS_GUIDE,
                    InterstitialKind.COMPOSER_PROMPT,
                    InterstitialKind.TRENDING_TOPICS,
                    InterstitialKind.SUGGESTED_FOLLOWS,
                    InterstitialKind.TRENDING_VIDEOS,
                ),
                interstitials.map { it.kind },
            )
        }

    @Test
    fun `Custom non-Discover feed omits Home and Discover interstitials`() =
        runTest {
            val descriptor = FeedDescriptor.Feedgen("at://did:plc:custom/app.bsky.feed.generator/cats")
            val source = FakeFeedSource({ _, _ -> FeedFetchResult(emptyList(), null) }, descriptor = descriptor)
            val pager = FeedPager(backgroundScope, descriptor, createDeps(source))

            val (_, rows) =
                pager.recalculateRows(
                    posts = samplePosts(10),
                    feedViewPrefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.feedViewPrefs,
                    langs = emptySet(),
                    hiddenDids = emptySet(),
                    hiddenFromShowLess = emptySet(),
                )

            val interstitials = rows.filterIsInstance<FeedRow.InterstitialSlot>()
            assertTrue(interstitials.isEmpty())
        }
}

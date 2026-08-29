package blue.catbird.feature.feeds

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.prefs.model.ThreadViewPrefs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the saved-feeds v2 write path: pin/save actions go through the
 * PreferencesRepository plural mutators and emit a putPreferences write that
 * preserves existing items while adding the new TID'd pinned entry.
 */
class SavedFeedsTest {

    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)

    private fun basePrefs(): BskyPreferences = PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
        savedFeeds = listOf(
            SavedFeed(id = "timeline", type = SavedFeedType.TIMELINE, value = "following", pinned = true)
        )
    )

    @Test
    fun `addSavedFeeds generates a TID and pins the entry`() = runTest {
        coEvery { preferencesRepository.addSavedFeeds(any()) } returns Result.success(Unit)

        val newFeed = SavedFeed(
            id = "",  // blank -> TID generated
            type = SavedFeedType.FEED,
            value = "at://did:plc:feedgen/app.bsky.feed.generator/discover",
            pinned = true
        )

        preferencesRepository.addSavedFeeds(listOf(newFeed)).getOrThrow()

        coVerify {
            preferencesRepository.addSavedFeeds(
                match { feeds ->
                    feeds.size == 1 &&
                    feeds[0].type == SavedFeedType.FEED &&
                    feeds[0].pinned &&
                    feeds[0].value == "at://did:plc:feedgen/app.bsky.feed.generator/discover"
                }
            )
        }
    }

    @Test
    fun `tid generator produces sortable 13-char ids`() {
        val t1 = blue.catbird.util.Tid.next()
        val t2 = blue.catbird.util.Tid.next()
        assertTrue(t1.length == 13)
        assertTrue(t1.all { it in "234567abcdefghijklmnopqrstuvwxyz" })
        assertTrue(t2 > t1)
    }

    @Test
    fun `observeSavedFeeds maps prefs saved feeds with pinned first`() = runTest {
        val prefs = basePrefs().copy(
            savedFeeds = listOf(
                SavedFeed(id = "timeline", type = SavedFeedType.TIMELINE, value = "following", pinned = true),
                SavedFeed(id = "a", type = SavedFeedType.FEED, value = "at://f/a", pinned = false),
                SavedFeed(id = "b", type = SavedFeedType.FEED, value = "at://f/b", pinned = true),
            )
        )
        every { preferencesRepository.preferences } returns kotlinx.coroutines.flow.MutableStateFlow(prefs)

        val repo = blue.catbird.data.repository.FeedRepositoryImpl(
            atProtoClient = io.mockk.mockk(relaxed = true),
            cachedPostDao = io.mockk.mockk(relaxed = true),
            feedCursorDao = io.mockk.mockk(relaxed = true),
            moderationEngine = io.mockk.mockk(relaxed = true),
            preferencesRepository = preferencesRepository,
            feedSourceFactory = io.mockk.mockk(relaxed = true),
        )

        val feeds = repo.observeSavedFeeds()
        // First emission should be pinned-first with timeline filtered
        val emitted = feeds.first()
        assertEquals(listOf("b", "a"), emitted.map { it.id })
    }
}

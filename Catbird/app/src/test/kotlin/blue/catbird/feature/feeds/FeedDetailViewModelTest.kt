package blue.catbird.feature.feeds

import blue.catbird.util.recordFixtureCid
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.FeedRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorViewerState
import blue.catbird.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FeedDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val feedRepo = mockk<FeedRepository>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)

    private val testFeedUri = "at://did:plc:creator/app.bsky.feed.generator/test"

    private fun mockGen(liked: Boolean = false, count: Int = 10) = AppBskyFeedDefsGeneratorView(
        uri = ATProtocolURI(testFeedUri),
        cid = CID(recordFixtureCid("feed")),
        did = DID.parse("did:plc:creator"),
        creator = AppBskyActorDefsProfileView(
            did = DID.parse("did:plc:creator"),
            handle = Handle("creator.bsky.social"),
            displayName = "Creator",
            avatar = null,
        ),
        displayName = "Test Feed",
        likeCount = count.toLong(),
        viewer = AppBskyFeedDefsGeneratorViewerState(
            like = if (liked) ATProtocolURI("at://did:me/app.bsky.feed.like/123") else null,
        ),
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    @Test
    fun `togglePinned calls addSavedFeeds when unsaved and updateSavedFeeds when saved`() = runTest {
        val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { prefsRepo.preferences } returns prefsFlow
        coEvery { feedRepo.getFeedGenerator(testFeedUri) } returns Result.success(mockGen())
        coEvery { prefsRepo.addSavedFeeds(any()) } returns Result.success(Unit)
        coEvery { prefsRepo.updateSavedFeeds(any()) } returns Result.success(Unit)

        val vm = FeedDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("feedUri" to testFeedUri)),
            client = client,
            feedRepository = feedRepo,
            preferencesRepository = prefsRepo,
        )
        advanceUntilIdle()

        // 1. Unsaved -> calls addSavedFeeds with pinned = true
        vm.togglePinned()
        advanceUntilIdle()

        coVerify {
            prefsRepo.addSavedFeeds(match { feeds ->
                feeds.size == 1 && feeds[0].value == testFeedUri && feeds[0].pinned
            })
        }

        // 2. Saved -> calls updateSavedFeeds with pinned flipped
        val existingFeed = SavedFeed("sf1", SavedFeedType.FEED, testFeedUri, pinned = true)
        prefsFlow.value = prefsFlow.value.copy(savedFeeds = listOf(existingFeed))
        advanceUntilIdle()

        vm.togglePinned()
        advanceUntilIdle()

        coVerify {
            prefsRepo.updateSavedFeeds(match { feeds ->
                feeds.size == 1 && feeds[0].value == testFeedUri && !feeds[0].pinned
            })
        }
    }
}

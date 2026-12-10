package blue.catbird.feature.feeds

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.FeedRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorViewerState
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordOutput
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.util.MainDispatcherRule
import blue.catbird.util.recordFixtureCid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class FeedDetailViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val feedRepo = mockk<FeedRepository>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)

    private val testFeedUri = "at://did:plc:creator/app.bsky.feed.generator/test"

    private fun mockGen(
        liked: Boolean = false,
        count: Int = 10,
    ) = AppBskyFeedDefsGeneratorView(
        uri = ATProtocolURI(testFeedUri),
        cid = CID(recordFixtureCid("feed")),
        did = DID.parse("did:plc:creator"),
        creator =
            AppBskyActorDefsProfileView(
                did = DID.parse("did:plc:creator"),
                handle = Handle("creator.bsky.social"),
                displayName = "Creator",
                avatar = null,
            ),
        displayName = "Test Feed",
        likeCount = count.toLong(),
        viewer =
            AppBskyFeedDefsGeneratorViewerState(
                like = if (liked) ATProtocolURI("at://did:me/app.bsky.feed.like/123") else null,
            ),
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    @Test
    fun `togglePinned calls addSavedFeeds when unsaved and updateSavedFeeds when saved`() =
        runTest {
            val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
            every { prefsRepo.preferences } returns prefsFlow
            coEvery { feedRepo.getFeedGenerator(testFeedUri) } returns Result.success(mockGen())
            coEvery { prefsRepo.addSavedFeeds(any()) } returns Result.success(Unit)
            coEvery { prefsRepo.updateSavedFeeds(any()) } returns Result.success(Unit)

            val vm =
                FeedDetailViewModel(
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
                prefsRepo.addSavedFeeds(
                    match { feeds ->
                        feeds.size == 1 && feeds[0].value == testFeedUri && feeds[0].pinned
                    },
                )
            }

            // 2. Saved -> calls updateSavedFeeds with pinned flipped
            val existingFeed = SavedFeed("sf1", SavedFeedType.FEED, testFeedUri, pinned = true)
            prefsFlow.value = prefsFlow.value.copy(savedFeeds = listOf(existingFeed))
            advanceUntilIdle()

            vm.togglePinned()
            advanceUntilIdle()

            coVerify {
                prefsRepo.updateSavedFeeds(
                    match { feeds ->
                        feeds.size == 1 && feeds[0].value == testFeedUri && !feeds[0].pinned
                    },
                )
            }
        }

    private fun TestScope.newVm(prefsFlow: MutableStateFlow<BskyPreferences>): Pair<FeedDetailViewModel, MutableList<String>> {
        every { prefsRepo.preferences } returns prefsFlow
        coEvery { feedRepo.getFeedGenerator(testFeedUri) } returns Result.success(mockGen())
        val vm =
            FeedDetailViewModel(
                savedStateHandle = SavedStateHandle(mapOf("feedUri" to testFeedUri)),
                client = client,
                feedRepository = feedRepo,
                preferencesRepository = prefsRepo,
            )
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.messages.toList(messages) }
        advanceUntilIdle()
        return vm to messages
    }

    @Test
    fun `toggleSaved failure surfaces a message and clears pending state`() =
        runTest {
            coEvery { prefsRepo.addSavedFeeds(any()) } returns Result.failure(IllegalStateException("offline"))
            val (vm, messages) = newVm(MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS))

            vm.toggleSaved()
            advanceUntilIdle()

            assertEquals(listOf("Couldn't update saved feeds"), messages)
            assertFalse(vm.uiState.value.isMutationPending)
        }

    @Test
    fun `togglePinned failure surfaces a message`() =
        runTest {
            coEvery { prefsRepo.addSavedFeeds(any()) } returns Result.failure(IllegalStateException("offline"))
            val (vm, messages) = newVm(MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS))

            vm.togglePinned()
            advanceUntilIdle()

            assertEquals(listOf("Couldn't update pinned feeds"), messages)
        }

    @Test
    fun `toggleLike with a failed createRecord rolls back and surfaces a message`() =
        runTest {
            every { client.getDid() } returns "did:plc:me"
            mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordKt")
            coEvery {
                client.com.atproto.repo
                    .createRecord(any())
            } returns
                ATProtoResponse<ComAtprotoRepoCreateRecordOutput>(responseCode = 500, data = null, errorBody = "boom")
            val (vm, messages) = newVm(MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS))

            vm.toggleLike()
            advanceUntilIdle()

            assertEquals(null, vm.uiState.value.likeUri)
            assertEquals(10, vm.uiState.value.likeCount)
            assertEquals(listOf("Couldn't like this feed"), messages)
        }

    @Test
    fun `removeFromSavedFeeds removes a saved feed and confirms`() =
        runTest {
            val existing = SavedFeed("sf1", SavedFeedType.FEED, testFeedUri, pinned = false)
            coEvery { prefsRepo.removeSavedFeeds(any()) } returns Result.success(Unit)
            val (vm, messages) =
                newVm(
                    MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(savedFeeds = listOf(existing))),
                )

            vm.removeFromSavedFeeds()
            advanceUntilIdle()

            coVerify(exactly = 1) { prefsRepo.removeSavedFeeds(listOf("sf1")) }
            assertEquals(listOf("Removed from your feeds"), messages)
        }

    @Test
    fun `removeFromSavedFeeds on an unsaved feed makes no call`() =
        runTest {
            val (vm, messages) = newVm(MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS))

            vm.removeFromSavedFeeds()
            advanceUntilIdle()

            coVerify(exactly = 0) { prefsRepo.removeSavedFeeds(any()) }
            assertEquals(listOf("This feed isn't in your saved feeds"), messages)
        }
}

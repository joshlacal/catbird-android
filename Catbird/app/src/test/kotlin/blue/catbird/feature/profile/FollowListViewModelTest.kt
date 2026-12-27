package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FollowPage
import blue.catbird.domain.model.ProfileView
import blue.catbird.services.feed.ProfileShadowManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FollowListViewModelTest {
    private val actor = "did:example:reader"
    private val alice = ProfileView("did:example:alice", "alice.test", "Alice", null, null)
    private val sky = ProfileView("did:example:sky", "sky.test", "Sky", null, null)
    private val repository = mockk<ProfileRepository>()
    private lateinit var model: FollowListViewModel
    private val state get() = model.uiState.value

    @Before
    fun setup() {
        Dispatchers.setMain(StandardTestDispatcher())
        model = FollowListViewModel(SavedStateHandle(mapOf("did" to actor)), repository, ProfileShadowManager(), mockk())
    }

    @After
    fun tearDown() {
        model.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    private fun TestScope.observe(kind: FollowListKind) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect() }
        model.initialize(kind)
        advanceUntilIdle()
    }

    private fun page(
        vararg people: ProfileView,
        cursor: String? = null,
    ) = Result.success(FollowPage(people.toList(), cursor, cursor != null))

    private fun offline() = Result.failure<FollowPage>(IllegalStateException("Offline"))

    @Test
    fun failedFirstRequestRetriesOnceAndReturningDoesNotRestartIt() =
        runTest {
            coEvery { repository.getFollowers(actor, null) } returnsMany listOf(offline(), page(alice))
            observe(FollowListKind.FOLLOWERS)
            assertEquals(FollowListRequest.INITIAL, state.failedRequest)
            model.retry()
            model.retry()
            advanceUntilIdle()
            model.initialize(FollowListKind.FOLLOWERS)
            advanceUntilIdle()
            coVerify(exactly = 2) { repository.getFollowers(actor, null) }
            assertEquals(listOf(alice), state.profiles)
            assertNull(state.failedRequest)
        }

    @Test
    fun pageFailureRetainsRowsAndCursorAndRequiresExplicitRetry() =
        runTest {
            coEvery { repository.getFollowing(actor, null) } returns page(alice, cursor = "page2")
            coEvery { repository.getFollowing(actor, "page2") } returnsMany listOf(offline(), page(alice, sky, cursor = "page2"))
            observe(FollowListKind.FOLLOWING)
            model.loadMore()
            model.loadMore()
            advanceUntilIdle()
            model.loadMore()
            advanceUntilIdle()
            assertEquals(FollowListRequest.MORE, state.failedRequest)
            assertEquals(listOf(alice), state.profiles)
            assertEquals("page2", state.cursor)
            coVerify(exactly = 1) { repository.getFollowing(actor, "page2") }
            model.retry()
            advanceUntilIdle()
            assertEquals(listOf(alice, sky), state.profiles)
            assertNull(state.cursor)
            assertNull(state.failedRequest)
        }

    @Test
    fun refreshingKnownFollowersPreservesVisiblePeopleOnFailureThenReplacesThem() =
        runTest {
            coEvery { repository.getKnownFollowers(actor, null) } returnsMany listOf(page(alice, cursor = "old"), offline(), page(sky))
            observe(FollowListKind.KNOWN_FOLLOWERS)
            model.refresh()
            model.refresh()
            advanceUntilIdle()
            assertEquals(FollowListRequest.REFRESH, state.failedRequest)
            assertEquals(listOf(alice), state.profiles)
            assertEquals("old", state.cursor)
            model.retry()
            advanceUntilIdle()
            assertEquals(listOf(sky), state.profiles)
            assertNull(state.cursor)
            coVerify(exactly = 3) { repository.getKnownFollowers(actor, null) }
        }

    @Test
    fun stalePageCannotReplaceARefreshEvenWhenCancellationIsIgnored() =
        runTest {
            val delayed = CompletableDeferred<Unit>()
            coEvery { repository.getFollowers(actor, null) } returnsMany listOf(page(alice, cursor = "old"), page(sky))
            coEvery { repository.getFollowers(actor, "old") } coAnswers {
                withContext(NonCancellable) { delayed.await() }
                page(alice)
            }
            observe(FollowListKind.FOLLOWERS)
            model.loadMore()
            runCurrent()
            assertEquals(FollowListRequest.MORE, state.request)
            model.refresh()
            runCurrent()
            delayed.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf(sky), state.profiles)
            assertNull(state.failedRequest)
        }

    @Test
    fun sparsePageWaitsForAnActionAndCursorCyclesTerminate() =
        runTest {
            coEvery { repository.getFollowers(actor, null) } returns page(cursor = "a")
            coEvery { repository.getFollowers(actor, "a") } returns page(alice, cursor = "b")
            coEvery { repository.getFollowers(actor, "b") } returns page(sky, cursor = "a")
            observe(FollowListKind.FOLLOWERS)
            assertTrue(state.manualPaging)
            model.loadMore()
            advanceUntilIdle()
            assertFalse(state.manualPaging)
            model.loadMore()
            advanceUntilIdle()
            assertNull(state.cursor)
            assertEquals(listOf(alice, sky), state.profiles)
        }
}

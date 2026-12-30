package blue.catbird.feature.settings

import blue.catbird.data.repository.ActivitySubscriptionRepository
import blue.catbird.data.repository.AllowSubscriptions
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileSummary
import blue.catbird.petrel.auth.gateway.GatewayException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityNotificationSettingsViewModelTest {
    private val activityRepo = mockk<ActivitySubscriptionRepository>(relaxed = true)
    private val prefsRepo = mockk<NotificationPrefsRepository>(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { prefsRepo.preferences } returns MutableStateFlow(emptyMap())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleProfile(
        did: String,
        post: Boolean = true,
        reply: Boolean = false,
    ) = ProfileSummary(
        did = did,
        handle = "$did.bsky.social",
        displayName = "User $did",
        avatarUrl = null,
        description = null,
        activitySubscription = ActivitySubscription(post = post, reply = reply),
    )

    @Test
    fun `loadInitial populates subscriptions and declaration`() =
        runTest {
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.MUTUALS)
            coEvery { activityRepo.listSubscriptions(any(), any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1"), sampleProfile("did:plc:2")) to null)

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            val state = vm.uiState.value
            assertFalse(state.isLoading)
            assertEquals(2, state.subscriptions.size)
            assertEquals(AllowSubscriptions.MUTUALS, state.declaration)
            assertNull(state.loadError)
        }

    @Test
    fun `unsubscribing removes profile from subscriptions list`() =
        runTest {
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(any(), any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1"), sampleProfile("did:plc:2")) to null)
            coEvery { activityRepo.setSubscription("did:plc:1", any()) } returns
                Result.success(ActivitySubscription(post = false, reply = false))

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.subscriptions.size)

            vm.updateSubscription("did:plc:1", ActivitySubscription(post = false, reply = false))
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.subscriptions.size)
            assertEquals(
                "did:plc:2",
                vm.uiState.value.subscriptions[0]
                    .did,
            )
        }

    @Test
    fun `updateDeclaration updates uiState`() =
        runTest {
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(any(), any()) } returns Result.success(emptyList<ProfileSummary>() to null)
            coEvery { activityRepo.setDeclaration(AllowSubscriptions.NONE) } returns Result.success(Unit)

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            vm.updateDeclaration(AllowSubscriptions.NONE)
            advanceUntilIdle()

            assertEquals(AllowSubscriptions.NONE, vm.uiState.value.declaration)
            coVerify { activityRepo.setDeclaration(AllowSubscriptions.NONE) }
        }

    @Test
    fun `initial load failure sets UiError loadError and recovers on retry`() =
        runTest {
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.failure(UnknownHostException("offline"))

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            val failedState = vm.uiState.value
            assertFalse(failedState.isLoading)
            assertTrue(failedState.subscriptions.isEmpty())
            assertEquals(UiError.Kind.OFFLINE, failedState.loadError?.kind)
            assertTrue(failedState.loadError?.isRetryable == true)

            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1")) to null)
            vm.loadInitial()
            advanceUntilIdle()

            val recoveredState = vm.uiState.value
            assertNull(recoveredState.loadError)
            assertEquals(1, recoveredState.subscriptions.size)
        }

    @Test
    fun `pagination failure keeps loaded rows sets loadMoreError and recovers on retry`() =
        runTest {
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1")) to "cursor-2")
            coEvery { activityRepo.listSubscriptions("cursor-2", any()) } returns
                Result.failure(SocketTimeoutException("timeout"))

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            vm.loadMore()
            advanceUntilIdle()

            val failedState = vm.uiState.value
            assertEquals(1, failedState.subscriptions.size)
            assertFalse(failedState.isLoadingMore)
            assertEquals(UiError.Kind.TIMEOUT, failedState.loadMoreError?.kind)
            assertNull(failedState.loadError)

            coEvery { activityRepo.listSubscriptions("cursor-2", any()) } returns
                Result.success(listOf(sampleProfile("did:plc:2")) to null)
            vm.loadMore()
            advanceUntilIdle()

            val recoveredState = vm.uiState.value
            assertEquals(2, recoveredState.subscriptions.size)
            assertNull(recoveredState.loadMoreError)
            assertFalse(recoveredState.hasMore)
        }

    @Test
    fun `auth error maps to non-retryable UiError Kind AUTH`() =
        runTest {
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.failure(GatewayException.SessionExpired())

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(UiError.Kind.AUTH, state.loadError?.kind)
            assertEquals(false, state.loadError?.isRetryable)
        }

    @Test
    fun `declaration update failure rolls back and sets actionError`() =
        runTest {
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.MUTUALS)
            coEvery { activityRepo.listSubscriptions(any(), any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1")) to null)
            coEvery { activityRepo.setDeclaration(AllowSubscriptions.NONE) } returns
                Result.failure(IllegalStateException("HTTP 500"))

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            vm.updateDeclaration(AllowSubscriptions.NONE)
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(AllowSubscriptions.MUTUALS, state.declaration)
            assertEquals(1, state.subscriptions.size)
            assertNotNull(state.actionError)

            vm.dismissActionError()
            assertNull(vm.uiState.value.actionError)
        }

    @Test
    fun `refresh discards superseded loadMore success that resumes after refresh`() =
        runTest {
            val stalePageDeferred =
                CompletableDeferred<Result<Pair<List<ProfileSummary>, String?>>>()
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1")) to "cursor-old-2")
            coEvery { activityRepo.listSubscriptions("cursor-old-2", any()) } coAnswers {
                withContext(NonCancellable) { stalePageDeferred.await() }
            }

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            vm.loadMore()
            runCurrent()
            assertTrue(vm.uiState.value.isLoadingMore)

            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:fresh")) to "cursor-fresh-2")
            vm.refresh()
            runCurrent()

            val refreshedState = vm.uiState.value
            assertFalse(refreshedState.isRefreshing)
            assertFalse(refreshedState.isLoadingMore)
            assertEquals(listOf("did:plc:fresh"), refreshedState.subscriptions.map { it.did })
            assertEquals("cursor-fresh-2", refreshedState.cursor)
            assertTrue(refreshedState.hasMore)
            assertNull(refreshedState.loadError)
            assertNull(refreshedState.loadMoreError)

            stalePageDeferred.complete(
                Result.success(listOf(sampleProfile("did:plc:stale")) to "cursor-stale-3"),
            )
            advanceUntilIdle()

            val finalState = vm.uiState.value
            assertEquals(listOf("did:plc:fresh"), finalState.subscriptions.map { it.did })
            assertEquals("cursor-fresh-2", finalState.cursor)
            assertTrue(finalState.hasMore)
            assertFalse(finalState.isLoadingMore)
            assertNull(finalState.loadError)
            assertNull(finalState.loadMoreError)
        }

    @Test
    fun `refresh discards superseded loadMore error that resumes after refresh`() =
        runTest {
            val stalePageDeferred =
                CompletableDeferred<Result<Pair<List<ProfileSummary>, String?>>>()
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1")) to "cursor-old-2")
            coEvery { activityRepo.listSubscriptions("cursor-old-2", any()) } coAnswers {
                withContext(NonCancellable) { stalePageDeferred.await() }
            }

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            vm.loadMore()
            runCurrent()
            assertTrue(vm.uiState.value.isLoadingMore)

            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:fresh")) to "cursor-fresh-2")
            vm.refresh()
            runCurrent()

            stalePageDeferred.complete(
                Result.failure(SocketTimeoutException("stale page timeout")),
            )
            advanceUntilIdle()

            val finalState = vm.uiState.value
            assertEquals(listOf("did:plc:fresh"), finalState.subscriptions.map { it.did })
            assertEquals("cursor-fresh-2", finalState.cursor)
            assertTrue(finalState.hasMore)
            assertFalse(finalState.isLoadingMore)
            assertNull(finalState.loadError)
            assertNull(finalState.loadMoreError)
        }

    @Test
    fun `refresh discards loadMore failure when cancellation returns a Result`() =
        runTest {
            val pageDeferred =
                CompletableDeferred<Pair<List<ProfileSummary>, String?>>()
            coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.FOLLOWERS)
            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:1")) to "cursor-old-2")
            coEvery { activityRepo.listSubscriptions("cursor-old-2", any()) } coAnswers {
                runCatching { pageDeferred.await() }
            }

            val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
            advanceUntilIdle()

            vm.loadMore()
            runCurrent()
            assertTrue(vm.uiState.value.isLoadingMore)

            coEvery { activityRepo.listSubscriptions(null, any()) } returns
                Result.success(listOf(sampleProfile("did:plc:fresh")) to "cursor-fresh-2")
            vm.refresh()
            advanceUntilIdle()

            val finalState = vm.uiState.value
            assertEquals(listOf("did:plc:fresh"), finalState.subscriptions.map { it.did })
            assertEquals("cursor-fresh-2", finalState.cursor)
            assertTrue(finalState.hasMore)
            assertFalse(finalState.isRefreshing)
            assertFalse(finalState.isLoadingMore)
            assertNull(finalState.loadError)
            assertNull(finalState.loadMoreError)
        }
}

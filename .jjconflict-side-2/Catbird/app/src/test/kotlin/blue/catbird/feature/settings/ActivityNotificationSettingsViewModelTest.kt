package blue.catbird.feature.settings

import blue.catbird.data.repository.ActivitySubscriptionRepository
import blue.catbird.data.repository.AllowSubscriptions
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileSummary
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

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

    private fun sampleProfile(did: String, post: Boolean = true, reply: Boolean = false) =
        ProfileSummary(
            did = did,
            handle = "$did.bsky.social",
            displayName = "User $did",
            avatarUrl = null,
            description = null,
            activitySubscription = ActivitySubscription(post = post, reply = reply),
        )

    @Test
    fun `loadInitial populates subscriptions and declaration`() = runTest {
        coEvery { activityRepo.getDeclaration() } returns Result.success(AllowSubscriptions.MUTUALS)
        coEvery { activityRepo.listSubscriptions(any(), any()) } returns
            Result.success(listOf(sampleProfile("did:plc:1"), sampleProfile("did:plc:2")) to null)

        val vm = ActivityNotificationSettingsViewModel(activityRepo, prefsRepo)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(2, state.subscriptions.size)
        assertEquals(AllowSubscriptions.MUTUALS, state.declaration)
    }

    @Test
    fun `unsubscribing removes profile from subscriptions list`() = runTest {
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
        assertEquals("did:plc:2", vm.uiState.value.subscriptions[0].did)
    }

    @Test
    fun `updateDeclaration updates uiState`() = runTest {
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
}

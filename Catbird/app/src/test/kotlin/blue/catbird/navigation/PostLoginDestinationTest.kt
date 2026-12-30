package blue.catbird.navigation

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.FollowProgressGuideRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.ProfileDetailed
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PostLoginDestinationTest {
    private fun profile(
        did: String,
        followsCount: Int,
    ): ProfileDetailed =
        ProfileDetailed(
            did = did,
            handle = "user.bsky.social",
            displayName = "User",
            avatarUrl = null,
            bannerUrl = null,
            description = null,
            followersCount = 10,
            followsCount = followsCount,
            postsCount = 5,
        )

    @Test
    fun establishedAccountSkipsOnboardingAndLandsOnHome() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepo = SettingsRepository(context)
            val did = "did:plc:established-secondary"
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns MutableStateFlow(did)
            val followProgressRepo = FollowProgressGuideRepository(settingsRepo, accountManager)
            val profileRepo = mockk<ProfileRepository>()
            coEvery { profileRepo.getProfile(did) } returns Result.success(profile(did, followsCount = 25))

            val destination =
                resolvePostLoginDestination(
                    activeDid = did,
                    settingsRepo = settingsRepo,
                    followProgressGuideRepository = followProgressRepo,
                    profileRepository = profileRepo,
                )

            assertEquals(Routes.HOME, destination)
            assertTrue(settingsRepo.isOnboardingCompleted(did))
            assertTrue(followProgressRepo.currentState(did).isHydrated)
            assertFalse(followProgressRepo.currentState(did).isVisible)
        }

    @Test
    fun newAccountWithFewFollowsRoutesToOnboardingAndHydratesCount() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepo = SettingsRepository(context)
            val did = "did:plc:new-secondary"
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns MutableStateFlow(did)
            val followProgressRepo = FollowProgressGuideRepository(settingsRepo, accountManager)
            val profileRepo = mockk<ProfileRepository>()
            coEvery { profileRepo.getProfile(did) } returns Result.success(profile(did, followsCount = 3))

            val destination =
                resolvePostLoginDestination(
                    activeDid = did,
                    settingsRepo = settingsRepo,
                    followProgressGuideRepository = followProgressRepo,
                    profileRepository = profileRepo,
                )

            assertEquals(Routes.ONBOARDING, destination)
            assertFalse(settingsRepo.isOnboardingCompleted(did))
            val state = followProgressRepo.currentState(did)
            assertEquals(3, state.followCount)
            assertTrue(state.isHydrated)
            assertTrue(state.isVisible)
        }

    @Test
    fun alreadyCompletedOnboardingSkipsNetworkFetch() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepo = SettingsRepository(context)
            val did = "did:plc:already-onboarded"
            settingsRepo.setOnboardingCompleted(did, true)
            val profileRepo = mockk<ProfileRepository>(relaxed = true)

            val destination =
                resolvePostLoginDestination(
                    activeDid = did,
                    settingsRepo = settingsRepo,
                    followProgressGuideRepository = null,
                    profileRepository = profileRepo,
                )

            assertEquals(Routes.HOME, destination)
            coVerify(exactly = 0) { profileRepo.getProfile(any()) }
        }

    @Test
    fun mismatchedProfileDidDoesNotHydrateOrCompleteOnboarding() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepo = SettingsRepository(context)
            val aliceDid = "did:plc:alice-mismatched"
            val bobDid = "did:plc:bob-mismatched"
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns MutableStateFlow(aliceDid)
            val followProgressRepo = FollowProgressGuideRepository(settingsRepo, accountManager)
            val profileRepo = mockk<ProfileRepository>()
            coEvery { profileRepo.getProfile(aliceDid) } returns Result.success(profile(bobDid, followsCount = 25))

            val destination =
                resolvePostLoginDestination(
                    activeDid = aliceDid,
                    settingsRepo = settingsRepo,
                    followProgressGuideRepository = followProgressRepo,
                    profileRepository = profileRepo,
                    currentActiveDid = { aliceDid },
                )

            assertEquals(Routes.ONBOARDING, destination)
            assertFalse(settingsRepo.isOnboardingCompleted(aliceDid))
            assertFalse(settingsRepo.isOnboardingCompleted(bobDid))
            assertFalse(followProgressRepo.currentState(aliceDid).isHydrated)
            assertFalse(followProgressRepo.currentState(bobDid).isHydrated)
        }

    @Test
    fun accountSwitchDuringResolutionIgnoresLateNavigation() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val settingsRepo = SettingsRepository(context)
            val aliceDid = "did:plc:alice-late-nav"
            val bobDid = "did:plc:bob-late-nav"
            var activeDid: String? = aliceDid
            val accountManager = mockk<AccountManager>(relaxed = true)
            every { accountManager.currentDid } returns MutableStateFlow(aliceDid)
            val followProgressRepo = FollowProgressGuideRepository(settingsRepo, accountManager)
            val profileDeferred = CompletableDeferred<Result<ProfileDetailed>>()
            val profileRepo = mockk<ProfileRepository>()
            coEvery { profileRepo.getProfile(aliceDid) } coAnswers { profileDeferred.await() }

            val resolutionJob =
                async {
                    resolvePostLoginDestination(
                        activeDid = aliceDid,
                        settingsRepo = settingsRepo,
                        followProgressGuideRepository = followProgressRepo,
                        profileRepository = profileRepo,
                        currentActiveDid = { activeDid },
                    )
                }
            runCurrent()

            activeDid = bobDid
            profileDeferred.complete(Result.success(profile(aliceDid, followsCount = 25)))

            val destination = resolutionJob.await()
            assertNull(destination)
            assertFalse(settingsRepo.isOnboardingCompleted(bobDid))
            assertFalse(followProgressRepo.currentState(bobDid).isHydrated)
        }
}

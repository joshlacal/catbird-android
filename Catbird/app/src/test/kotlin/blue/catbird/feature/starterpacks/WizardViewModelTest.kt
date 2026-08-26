package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.StarterPackFeed
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WizardViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val starterPackRepository: StarterPackRepository = mockk(relaxed = true)
    private val searchRepository: SearchRepository = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)

    private fun member(did: String) = ListMember(
        did = did,
        handle = "$did.bsky.social",
        displayName = "User $did",
        avatarUrl = null,
        itemUri = "",
    )

    private fun feed(uri: String) = StarterPackFeed(
        uri = uri,
        displayName = "Feed $uri",
        avatarUrl = null,
        creatorHandle = "creator.bsky.social",
        likeCount = 10,
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:me",
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "me@example.com",
            handle = "me.bsky.social"
        )
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(Exception("no profile"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `addProfile enforces 150 cap with toast`() = runTest {
        val vm = WizardViewModel(
            starterPackRepository = starterPackRepository,
            searchRepository = searchRepository,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            savedStateHandle = SavedStateHandle()
        )
        advanceUntilIdle()

        // Clear default profiles
        repeat(150) {
            vm.addProfile(member("did:plc:p$it"))
        }

        vm.addProfile(member("did:plc:overflow"))
        assertEquals(150, vm.state.value.profiles.size)
        assertEquals("You may only add up to 150 profiles", vm.state.value.limitToast)
    }

    @Test
    fun `addFeed enforces 3 cap with toast`() = runTest {
        val vm = WizardViewModel(
            starterPackRepository = starterPackRepository,
            searchRepository = searchRepository,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            savedStateHandle = SavedStateHandle()
        )
        advanceUntilIdle()

        vm.addFeed(feed("at://feed/1"))
        vm.addFeed(feed("at://feed/2"))
        vm.addFeed(feed("at://feed/3"))
        vm.addFeed(feed("at://feed/overflow"))

        assertEquals(3, vm.state.value.feeds.size)
        assertEquals("You may only add up to 3 feeds", vm.state.value.limitToast)
    }
}

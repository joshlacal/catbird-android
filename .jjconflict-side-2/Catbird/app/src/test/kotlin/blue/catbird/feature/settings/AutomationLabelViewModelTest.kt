package blue.catbird.feature.settings

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SelfProfileRecord
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import io.mockk.coEvery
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationLabelViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { accountManager.currentDid } returns MutableStateFlow("did:plc:alice")
        coEvery { profileRepository.getProfile("did:plc:alice") } returns Result.success(
            ProfileDetailed(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                displayName = "Alice",
                avatarUrl = null,
                bannerUrl = null,
                description = null,
                followersCount = 10,
                followsCount = 5,
                postsCount = 20,
                indexedAt = null,
                createdAt = null,
                labels = emptyList(),
                viewer = ProfileViewerState.EMPTY,
            )
        )
        coEvery { profileRepository.getSelfProfileRecord() } returns Result.success(
            SelfProfileRecord(cid = "cid-1", record = null)
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `toggleBotLabel failure rolls back switch`() = runTest {
        coEvery { profileRepository.setSelfLabel("did:plc:alice", "bot", true) } returns Result.failure(IOException("Network error"))

        val vm = AutomationLabelViewModel(profileRepository, accountManager)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isBotLabeled)

        vm.toggleBotLabel()
        assertTrue(vm.uiState.value.isBotLabeled) // optimistic

        advanceUntilIdle()
        assertFalse(vm.uiState.value.isBotLabeled) // rolled back
        assertNotNull(vm.uiState.value.error)
    }

    @Test
    fun `toggleBotLabel success sets isBotLabeled`() = runTest {
        coEvery { profileRepository.setSelfLabel("did:plc:alice", "bot", true) } returns Result.success(Unit)

        val vm = AutomationLabelViewModel(profileRepository, accountManager)
        advanceUntilIdle()

        vm.toggleBotLabel()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isBotLabeled)
        assertFalse(vm.uiState.value.isPending)
    }
}

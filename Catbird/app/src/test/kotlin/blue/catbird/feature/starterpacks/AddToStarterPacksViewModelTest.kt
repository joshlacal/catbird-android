package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.StarterPack
import blue.catbird.domain.model.StarterPackWithMembership
import io.mockk.coEvery
import io.mockk.coVerify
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AddToStarterPacksViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val starterPackRepository: StarterPackRepository = mockk(relaxed = true)
    private val listRepository: ListRepository = mockk(relaxed = true)

    private val targetDid = "did:plc:target"
    private val packUri = "at://did:plc:me/app.bsky.graph.starterpack/1"
    private val listUri = "at://did:plc:me/app.bsky.graph.list/1"

    private fun samplePack() =
        StarterPack(
            uri = packUri,
            cid = "bafy1",
            name = "My Pack",
            description = "Test",
            descriptionFacets = null,
            creator = ListCreator("did:plc:me", "me.bsky.social", "Me", null),
            listUri = listUri,
            listItemCount = 0,
            feeds = emptyList(),
            joinedAllTimeCount = 0,
            sampleMembers = emptyList(),
            createdAt = "2026-01-01T00:00:00Z",
            indexedAt = "2026-01-01T00:00:00Z",
        )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `toggle adds membership optimistically and reverts on failure`() =
        runTest {
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, null) } returns
                Result.success(
                    listOf(StarterPackWithMembership(samplePack(), membershipItemUri = null)) to null,
                )
            coEvery { listRepository.addMember(listUri, targetDid) } returns Result.failure(IOException("offline"))

            val vm =
                AddToStarterPacksViewModel(
                    starterPackRepository = starterPackRepository,
                    listRepository = listRepository,
                    savedStateHandle = SavedStateHandle(mapOf("targetDid" to targetDid)),
                )
            advanceUntilIdle()

            assertFalse(
                vm.uiState.value.rows[0]
                    .isMember,
            )

            vm.toggle(samplePack())
            assertTrue(
                vm.uiState.value.rows[0]
                    .isMember,
            ) // Optimistic

            advanceUntilIdle()
            assertFalse(
                vm.uiState.value.rows[0]
                    .isMember,
            ) // Reverted
            assertNotNull(vm.uiState.value.error)
        }

    private fun newVm() =
        AddToStarterPacksViewModel(
            starterPackRepository = starterPackRepository,
            listRepository = listRepository,
            savedStateHandle = SavedStateHandle(mapOf("targetDid" to targetDid)),
        )

    @Test
    fun `toggle removes membership and restores row and item uri on failure`() =
        runTest {
            val itemUri = "at://did:plc:me/app.bsky.graph.listitem/9"
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, null) } returns
                Result.success(
                    listOf(StarterPackWithMembership(samplePack(), membershipItemUri = itemUri)) to null,
                )
            coEvery { listRepository.removeMember(itemUri) } returns Result.failure(IOException("offline"))

            val vm = newVm()
            advanceUntilIdle()
            vm.toggle(samplePack())
            assertFalse(
                vm.uiState.value.rows[0]
                    .isMember,
            ) // Optimistic
            advanceUntilIdle()

            assertTrue(
                vm.uiState.value.rows[0]
                    .isMember,
            )
            assertEquals(
                itemUri,
                vm.uiState.value.rows[0]
                    .membershipItemUri,
            )
            assertEquals("Failed to update starter pack", vm.uiState.value.error)
        }

    @Test
    fun `toggle ignores a pack without a backing list`() =
        runTest {
            val noList = samplePack().copy(listUri = null)
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, null) } returns
                Result.success(
                    listOf(StarterPackWithMembership(noList, membershipItemUri = null)) to null,
                )

            val vm = newVm()
            advanceUntilIdle()
            vm.toggle(noList)
            advanceUntilIdle()

            assertFalse(
                vm.uiState.value.rows[0]
                    .isMember,
            )
            coVerify(exactly = 0) { listRepository.addMember(any(), any()) }
        }

    @Test
    fun `load failure surfaces the error and stops loading`() =
        runTest {
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, null) } returns
                Result.failure(IOException("boom"))

            val vm = newVm()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoading)
            assertEquals("We couldn't complete this request. Please try again.", vm.uiState.value.error)
            assertTrue(
                vm.uiState.value.rows
                    .isEmpty(),
            )
        }
}

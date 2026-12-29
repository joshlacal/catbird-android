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
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertNull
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

    private fun samplePack(
        id: Int = 1,
        uri: String = if (id == 1) packUri else "at://did:plc:me/app.bsky.graph.starterpack/$id",
        backingListUri: String? = if (id == 1) listUri else "at://did:plc:me/app.bsky.graph.list/$id",
        name: String = if (id == 1) "My Pack" else "Pack $id",
    ) = StarterPack(
        uri = uri,
        cid = "bafy$id",
        name = name,
        description = "Test",
        descriptionFacets = null,
        creator = ListCreator("did:plc:me", "me.bsky.social", "Me", null),
        listUri = backingListUri,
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

    @Test
    fun `loadMore forwards cursor, appends packs, and allows toggling page-2 rows`() =
        runTest {
            val pack1 = samplePack(id = 1)
            val pack2 = samplePack(id = 2)
            val itemUri2 = "at://did:plc:me/app.bsky.graph.listitem/22"
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, null) } returns
                Result.success(listOf(StarterPackWithMembership(pack1, null)) to "sp-cursor-2")
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, "sp-cursor-2") } returns
                Result.success(listOf(StarterPackWithMembership(pack2, null)) to null)
            coEvery { listRepository.addMember(pack2.listUri!!, targetDid) } returns Result.success(itemUri2)

            val vm = newVm()
            advanceUntilIdle()
            assertEquals("sp-cursor-2", vm.uiState.value.cursor)
            assertTrue(vm.uiState.value.hasMore)

            vm.loadMore()
            advanceUntilIdle()

            assertEquals(
                listOf(pack1.uri, pack2.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertNull(vm.uiState.value.cursor)
            assertFalse(vm.uiState.value.hasMore)

            vm.toggle(pack2)
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.rows[1]
                    .isMember,
            )
            assertEquals(
                itemUri2,
                vm.uiState.value.rows[1]
                    .membershipItemUri,
            )
        }

    @Test
    fun `loadMore failure preserves rows and cursor, and loadPacks cancels in-flight pagination`() =
        runTest {
            val page2Gate = CompletableDeferred<Result<Pair<List<StarterPackWithMembership>, String?>>>()
            val pack1 = samplePack(id = 1)
            val pack2 = samplePack(id = 2)
            val refreshedPack = samplePack(id = 9)
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, null) } returnsMany
                listOf(
                    Result.success(listOf(StarterPackWithMembership(pack1, null)) to "sp-cursor-2"),
                    Result.success(listOf(StarterPackWithMembership(refreshedPack, null)) to null),
                )
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, "sp-cursor-2") } returns
                Result.failure(IOException("network error"))

            val vm = newVm()
            advanceUntilIdle()

            vm.loadMore()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoadingMore)
            assertEquals(
                listOf(pack1.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertEquals("sp-cursor-2", vm.uiState.value.cursor)
            assertTrue(vm.uiState.value.hasMore)
            assertNotNull(vm.uiState.value.error)

            // Retry with a suspended response, then cancel via loadPacks()
            coEvery { starterPackRepository.getStarterPacksWithMembership(targetDid, "sp-cursor-2") } coAnswers {
                page2Gate.await()
            }
            vm.loadMore()
            testDispatcher.scheduler.runCurrent()
            assertTrue(vm.uiState.value.isLoadingMore)

            vm.loadPacks()
            page2Gate.complete(Result.success(listOf(StarterPackWithMembership(pack2, null)) to null))
            advanceUntilIdle()

            assertEquals(
                listOf(refreshedPack.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertFalse(vm.uiState.value.isLoading)
            assertFalse(vm.uiState.value.isLoadingMore)
            assertNull(vm.uiState.value.error)
        }
}

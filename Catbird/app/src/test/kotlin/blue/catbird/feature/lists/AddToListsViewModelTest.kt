package blue.catbird.feature.lists

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ListWithMembership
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
class AddToListsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val listRepository: ListRepository = mockk(relaxed = true)

    private val targetDid = "did:plc:target"
    private val listUri = "at://did:plc:me/app.bsky.graph.list/1"

    private fun sampleList(
        id: Int = 1,
        uri: String = if (id == 1) listUri else "at://did:plc:me/app.bsky.graph.list/$id",
        name: String = if (id == 1) "My List" else "List $id",
    ) = AppList(
        uri = uri,
        cid = "bafy$id",
        name = name,
        purpose = ListPurpose.CURATE_LIST,
        description = "Test",
        avatarUrl = null,
        creator = ListCreator("did:plc:me", "me.bsky.social", "Me", null),
        memberCount = 0,
        indexedAt = "2026-01-01T00:00:00Z",
    )

    private fun newVm() =
        AddToListsViewModel(
            listRepository = listRepository,
            savedStateHandle = SavedStateHandle(mapOf("targetDid" to targetDid)),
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
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(
                    listOf(ListWithMembership(sampleList(), membershipItemUri = null)) to null,
                )
            coEvery { listRepository.addMember(any(), targetDid) } returns Result.failure(IOException("offline"))

            val vm =
                AddToListsViewModel(
                    listRepository = listRepository,
                    savedStateHandle = SavedStateHandle(mapOf("targetDid" to targetDid)),
                )
            advanceUntilIdle()

            assertFalse(
                vm.uiState.value.rows[0]
                    .isMember,
            )

            vm.toggle(listUri)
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

    @Test
    fun `successful add then remove tracks the membership item uri`() =
        runTest {
            val itemUri = "at://did:plc:me/app.bsky.graph.listitem/7"
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(
                    listOf(ListWithMembership(sampleList(), membershipItemUri = null)) to "next",
                )
            coEvery { listRepository.addMember(listUri, targetDid) } returns Result.success(itemUri)
            coEvery { listRepository.removeMember(itemUri) } returns Result.success(Unit)

            val vm =
                AddToListsViewModel(
                    listRepository = listRepository,
                    savedStateHandle = SavedStateHandle(mapOf("targetDid" to targetDid)),
                )
            advanceUntilIdle()
            assertTrue(vm.uiState.value.hasMore)

            vm.toggle(listUri)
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

            vm.toggle(listUri)
            advanceUntilIdle()
            assertFalse(
                vm.uiState.value.rows[0]
                    .isMember,
            )
            assertEquals(
                null,
                vm.uiState.value.rows[0]
                    .membershipItemUri,
            )
            assertEquals(null, vm.uiState.value.error)
        }

    @Test
    fun `loadMore fetches subsequent pages with cursor and appends rows`() =
        runTest {
            val list1 = sampleList(id = 1)
            val list2 = sampleList(id = 2)
            val list3 = sampleList(id = 3)
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(listOf(ListWithMembership(list1, null)) to "cursor-2")
            coEvery { listRepository.getListsWithMembership(targetDid, "cursor-2") } returns
                Result.success(
                    listOf(
                        ListWithMembership(list2, "at://did:plc:me/app.bsky.graph.listitem/2"),
                        ListWithMembership(list3, null),
                    ) to null,
                )

            val vm = newVm()
            advanceUntilIdle()
            assertEquals(
                listOf(list1.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertEquals("cursor-2", vm.uiState.value.cursor)
            assertTrue(vm.uiState.value.hasMore)
            assertFalse(vm.uiState.value.isLoadingMore)

            vm.loadMore()
            advanceUntilIdle()

            assertEquals(
                listOf(list1.uri, list2.uri, list3.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertTrue(
                vm.uiState.value.rows[1]
                    .isMember,
            )
            assertNull(vm.uiState.value.cursor)
            assertFalse(vm.uiState.value.hasMore)
            assertFalse(vm.uiState.value.isLoadingMore)
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `loadMore guards against re-entry while loading and when no more pages exist`() =
        runTest {
            val page2Gate = CompletableDeferred<Result<Pair<List<ListWithMembership>, String?>>>()
            val list1 = sampleList(id = 1)
            val list2 = sampleList(id = 2)
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(listOf(ListWithMembership(list1, null)) to "cursor-2")
            coEvery { listRepository.getListsWithMembership(targetDid, "cursor-2") } coAnswers {
                page2Gate.await()
            }

            val vm = newVm()
            // While initial load is in progress, loadMore is a no-op
            vm.loadMore()
            advanceUntilIdle()
            coVerify(exactly = 0) { listRepository.getListsWithMembership(targetDid, "cursor-2") }

            // Start page 2 load and attempt re-entrant calls
            vm.loadMore()
            assertTrue(vm.uiState.value.isLoadingMore)
            vm.loadMore()
            vm.loadMore()
            testDispatcher.scheduler.runCurrent()

            coVerify(exactly = 1) { listRepository.getListsWithMembership(targetDid, "cursor-2") }

            page2Gate.complete(Result.success(listOf(ListWithMembership(list2, null)) to null))
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoadingMore)
            assertFalse(vm.uiState.value.hasMore)

            // Further loadMore calls are ignored once hasMore is false
            vm.loadMore()
            advanceUntilIdle()
            coVerify(exactly = 1) { listRepository.getListsWithMembership(targetDid, "cursor-2") }
        }

    @Test
    fun `loadMore deduplicates rows and preserves concurrent optimistic toggles`() =
        runTest {
            val page2Gate = CompletableDeferred<Result<Pair<List<ListWithMembership>, String?>>>()
            val list1 = sampleList(id = 1)
            val list2 = sampleList(id = 2)
            val itemUri = "at://did:plc:me/app.bsky.graph.listitem/1"
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(listOf(ListWithMembership(list1, null)) to "cursor-2")
            coEvery { listRepository.getListsWithMembership(targetDid, "cursor-2") } coAnswers {
                page2Gate.await()
            }
            coEvery { listRepository.addMember(list1.uri, targetDid) } returns Result.success(itemUri)

            val vm = newVm()
            advanceUntilIdle()

            // Begin loading page 2
            vm.loadMore()
            testDispatcher.scheduler.runCurrent()

            // Toggle list1 while page 2 is still in flight
            vm.toggle(list1.uri)
            assertTrue(
                vm.uiState.value.rows[0]
                    .isMember,
            )

            // Page 2 returns a stale duplicate of list1 (membershipItemUri = null) plus list2
            page2Gate.complete(
                Result.success(
                    listOf(
                        ListWithMembership(list1, null),
                        ListWithMembership(list2, null),
                    ) to null,
                ),
            )
            advanceUntilIdle()

            assertEquals(
                listOf(list1.uri, list2.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertTrue(
                vm.uiState.value.rows[0]
                    .isMember,
            )
            assertEquals(
                itemUri,
                vm.uiState.value.rows[0]
                    .membershipItemUri,
            )
        }

    @Test
    fun `loadMore failure preserves loaded rows and cursor for retry`() =
        runTest {
            val list1 = sampleList(id = 1)
            val list2 = sampleList(id = 2)
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(listOf(ListWithMembership(list1, null)) to "cursor-2")
            coEvery { listRepository.getListsWithMembership(targetDid, "cursor-2") } returnsMany
                listOf(
                    Result.failure(IOException("offline")),
                    Result.success(listOf(ListWithMembership(list2, null)) to null),
                )

            val vm = newVm()
            advanceUntilIdle()

            vm.loadMore()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoadingMore)
            assertEquals(
                listOf(list1.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertEquals("cursor-2", vm.uiState.value.cursor)
            assertTrue(vm.uiState.value.hasMore)
            assertNotNull(vm.uiState.value.error)

            // Retry succeeds and clears error
            vm.loadMore()
            advanceUntilIdle()

            assertEquals(
                listOf(list1.uri, list2.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertNull(vm.uiState.value.cursor)
            assertFalse(vm.uiState.value.hasMore)
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `loadLists cancels and invalidates an in-flight loadMore`() =
        runTest {
            val page2Gate = CompletableDeferred<Result<Pair<List<ListWithMembership>, String?>>>()
            val list1 = sampleList(id = 1)
            val list2 = sampleList(id = 2)
            val refreshedList = sampleList(id = 10)
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returnsMany
                listOf(
                    Result.success(listOf(ListWithMembership(list1, null)) to "cursor-2"),
                    Result.success(listOf(ListWithMembership(refreshedList, null)) to null),
                )
            coEvery { listRepository.getListsWithMembership(targetDid, "cursor-2") } coAnswers {
                page2Gate.await()
            }

            val vm = newVm()
            advanceUntilIdle()

            vm.loadMore()
            testDispatcher.scheduler.runCurrent()
            assertTrue(vm.uiState.value.isLoadingMore)

            // Reload while page 2 is still in flight
            vm.loadLists()
            assertFalse(vm.uiState.value.isLoadingMore)
            assertTrue(vm.uiState.value.isLoading)

            // Complete stale page 2 after reload was triggered
            page2Gate.complete(Result.success(listOf(ListWithMembership(list2, null)) to "cursor-3"))
            advanceUntilIdle()

            assertEquals(
                listOf(refreshedList.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertNull(vm.uiState.value.cursor)
            assertFalse(vm.uiState.value.hasMore)
            assertFalse(vm.uiState.value.isLoading)
            assertFalse(vm.uiState.value.isLoadingMore)
        }

    @Test
    fun `load auto-advances past empty filtered pages`() =
        runTest {
            val list2 = sampleList(id = 2)
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(emptyList<ListWithMembership>() to "cursor-2")
            coEvery { listRepository.getListsWithMembership(targetDid, "cursor-2") } returns
                Result.success(listOf(ListWithMembership(list2, null)) to "cursor-3")

            val vm = newVm()
            advanceUntilIdle()

            assertEquals(
                listOf(list2.uri),
                vm.uiState.value.rows
                    .map { it.item.uri },
            )
            assertEquals("cursor-3", vm.uiState.value.cursor)
            assertTrue(vm.uiState.value.hasMore)
            assertFalse(vm.uiState.value.isLoading)
        }

    @Test
    fun `load stops on repeated cursor and bounds consecutive empty pages`() =
        runTest {
            // Repeated identical cursor terminates immediately with hasMore = false
            coEvery { listRepository.getListsWithMembership(targetDid, null) } returns
                Result.success(emptyList<ListWithMembership>() to "stuck")
            coEvery { listRepository.getListsWithMembership(targetDid, "stuck") } returns
                Result.success(emptyList<ListWithMembership>() to "stuck")

            val vm = newVm()
            advanceUntilIdle()

            assertTrue(
                vm.uiState.value.rows
                    .isEmpty(),
            )
            assertNull(vm.uiState.value.cursor)
            assertFalse(vm.uiState.value.hasMore)
            coVerify(exactly = 1) { listRepository.getListsWithMembership(targetDid, "stuck") }

            // Distinct empty pages stop after bounded page limit
            var page = 0
            coEvery { listRepository.getListsWithMembership(targetDid, any()) } answers {
                page++
                Result.success(emptyList<ListWithMembership>() to "c-$page")
            }

            vm.loadLists()
            advanceUntilIdle()

            assertEquals(5, page)
            assertFalse(vm.uiState.value.isLoading)
        }
}

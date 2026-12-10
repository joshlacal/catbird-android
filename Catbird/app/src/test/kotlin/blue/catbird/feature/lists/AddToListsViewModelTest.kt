package blue.catbird.feature.lists

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ListWithMembership
import io.mockk.coEvery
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
class AddToListsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val listRepository: ListRepository = mockk(relaxed = true)

    private val targetDid = "did:plc:target"
    private val listUri = "at://did:plc:me/app.bsky.graph.list/1"

    private fun sampleList() =
        AppList(
            uri = listUri,
            cid = "bafy1",
            name = "My List",
            purpose = ListPurpose.CURATE_LIST,
            description = "Test",
            avatarUrl = null,
            creator = ListCreator("did:plc:me", "me.bsky.social", "Me", null),
            memberCount = 0,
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
}

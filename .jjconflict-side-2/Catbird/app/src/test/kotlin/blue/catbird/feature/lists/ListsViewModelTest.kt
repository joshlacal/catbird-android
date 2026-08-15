package blue.catbird.feature.lists

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ListsPage
import io.mockk.coEvery
import io.mockk.coVerify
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val listRepository: ListRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private lateinit var viewModel: ListsViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:testuser",
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "test@example.com",
            handle = "testuser"
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `load lists populates success state with correct groupings`() = runTest {
        val lists = listOf(
            makeList("1", "Curate A", ListPurpose.CURATE_LIST),
            makeList("2", "Mod A", ListPurpose.MOD_LIST),
            makeList("3", "Ref A", ListPurpose.REFERENCE_LIST)
        )
        coEvery { listRepository.getUserLists("did:plc:testuser", null) } returns Result.success(
            ListsPage(lists = lists, cursor = null, hasMore = false)
        )

        viewModel = ListsViewModel(listRepository, sessionManager)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is ListsUiState.Success)
        val success = state as ListsUiState.Success
        assertEquals(1, success.curateLists.size)
        assertEquals("Curate A", success.curateLists[0].name)
        assertEquals(1, success.modLists.size)
        assertEquals("Mod A", success.modLists[0].name)
        assertEquals(1, success.referenceLists.size)
        assertEquals("Ref A", success.referenceLists[0].name)
    }

    @Test
    fun `createList delegates to repository and refreshes`() = runTest {
        val initialLists = listOf(makeList("1", "Curate A", ListPurpose.CURATE_LIST))
        val updatedLists = listOf(
            makeList("1", "Curate A", ListPurpose.CURATE_LIST),
            makeList("2", "Curate B", ListPurpose.CURATE_LIST)
        )

        coEvery { listRepository.getUserLists("did:plc:testuser", null) } returnsMany listOf(
            Result.success(ListsPage(lists = initialLists, cursor = null, hasMore = false)),
            Result.success(ListsPage(lists = updatedLists, cursor = null, hasMore = false))
        )
        coEvery { listRepository.createList("Curate B", ListPurpose.CURATE_LIST, "Desc", null) } returns Result.success("uri")

        viewModel = ListsViewModel(listRepository, sessionManager)
        advanceUntilIdle()

        viewModel.createList("Curate B", ListPurpose.CURATE_LIST, "Desc")
        advanceUntilIdle()

        coVerify { listRepository.createList("Curate B", ListPurpose.CURATE_LIST, "Desc", null) }
        val state = viewModel.uiState.value
        assertTrue(state is ListsUiState.Success)
        val success = state as ListsUiState.Success
        assertEquals(2, success.curateLists.size)
    }

    @Test
    fun `deleteList removes optimistically and reverts on failure`() = runTest {
        val list1 = makeList("1", "Curate A", ListPurpose.CURATE_LIST)
        val list2 = makeList("2", "Curate B", ListPurpose.CURATE_LIST)
        val initialLists = listOf(list1, list2)

        coEvery { listRepository.getUserLists("did:plc:testuser", null) } returns Result.success(
            ListsPage(lists = initialLists, cursor = null, hasMore = false)
        )
        coEvery { listRepository.deleteList(list2.uri) } returns Result.failure(Exception("Delete failed"))

        viewModel = ListsViewModel(listRepository, sessionManager)
        advanceUntilIdle()

        // Verify loaded state contains both lists
        var state = viewModel.uiState.value as ListsUiState.Success
        assertEquals(2, state.curateLists.size)

        // Trigger delete which should optimistically remove list2
        viewModel.deleteList(list2.uri)
        
        // Optimistic state: list2 removed immediately before repository response
        state = viewModel.uiState.value as ListsUiState.Success
        assertEquals(1, state.curateLists.size)
        assertEquals("Curate A", state.curateLists[0].name)

        // Let the coroutine complete which will fail and revert
        advanceUntilIdle()

        // Reverted state: list2 is back
        state = viewModel.uiState.value as ListsUiState.Success
        assertEquals(2, state.curateLists.size)
    }

    private fun makeList(rkey: String, name: String, purpose: ListPurpose): AppList =
        AppList(
            uri = "at://did:plc:testuser/app.bsky.graph.list/$rkey",
            cid = "bafyrei$rkey",
            name = name,
            purpose = purpose,
            description = null,
            avatarUrl = null,
            creator = ListCreator(
                did = "did:plc:testuser",
                handle = "testuser.bsky.social",
                displayName = "Test",
                avatarUrl = null,
            ),
            memberCount = 0,
            indexedAt = "2024-01-01T00:00:00Z",
        )
}

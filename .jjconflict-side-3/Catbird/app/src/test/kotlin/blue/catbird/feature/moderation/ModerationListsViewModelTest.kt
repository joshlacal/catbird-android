package blue.catbird.feature.moderation

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ListSubscriptionRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModerationListsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val listRepository: ListRepository = mockk(relaxed = true)
    private val listSubscriptionRepository: ListSubscriptionRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private lateinit var viewModel: ModerationListsViewModel

    private fun sampleList(uri: String, name: String, purpose: ListPurpose) = AppList(
        uri = uri,
        cid = "bafy1",
        name = name,
        purpose = purpose,
        description = "Test list",
        avatarUrl = null,
        creator = ListCreator("did:plc:me", "me.bsky.social", "Me", null),
        memberCount = 5,
        indexedAt = "2026-01-01T00:00:00Z"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:me",
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "me@example.com",
            handle = "me.bsky.social"
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `emits both own and subscribed modlists and dedupes overlapping lists`() = runTest {
        val ownList = sampleList("at://did:plc:me/app.bsky.graph.list/1", "My Mod List", ListPurpose.MOD_LIST)
        val subscribedList1 = sampleList("at://did:plc:other/app.bsky.graph.list/2", "Other Mod List", ListPurpose.MOD_LIST)
        val duplicateList = sampleList("at://did:plc:me/app.bsky.graph.list/1", "My Mod List", ListPurpose.MOD_LIST)

        coEvery { listRepository.getAllUserLists("did:plc:me") } returns Result.success(listOf(ownList))
        coEvery { listSubscriptionRepository.getSubscribedModLists() } returns Result.success(listOf(duplicateList, subscribedList1))

        viewModel = ModerationListsViewModel(listRepository, listSubscriptionRepository, sessionManager)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is ModerationListsUiState.Success)
        val success = state as ModerationListsUiState.Success
        assertEquals(1, success.ownModLists.size)
        assertEquals("My Mod List", success.ownModLists[0].name)
        assertEquals(1, success.subscribedModLists.size)
        assertEquals("Other Mod List", success.subscribedModLists[0].name)
    }
}

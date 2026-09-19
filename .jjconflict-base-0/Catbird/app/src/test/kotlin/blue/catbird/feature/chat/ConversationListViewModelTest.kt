package blue.catbird.feature.chat

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.UnifiedChatRepository
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.domain.model.UnreadCounts
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSSyncEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
class ConversationListViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val unifiedChatRepository = mockk<UnifiedChatRepository>(relaxed = true)
    private val blueskyConversationRepository = mockk<BlueskyConversationRepository>(relaxed = true)
    private val conversationDao = mockk<ConversationDao>(relaxed = true)
    private val messageDao = mockk<MessageDao>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val unreadCountsHolder = mockk<UnreadCountsHolder>(relaxed = true)
    private val chatEventBus = mockk<ChatEventBus>(relaxed = true)
    private val mlsClient = mockk<MLSClient>(relaxed = true)
    private val mlsSyncEngine = mockk<MLSSyncEngine>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns SessionData(did = "did:plc:user", email = null, handle = null)
        every { unreadCountsHolder.counts } returns MutableStateFlow(UnreadCounts(accepted = 0, requests = 0))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): ConversationListViewModel =
        ConversationListViewModel(
            unifiedChatRepository = unifiedChatRepository,
            blueskyConversationRepository = blueskyConversationRepository,
            conversationDao = conversationDao,
            messageDao = messageDao,
            sessionManager = sessionManager,
            unreadCountsHolder = unreadCountsHolder,
            chatEventBus = chatEventBus,
            mlsClient = mlsClient,
            mlsSyncEngine = mlsSyncEngine,
            ioDispatcher = Dispatchers.Unconfined,
            applicationScope = CoroutineScope(Dispatchers.Unconfined),
            directRequests = ordinaryConversationRequests(),
        )

    @Test
    fun `isLoading clears from cache without waiting on FFI sync`() = runTest {
        val cached: List<UnifiedConversation> = listOf(
            UnifiedConversation.Bluesky(
                id = "bsky1",
                title = "Cached Chat",
                lastMessagePreview = "hi",
                lastActivityAt = 1000L,
                unreadCount = 0,
                avatarUrl = null,
                isMuted = false,
                convo = mockk(relaxed = true),
            )
        )
        every { unifiedChatRepository.conversations(any()) } returns flowOf(cached)
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)

        // Simulate a slow FFI sync that never completes. isLoading must NOT
        // wait on it.
        every { mlsClient.isInitialized } returns true
        coEvery { mlsSyncEngine.syncWithServer(any()) } coAnswers { awaitCancellation() }

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse("isLoading should clear once cache emits, before sync finishes", state.isLoading)
        assertEquals(1, state.conversations.size)
        assertEquals("bsky1", state.conversations.first().id)
        // The background sync was still kicked off (mutex-guarded engine path).
        coVerify { mlsSyncEngine.syncWithServer(false) }
    }

    @Test
    fun `refresh uses mutex-guarded sync engine not a raw bridge sync`() = runTest {
        every { unifiedChatRepository.conversations(any()) } returns flowOf(emptyList())
        coEvery { unifiedChatRepository.refreshBluesky(any()) } returns Result.success(Unit)
        every { mlsClient.isInitialized } returns true
        coEvery { mlsSyncEngine.syncWithServer(any()) } returns Unit

        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.refresh()
        advanceUntilIdle()

        coVerify(atLeast = 1) { mlsSyncEngine.syncWithServer(false) }
        assertFalse(viewModel.uiState.value.isRefreshing)
    }
}

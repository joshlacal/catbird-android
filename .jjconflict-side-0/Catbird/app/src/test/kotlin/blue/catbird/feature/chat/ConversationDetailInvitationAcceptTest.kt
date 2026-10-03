package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.mls.CatbirdClientBridge
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.OrchestratorBridgeException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailInvitationAcceptTest {

    private val testDispatcher = StandardTestDispatcher()

    private val messageDao: MessageDao = mockk(relaxed = true)
    private val conversationDao: ConversationDao = mockk(relaxed = true)
    private val memberDao: MemberDao = mockk(relaxed = true)
    private val reactionDao: ReactionDao = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val messageProcessor: MLSMessageProcessor = mockk(relaxed = true)
    private val mlsClient: MLSClient = mockk(relaxed = true)
    private val mlsImageSender: MLSImageSender = mockk(relaxed = true)
    private val mlsImageCache: MLSImageCache = mockk(relaxed = true)
    private val blockCoordinator: MLSBlockCoordinator = mockk(relaxed = true)
    private val moderationRepository: ModerationRepository = mockk(relaxed = true)
    private val clientBridge: CatbirdClientBridge = mockk(relaxed = true)

    private val draftStore = MessageDraftStore()
    private val convoId = "convo-invitation-123"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns mockk(relaxed = true) {
            every { did } returns "did:plc:me"
        }
        every { conversationDao.observeConversation(any()) } returns emptyFlow()
        every { reactionDao.getReactionsForConversation(any()) } returns emptyFlow()
        coEvery { conversationDao.getConversation(any()) } returns null
        coEvery { mlsClient.getClientBridge() } returns clientBridge
        every { messageDao.getRecentMessages(any(), any()) } returns flowOf(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(mapOf("conversationId" to convoId))
    ): ConversationDetailViewModel {
        return ConversationDetailViewModel(
            savedStateHandle = savedStateHandle,
            messageDao = messageDao,
            conversationDao = conversationDao,
            memberDao = memberDao,
            reactionDao = reactionDao,
            sessionManager = sessionManager,
            messageProcessor = messageProcessor,
            mlsClient = mlsClient,
            mlsImageSender = mlsImageSender,
            mlsImageCache = mlsImageCache,
            blockCoordinator = blockCoordinator,
            moderationRepository = moderationRepository,
            ioDispatcher = testDispatcher,
            applicationScope = CoroutineScope(testDispatcher),
            draftStore = draftStore,
        )
    }

    @Test
    fun `checkPendingInvitation sets isPendingInvitation true when pending`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns true

        val vm = createViewModel()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isPendingInvitation)
    }

    @Test
    fun `checkPendingInvitation sets isPendingInvitation false when not pending`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false

        val vm = createViewModel()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isPendingInvitation)
    }

    @Test
    fun `acceptInvitation invokes mlsClient acceptConversation and clears pending state`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns true
        coEvery { mlsClient.acceptConversation(convoId) } returns Unit

        val vm = createViewModel()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isPendingInvitation)

        vm.acceptInvitation()
        advanceUntilIdle()

        coVerify(exactly = 1) { mlsClient.acceptConversation(convoId) }
        assertFalse(vm.uiState.value.isPendingInvitation)
        assertFalse(vm.uiState.value.isAcceptingInvitation)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `acceptInvitation handles error and cleans error message without message= prefix`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns true
        coEvery { mlsClient.acceptConversation(convoId) } throws OrchestratorBridgeException.InvalidInput(
            "message=Failed to commit welcome"
        )

        val vm = createViewModel()
        advanceUntilIdle()

        vm.acceptInvitation()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isAcceptingInvitation)
        assertEquals("Failed to commit welcome", vm.uiState.value.error)
    }

    @Test
    fun `declineInvitation leaves conversation and triggers didLeave`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns true

        val vm = createViewModel()
        advanceUntilIdle()

        vm.declineInvitation()
        advanceUntilIdle()

        coVerify(exactly = 1) { clientBridge.leaveConversation(convoId) }
        assertTrue(vm.uiState.value.didLeave)
    }

    @Test
    fun `sendMessage is blocked when isPendingInvitation is true and retains draft`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns true
        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        vm.sendMessage("My pending draft")
        advanceUntilIdle()

        // messageProcessor.sendMessage must not be called
        coVerify(exactly = 0) { messageProcessor.sendMessage(any(), any(), any()) }

        // UI state shows invitation error and restored draft
        assertEquals("Accept this invitation before sending messages.", vm.uiState.value.error)
        assertEquals("My pending draft", vm.uiState.value.draftRestored)

        // Draft store and SavedStateHandle retain draft
        assertEquals("My pending draft", savedState.get<String>("draft_$convoId"))
        assertEquals("My pending draft", savedState.get<String>("draft_text"))
        assertEquals("My pending draft", draftStore.get(convoId))
    }

    @Test
    fun `sendMessage retains draft when message sending throws exception`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, "Hello world", any()) } throws RuntimeException(
            "Network timeout"
        )

        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        vm.sendMessage("Hello world")
        advanceUntilIdle()

        assertEquals("Network timeout", vm.uiState.value.error)
        assertEquals("Hello world", vm.uiState.value.draftRestored)
        assertEquals("Hello world", savedState.get<String>("draft_$convoId"))
        assertEquals("Hello world", draftStore.get(convoId))
    }

    @Test
    fun `sendMessage failure with invitation rejection flips isPendingInvitation to true and retains draft`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, "Attempted text", any()) } throws OrchestratorBridgeException.InvalidInput(
            "message=Accept this invitation before sending messages."
        )

        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isPendingInvitation)

        vm.sendMessage("Attempted text")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isPendingInvitation)
        assertEquals("Accept this invitation before sending messages.", vm.uiState.value.error)
        assertEquals("Attempted text", vm.uiState.value.draftRestored)
        assertEquals("Attempted text", savedState.get<String>("draft_$convoId"))
        assertEquals("Attempted text", draftStore.get(convoId))
    }

    @Test
    fun `cleanErrorMessage strips message= prefix and handles diverse exceptions`() {
        assertEquals(
            "Accept this invitation before sending messages.",
            ConversationDetailViewModel.cleanErrorMessage("message=Accept this invitation before sending messages.")
        )
        assertEquals(
            "Accept this invitation before sending messages.",
            ConversationDetailViewModel.cleanErrorMessage("message=message=Accept this invitation before sending messages.")
        )
        assertEquals(
            "Storage corrupted",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.Storage("message=Storage corrupted")
            )
        )
        assertEquals(
            "Invalid signature",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.Mls("Invalid signature")
            )
        )
        assertEquals(
            "Conversation paused. Reset to continue.",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.ConversationQuarantined("convo-1", "bad_commit")
            )
        )
        assertEquals(
            "Something broke",
            ConversationDetailViewModel.cleanErrorMessage(
                RuntimeException("message=Something broke")
            )
        )
    }
}

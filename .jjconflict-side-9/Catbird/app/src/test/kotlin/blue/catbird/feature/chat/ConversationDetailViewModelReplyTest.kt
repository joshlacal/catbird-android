package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MLSReplyRef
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailViewModelReplyTest {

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

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { mlsClient.captureAccountOperation("did:plc:test") } returns blue.catbird.mls.testMlsAccountOperation("did:plc:test")
        every { sessionManager.getSession() } returns mockk(relaxed = true) {
            every { did } returns "did:plc:me"
        }
        every { conversationDao.observeConversation(any()) } returns emptyFlow()
        every { reactionDao.getReactionsForConversation(any()) } returns emptyFlow()
        coEvery { conversationDao.getConversation(any()) } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun parentEntity() = MessageEntity(
        messageID = "m1",
        currentUserDID = "did:plc:me",
        conversationID = "convo-1",
        senderDID = "did:plc:other",
        plaintext = "Original message",
        sentAt = Date(),
        epoch = 1L,
        sequenceNumber = 1L,
    )

    private fun createViewModel(requests: blue.catbird.mls.DirectRequestRepository = ordinaryConversationRequests()): ConversationDetailViewModel {
        every { messageDao.getRecentMessages(any(), any()) } returns flowOf(listOf(parentEntity()))
        val savedState = SavedStateHandle(mapOf("conversationId" to "convo-1"))
        return ConversationDetailViewModel(
            savedStateHandle = savedState,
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
            directRequests = requests,
        )
    }

    @Test
    fun `setReplyTarget resolves sender and preview from loaded messages`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.setReplyTarget("m1")

        val target = vm.uiState.value.replyTarget
        assertNotNull(target)
        assertEquals("m1", target!!.messageId)
        assertEquals("Original message", target.textPreview)
    }

    @Test
    fun `clearReplyTarget removes an active reply target`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.setReplyTarget("m1")
        assertNotNull(vm.uiState.value.replyTarget)

        vm.clearReplyTarget()
        assertNull(vm.uiState.value.replyTarget)
    }

    @Test
    fun `sendMessage with an active reply target passes replyTo and clears the target`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.setReplyTarget("m1")
        vm.sendMessage("My reply")
        advanceUntilIdle()

        coVerify(exactly = 1) {
            messageProcessor.sendMessageFor("did:plc:test", "convo-1", "My reply", MLSReplyRef("m1"))
        }
        assertNull(vm.uiState.value.replyTarget)
    }

    @Test
    fun `sendMessage without a reply target passes null replyTo`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.sendMessage("plain message")
        advanceUntilIdle()

        coVerify(exactly = 1) {
            messageProcessor.sendMessageFor("did:plc:test", "convo-1", "plain message", null)
        }
    }
    @Test
    fun `pending preview blocks reply receipts reactions and membership effects`() = runTest {
        val requests = ordinaryConversationRequests()
        val pending = blue.catbird.data.local.db.entity.DirectRequestEntity(
            "did:plc:me", "convo-1", "first-message", "INCOMING_PENDING", "READY",
            "First encrypted message", null, null, false,
            true, true, true, false, false, false, 1, 1, 1)
        val native = blue.catbird.mls.DirectRequestView(null, "convo-1", "first-message",
            blue.catbird.mls.RequestConsent.INCOMING_PENDING, blue.catbird.mls.RequestCrypto.READY,
            blue.catbird.mls.RequestPreview.Ready("First encrypted message", null),
            blue.catbird.mls.RequestCapabilities(true, true, true, false, false, false), 1uL, 1uL)
        every { requests.observe("convo-1") } returns flowOf(pending)
        coEvery { requests.hydrate("did:plc:test") } returns listOf(native)
        coEvery { requests.refresh("convo-1", "did:plc:test") } returns native
        val vm = createViewModel(requests)
        advanceUntilIdle()
        org.junit.Assert.assertFalse(vm.uiState.value.canSend)
        assertEquals("First encrypted message", vm.uiState.value.directRequest?.previewText)
        vm.sendMessage("Forbidden reply")
        vm.markAsRead()
        vm.onComposerTextChanged("Typing")
        vm.toggleReaction("first-message", "👍")
        vm.leaveConversation()
        vm.setReplyTarget("m1")
        advanceUntilIdle()
        coVerify(exactly = 0) { messageProcessor.sendMessageFor(any(), any(), any(), any()) }
        coVerify(exactly = 0) { messageDao.markAllAsRead(any()) }
        io.mockk.verify(exactly = 0) { mlsClient.getClientBridge() }
        assertNull(vm.uiState.value.replyTarget)
        coEvery { requests.accept("convo-1", "did:plc:test") } throws IllegalStateException("Outcome unknown")
        vm.acceptDirectRequest()
        advanceUntilIdle()
        coVerify(exactly = 1) { requests.refresh("convo-1", "did:plc:test") }
        coVerify(exactly = 1) { requests.accept("convo-1", "did:plc:test") }
        org.junit.Assert.assertFalse(vm.uiState.value.canSend)
    }

    @Test
    fun `account switch discards a queued readiness result and clears prior content`() = runTest {
        val requests = ordinaryConversationRequests()
        val owners = kotlinx.coroutines.flow.MutableStateFlow<String?>("did:plc:test")
        val readiness = kotlinx.coroutines.CompletableDeferred<Boolean>()
        every { requests.owner() } answers { requireNotNull(owners.value) }
        every { requests.observeOwner() } returns owners
        coEvery { requests.hydrate(expectedOwner = "did:plc:test") } returns emptyList()
        coEvery { requests.ordinarySendAllowed("convo-1", expectedOwner = "did:plc:test") } coAnswers {
            readiness.await()
        }
        val vm = createViewModel(requests)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.messages.size)
        owners.value = "did:plc:second"
        advanceUntilIdle()
        readiness.complete(true)
        advanceUntilIdle()
        org.junit.Assert.assertFalse(vm.uiState.value.canSend)
        org.junit.Assert.assertFalse(vm.uiState.value.requestPolicyLoaded)
        org.junit.Assert.assertTrue(vm.uiState.value.messages.isEmpty())
        vm.sendMessage("Must stay local")
        vm.markAsRead()
        advanceUntilIdle()
        coVerify(exactly = 0) { messageProcessor.sendMessageFor(any(), any(), any(), any()) }
        coVerify(exactly = 0) { messageDao.markAllAsRead(any()) }
        coVerify(exactly = 0) { requests.hydrate(expectedOwner = "did:plc:second") }
    }

    @Test
    fun `account switch while reaction lookup is suspended cannot select the new runtime or write a reaction`() = runTest {
        val requests = ordinaryConversationRequests()
        val owners = kotlinx.coroutines.flow.MutableStateFlow<String?>("did:plc:test")
        every { requests.owner() } answers { requireNotNull(owners.value) }
        every { requests.observeOwner() } returns owners
        val reactionLookup = kotlinx.coroutines.CompletableDeferred<List<blue.catbird.data.local.db.entity.ReactionEntity>>()
        coEvery { reactionDao.getReactionsForMessageSnapshot("m1") } coAnswers { reactionLookup.await() }
        val oldRuntime = mockk<blue.catbird.mls.OrchestratorBridge>(relaxed = true)
        val operation = blue.catbird.mls.testMlsAccountOperation("did:plc:test", orchestrator = oldRuntime) {
            check(owners.value == "did:plc:test")
        }
        every { mlsClient.captureAccountOperation("did:plc:test") } returns operation
        val vm = createViewModel(requests)
        advanceUntilIdle()
        vm.toggleReaction("m1", "👍")
        advanceUntilIdle()
        owners.value = "did:plc:second"
        advanceUntilIdle()
        reactionLookup.complete(emptyList())
        advanceUntilIdle()
        io.mockk.verify(exactly = 0) { oldRuntime.sendReaction(any(), any(), any(), any()) }
        io.mockk.verify(exactly = 0) { mlsClient.getOrchestrator() }
        coVerify(exactly = 0) { reactionDao.insertReaction(any()) }
        coVerify(exactly = 0) { reactionDao.deleteReaction(any(), any(), any()) }
    }

}

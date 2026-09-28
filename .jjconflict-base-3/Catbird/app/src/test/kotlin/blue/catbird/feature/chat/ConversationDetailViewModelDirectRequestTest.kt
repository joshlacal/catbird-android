package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.mls.DirectRequestRepository
import blue.catbird.mls.DirectRequestView
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.RequestCapabilities
import blue.catbird.mls.RequestConsent
import blue.catbird.mls.RequestCrypto
import blue.catbird.mls.RequestPreview
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDetailViewModelDirectRequestTest {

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

    private fun sampleEntity() = MessageEntity(
        messageID = "m1",
        currentUserDID = "did:plc:me",
        conversationID = "convo-1",
        senderDID = "did:plc:other",
        plaintext = "First message",
        sentAt = Date(),
        epoch = 1L,
        sequenceNumber = 1L,
    )

    private fun createViewModel(requests: DirectRequestRepository): ConversationDetailViewModel {
        every { messageDao.getRecentMessages(any(), any()) } returns flowOf(listOf(sampleEntity()))
        val savedState = SavedStateHandle(mapOf("conversationId" to "convo-1", "requestHint" to true))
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

    private fun requestEntity(canAccept: Boolean) = DirectRequestEntity(
        ownerUserDID = "did:plc:test",
        conversationID = "convo-1",
        firstMessageID = "msg-1",
        consent = "INCOMING_PENDING",
        crypto = "READY",
        previewText = "Encrypted introduction",
        unavailableCode = null,
        invitationJSON = null,
        isOwnIntroduction = false,
        canPreview = true,
        canAccept = canAccept,
        canClose = true,
        canSend = false,
        canEmitReceipts = false,
        canAdminister = false,
        generation = 0,
        stateVersion = 1,
        updatedAtMs = 1000L,
        senderDID = "did:plc:alice",
        senderDeviceID = "device-1",
        receivedAt = "2026-09-26T00:00:00Z",
        epoch = 0,
        sequenceNumber = 1,
    )

    private fun requestView(canAccept: Boolean) = DirectRequestView(
        introduction = null,
        conversationId = "convo-1",
        firstMessageId = "msg-1",
        consent = RequestConsent.INCOMING_PENDING,
        crypto = RequestCrypto.READY,
        preview = RequestPreview.Ready("Encrypted introduction", null),
        capabilities = RequestCapabilities(
            canPreview = true,
            canAccept = canAccept,
            canClose = true,
            canSend = false,
            canEmitReceipts = false,
            canAdminister = false,
        ),
        stateVersion = 1uL,
        generation = 0uL,
    )

    @Test
    fun `direct request accept enabled state tracks repository canAccept capability and triggers accept once`() = runTest {
        val requests = ordinaryConversationRequests()
        val requestFlow = MutableStateFlow<DirectRequestEntity?>(requestEntity(canAccept = false))
        every { requests.observe("convo-1") } returns requestFlow
        coEvery { requests.hydrate("did:plc:test") } returns listOf(requestView(canAccept = false))
        coEvery { requests.refresh("convo-1", "did:plc:test") } returns requestView(canAccept = false)
        coEvery { requests.accept("convo-1", "did:plc:test") } returns requestView(canAccept = false)

        val vm = createViewModel(requests)
        advanceUntilIdle()

        // With canAccept=false, the exposed accept-enabled state must be false
        assertFalse("Exposed accept state must be false when repository capability canAccept is false", vm.uiState.value.canAcceptRequest)

        // Attempting to accept while canAccept is false must not invoke accept on the repository
        vm.acceptDirectRequest()
        advanceUntilIdle()
        coVerify(exactly = 0) { requests.accept(any(), any()) }

        // When the repository emits canAccept=true, the exposed state becomes true
        coEvery { requests.hydrate("did:plc:test") } returns listOf(requestView(canAccept = true))
        coEvery { requests.refresh("convo-1", "did:plc:test") } returns requestView(canAccept = true)
        requestFlow.value = requestEntity(canAccept = true)
        advanceUntilIdle()

        assertTrue("Exposed accept state must become true after repository emits canAccept=true", vm.uiState.value.canAcceptRequest)

        // When actionable, acceptDirectRequest invokes repository accept exactly once
        vm.acceptDirectRequest()
        advanceUntilIdle()
        coVerify(exactly = 1) { requests.accept("convo-1", "did:plc:test") }
    }

    @Test
    fun `accepted request follows native send capability before the Room projection emits`() = runTest {
        val requests = ordinaryConversationRequests()
        val requestFlow = MutableStateFlow<DirectRequestEntity?>(null)
        every { requests.observe("convo-1") } returns requestFlow
        val accepted = requestView(canAccept = false).copy(
            consent = RequestConsent.ACCEPTED,
            capabilities = RequestCapabilities(true, false, true, true, true, true),
        )
        coEvery { requests.hydrate("did:plc:test") } returns listOf(accepted)
        coEvery { requests.refresh("convo-1", "did:plc:test") } returns accepted
        coEvery { requests.ordinarySendAllowed(any(), any()) } returns false

        val vm = createViewModel(requests)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.requestPolicyLoaded)
        assertTrue("Accepted native request allows the composer before Room emits", vm.uiState.value.canSend)
        coVerify(exactly = 0) { requests.ordinarySendAllowed(any(), any()) }

        coEvery { requests.refresh("convo-1", "did:plc:test") } returns accepted.copy(
            capabilities = RequestCapabilities(true, false, true, false, false, false),
        )
        vm.refreshDirectRequest()
        advanceUntilIdle()
        assertFalse("Native denial closes the composer", vm.uiState.value.canSend)
    }
}

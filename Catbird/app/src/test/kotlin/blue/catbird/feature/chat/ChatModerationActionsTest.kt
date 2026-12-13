package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.ReportSubject
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatModerationActionsTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `conversation detail viewmodel blockUser delegates to blockCoordinator`() =
        runTest {
            val blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true)
            val moderationRepository = mockk<ModerationRepository>(relaxed = true)
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val messageProcessor = mockk<MLSMessageProcessor>(relaxed = true)
            val mlsClient = mockk<MLSClient>(relaxed = true)
            val mlsImageSender = mockk<MLSImageSender>(relaxed = true)
            val mlsImageCache = mockk<MLSImageCache>(relaxed = true)

            every { mlsSdkManager.observeConversation(any()) } returns flowOf(null)
            every { mlsSdkManager.observeMessages(any()) } returns flowOf(emptyList())
            every { mlsSdkManager.observeReactions(any()) } returns flowOf(emptyList())
            every { sessionManager.getSession() } returns null

            val viewModel =
                ConversationDetailViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-123")),
                    mlsSdkManager = mlsSdkManager,
                    sessionManager = sessionManager,
                    messageProcessor = messageProcessor,
                    mlsClient = mlsClient,
                    mlsImageSender = mlsImageSender,
                    mlsImageCache = mlsImageCache,
                    blockCoordinator = blockCoordinator,
                    moderationRepository = moderationRepository,
                    ioDispatcher = Dispatchers.Unconfined,
                    applicationScope = CoroutineScope(Dispatchers.Unconfined),
                )

            viewModel.blockUser("did:alice")

            coVerify { blockCoordinator.block("did:alice") }
        }

    @Test
    fun `conversation detail viewmodel reportSpam delegates to moderationRepository`() =
        runTest {
            val blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true)
            val moderationRepository = mockk<ModerationRepository>(relaxed = true)
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val messageProcessor = mockk<MLSMessageProcessor>(relaxed = true)
            val mlsClient = mockk<MLSClient>(relaxed = true)
            val mlsImageSender = mockk<MLSImageSender>(relaxed = true)
            val mlsImageCache = mockk<MLSImageCache>(relaxed = true)

            every { mlsSdkManager.observeConversation(any()) } returns flowOf(null)
            every { mlsSdkManager.observeMessages(any()) } returns flowOf(emptyList())
            every { mlsSdkManager.observeReactions(any()) } returns flowOf(emptyList())
            every { sessionManager.getSession() } returns null

            val viewModel =
                ConversationDetailViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-123")),
                    mlsSdkManager = mlsSdkManager,
                    sessionManager = sessionManager,
                    messageProcessor = messageProcessor,
                    mlsClient = mlsClient,
                    mlsImageSender = mlsImageSender,
                    mlsImageCache = mlsImageCache,
                    blockCoordinator = blockCoordinator,
                    moderationRepository = moderationRepository,
                    ioDispatcher = Dispatchers.Unconfined,
                    applicationScope = CoroutineScope(Dispatchers.Unconfined),
                )

            coEvery { moderationRepository.createReport(any<String>(), any<ReportSubject>(), any(), any()) } returns Result.success(Unit)

            viewModel.reportSpam("did:alice")

            coVerify {
                moderationRepository.createReport(
                    reasonType = "com.atproto.moderation.defs#reasonSpam",
                    subject = ReportSubject.ConvoMessage(convoId = "convo-123", messageId = "", senderDid = "did:alice"),
                    reason = any(),
                    labelerDid = ModerationRepository.CATBIRD_FIRST_PARTY_LABELER_DID,
                )
            }
        }

    @Test
    fun `group detail viewmodel blockMember delegates to blockCoordinator`() =
        runTest {
            val blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true)
            val mlsSdkManager = mockk<MlsSdkManager>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val mlsClient = mockk<MLSClient>(relaxed = true)
            val atProtoClient = mockk<ATProtoClient>(relaxed = true)

            every { mlsSdkManager.observeConversation(any()) } returns flowOf(null)
            every { mlsSdkManager.observeActiveMembers(any()) } returns flowOf(emptyList())
            every { sessionManager.getSession() } returns null

            val viewModel =
                GroupDetailViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-123")),
                    mlsSdkManager = mlsSdkManager,
                    sessionManager = sessionManager,
                    mlsClient = mlsClient,
                    atProtoClient = atProtoClient,
                    blockCoordinator = blockCoordinator,
                    ioDispatcher = Dispatchers.Unconfined,
                    applicationScope = CoroutineScope(Dispatchers.Unconfined),
                )

            viewModel.blockMember("did:bob")

            coVerify { blockCoordinator.block("did:bob") }
        }
}

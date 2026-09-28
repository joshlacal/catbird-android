package blue.catbird.feature.chat

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.ReportSubject
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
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
    fun `conversation detail viewmodel blockUser delegates to blockCoordinator`() = runTest {
        val blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true)
        val moderationRepository = mockk<ModerationRepository>(relaxed = true)
        val conversationDao = mockk<ConversationDao>(relaxed = true)
        val messageDao = mockk<MessageDao>(relaxed = true)
        val memberDao = mockk<MemberDao>(relaxed = true)
        val reactionDao = mockk<ReactionDao>(relaxed = true)
        val sessionManager = mockk<SessionManager>(relaxed = true)
        val messageProcessor = mockk<MLSMessageProcessor>(relaxed = true)
        val mlsClient = mockk<MLSClient>(relaxed = true)
        val mlsImageSender = mockk<MLSImageSender>(relaxed = true)
        val mlsImageCache = mockk<MLSImageCache>(relaxed = true)

        every { conversationDao.observeConversation(any()) } returns flowOf(null)
        every { messageDao.getMessages(any()) } returns flowOf(emptyList())
        every { reactionDao.getReactionsForConversation(any()) } returns flowOf(emptyList())
        every { sessionManager.getSession() } returns null

        val viewModel = ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-123")),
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
            ioDispatcher = Dispatchers.Unconfined,
            applicationScope = CoroutineScope(Dispatchers.Unconfined),
            directRequests = ordinaryConversationRequests()
        )

        viewModel.blockUser("did:alice")

        coVerify { blockCoordinator.block("did:alice") }
    }

    @Test
    fun `conversation detail viewmodel reportSpam delegates to moderationRepository`() = runTest {
        val blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true)
        val moderationRepository = mockk<ModerationRepository>(relaxed = true)
        val conversationDao = mockk<ConversationDao>(relaxed = true)
        val messageDao = mockk<MessageDao>(relaxed = true)
        val memberDao = mockk<MemberDao>(relaxed = true)
        val reactionDao = mockk<ReactionDao>(relaxed = true)
        val sessionManager = mockk<SessionManager>(relaxed = true)
        val messageProcessor = mockk<MLSMessageProcessor>(relaxed = true)
        val mlsClient = mockk<MLSClient>(relaxed = true)
        val mlsImageSender = mockk<MLSImageSender>(relaxed = true)
        val mlsImageCache = mockk<MLSImageCache>(relaxed = true)

        every { conversationDao.observeConversation(any()) } returns flowOf(null)
        every { messageDao.getMessages(any()) } returns flowOf(emptyList())
        every { reactionDao.getReactionsForConversation(any()) } returns flowOf(emptyList())
        every { sessionManager.getSession() } returns null

        val viewModel = ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-123")),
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
            ioDispatcher = Dispatchers.Unconfined,
            applicationScope = CoroutineScope(Dispatchers.Unconfined),
            directRequests = ordinaryConversationRequests()
        )

        coEvery { moderationRepository.createReport(any<String>(), any<ReportSubject>(), any()) } returns Result.success(Unit)

        viewModel.reportSpam("did:alice")

        coVerify {
            moderationRepository.createReport(
                reasonType = "com.atproto.moderation.defs#reasonSpam",
                subject = ReportSubject.Account("did:alice"),
                reason = any()
            )
        }
    }

    @Test
    fun `group detail viewmodel blockMember delegates to blockCoordinator`() = runTest {
        val blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true)
        val memberDao = mockk<MemberDao>(relaxed = true)
        val conversationDao = mockk<ConversationDao>(relaxed = true)
        val sessionManager = mockk<SessionManager>(relaxed = true)
        val mlsClient = mockk<MLSClient>(relaxed = true)
        val atProtoClient = mockk<ATProtoClient>(relaxed = true)

        every { conversationDao.observeConversation(any()) } returns flowOf(null)
        every { memberDao.getActiveMembers(any()) } returns flowOf(emptyList())
        every { sessionManager.getSession() } returns null

        val viewModel = GroupDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-123")),
            memberDao = memberDao,
            conversationDao = conversationDao,
            sessionManager = sessionManager,
            mlsClient = mlsClient,
            atProtoClient = atProtoClient,
            blockCoordinator = blockCoordinator,
            ioDispatcher = Dispatchers.Unconfined,
            applicationScope = CoroutineScope(Dispatchers.Unconfined)
        )

        viewModel.blockMember("did:bob")

        coVerify { blockCoordinator.block("did:bob") }
    }
}

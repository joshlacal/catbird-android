package blue.catbird.services.notifications

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.RemoteInput
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.mls.MLSMessageProcessor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NotificationActionReceiverTest {

    private lateinit var context: Context
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val databaseProvider: DatabaseProvider = mockk(relaxed = true)
    private val database: MLSDatabase = mockk(relaxed = true)
    private val messageDao: MessageDao = mockk(relaxed = true)
    private val mlsMessageProcessor: MLSMessageProcessor = mockk(relaxed = true)
    private val blueskyRepo: BlueskyConversationRepository = mockk(relaxed = true)
    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var handler: NotificationActionHandler

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        every { databaseProvider.getDatabase(any()) } returns database
        every { database.messageDao() } returns messageDao

        handler = NotificationActionHandler(
            directRequests = blue.catbird.feature.chat.ordinaryConversationRequests().also {
                io.mockk.every { it.owner() } answers { sessionManager.getGatewaySession()?.did ?: sessionManager.getSession()?.did ?: "" }
            },
            sessionManager = sessionManager,
            databaseProvider = databaseProvider,
            mlsMessageProcessor = mlsMessageProcessor,
            blueskyConversationRepository = blueskyRepo,
            currentConvoTracker = mockk(relaxed = true),
        ).apply {
            this.coroutineDispatcher = testDispatcher
        }
    }

    @Test
    fun `mark as read for MLS conversation marks dao and cancels notification`() {
        val testDid = "did:plc:alice"
        val session = GatewaySessionData(did = testDid, gatewaySessionId = "gw-123", handle = "alice.bsky.social")
        every { sessionManager.getGatewaySession() } returns session

        val intent = Intent(NotificationHelper.ACTION_MARK_AS_READ).apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "mls-convo-123")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 101)
            putExtra(NotificationHelper.EXTRA_IS_BSKY, false)
        }

        handler.handleAction(context, intent)

        coVerify(exactly = 1) { messageDao.markAllAsRead("mls-convo-123") }
        coVerify(exactly = 0) { blueskyRepo.updateRead(any(), any()) }
    }

    @Test
    fun `mark as read for Bluesky conversation updates repo and cancels notification`() {
        val testDid = "did:plc:alice"
        val session = GatewaySessionData(did = testDid, gatewaySessionId = "gw-123", handle = "alice.bsky.social")
        every { sessionManager.getGatewaySession() } returns session
        coEvery { blueskyRepo.updateRead("bsky-convo-456", "msg-789") } returns Result.success(mockk(relaxed = true))

        val intent = Intent(NotificationHelper.ACTION_MARK_AS_READ).apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "bsky-convo-456")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 202)
            putExtra(NotificationHelper.EXTRA_IS_BSKY, true)
            putExtra(NotificationHelper.EXTRA_MESSAGE_ID, "msg-789")
        }

        handler.handleAction(context, intent)

        coVerify(exactly = 1) { blueskyRepo.updateRead("bsky-convo-456", "msg-789") }
        coVerify(exactly = 0) { messageDao.markAllAsRead(any()) }
    }

    @Test
    fun `direct reply for MLS conversation dispatches message via MLSMessageProcessor`() {
        val testDid = "did:plc:alice"
        val session = GatewaySessionData(did = testDid, gatewaySessionId = "gw-123", handle = "alice.bsky.social")
        every { sessionManager.getGatewaySession() } returns session
        coEvery { mlsMessageProcessor.sendMessage("mls-convo-123", "Hello MLS!") } returns mockk(relaxed = true)

        val intent = Intent(NotificationHelper.ACTION_DIRECT_REPLY).apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "mls-convo-123")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 303)
            putExtra(NotificationHelper.EXTRA_IS_BSKY, false)
        }
        val bundle = Bundle().apply {
            putCharSequence(NotificationHelper.KEY_TEXT_REPLY, "Hello MLS!")
        }
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(NotificationHelper.KEY_TEXT_REPLY).build()),
            intent,
            bundle
        )

        handler.handleAction(context, intent)

        coVerify(exactly = 1) { mlsMessageProcessor.sendMessage("mls-convo-123", "Hello MLS!") }
        coVerify(exactly = 0) { blueskyRepo.sendMessage(any(), any(), any()) }
    }

    @Test
    fun `direct reply for Bluesky conversation dispatches message via BlueskyConversationRepository`() {
        val testDid = "did:plc:alice"
        val session = GatewaySessionData(did = testDid, gatewaySessionId = "gw-123", handle = "alice.bsky.social")
        every { sessionManager.getGatewaySession() } returns session
        coEvery { blueskyRepo.sendMessage(convoId = "bsky-convo-456", text = "Hello Bsky!") } returns Result.success(mockk(relaxed = true))

        val intent = Intent(NotificationHelper.ACTION_DIRECT_REPLY).apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "bsky-convo-456")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 404)
            putExtra(NotificationHelper.EXTRA_IS_BSKY, true)
        }
        val bundle = Bundle().apply {
            putCharSequence(NotificationHelper.KEY_TEXT_REPLY, "Hello Bsky!")
        }
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(NotificationHelper.KEY_TEXT_REPLY).build()),
            intent,
            bundle
        )

        handler.handleAction(context, intent)

        coVerify(exactly = 1) { blueskyRepo.sendMessage(convoId = "bsky-convo-456", text = "Hello Bsky!") }
        coVerify(exactly = 0) { mlsMessageProcessor.sendMessage(any(), any()) }
    }

    @Test
    fun `direct reply with empty text does not send message`() {
        val testDid = "did:plc:alice"
        val session = GatewaySessionData(did = testDid, gatewaySessionId = "gw-123", handle = "alice.bsky.social")
        every { sessionManager.getGatewaySession() } returns session

        val intent = Intent(NotificationHelper.ACTION_DIRECT_REPLY).apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "mls-convo-123")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 505)
        }
        val bundle = Bundle().apply {
            putCharSequence(NotificationHelper.KEY_TEXT_REPLY, "   ")
        }
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(NotificationHelper.KEY_TEXT_REPLY).build()),
            intent,
            bundle
        )

        handler.handleAction(context, intent)

        coVerify(exactly = 0) { mlsMessageProcessor.sendMessage(any(), any()) }
        coVerify(exactly = 0) { blueskyRepo.sendMessage(any(), any(), any()) }
    }

    @Test
    fun `receiver ignores when no active session exists`() {
        every { sessionManager.getGatewaySession() } returns null
        every { sessionManager.getSession() } returns null

        val intent = Intent(NotificationHelper.ACTION_MARK_AS_READ).apply {
            putExtra(NotificationHelper.EXTRA_CONVERSATION_ID, "mls-convo-123")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 606)
        }

        handler.handleAction(context, intent)

        coVerify(exactly = 0) { messageDao.markAllAsRead(any()) }
        coVerify(exactly = 0) { blueskyRepo.updateRead(any(), any()) }
    }

    @Test
    fun `receiver ignores intent without conversationId`() {
        val testDid = "did:plc:alice"
        val session = GatewaySessionData(did = testDid, gatewaySessionId = "gw-123", handle = "alice.bsky.social")
        every { sessionManager.getGatewaySession() } returns session

        val intent = Intent(NotificationHelper.ACTION_MARK_AS_READ).apply {
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 707)
        }

        handler.handleAction(context, intent)

        coVerify(exactly = 0) { messageDao.markAllAsRead(any()) }
    }
}

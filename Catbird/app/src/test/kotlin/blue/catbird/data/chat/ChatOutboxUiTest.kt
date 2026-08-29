package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ChatLogPage
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.domain.model.MessagePage
import blue.catbird.domain.model.UnreadCounts
import blue.catbird.feature.chat.ChatMessageItem
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class ChatOutboxUiTest {

    private lateinit var fakeRepo: FakeConvoRepo
    private lateinit var sessionManager: SessionManager

    private val myDid = "did:plc:me"
    private val convoId = "c1"

    @Before
    fun setUp() {
        fakeRepo = FakeConvoRepo(convoId)
        sessionManager = mockk(relaxed = true)
    }

    private fun createSession(
        scope: kotlinx.coroutines.CoroutineScope,
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler
    ): BskyConvoSession {
        val bus = ChatEventBus(
            repo = fakeRepo,
            sessionManager = sessionManager,
            scope = scope,
            dispatcher = StandardTestDispatcher(scheduler),
        )
        return BskyConvoSession(
            convoId = convoId,
            myDid = myDid,
            repo = fakeRepo,
            bus = bus,
            scope = scope,
        )
    }

    @Test
    fun `MessageDeliveryStatus helper flags report correct booleans`() {
        assertTrue(MessageDeliveryStatus.PENDING.isPending)
        assertFalse(MessageDeliveryStatus.PENDING.isFailed)
        assertFalse(MessageDeliveryStatus.PENDING.isDelivered)

        assertTrue(MessageDeliveryStatus.FAILED_RETRYABLE.isFailed)
        assertFalse(MessageDeliveryStatus.FAILED_RETRYABLE.isPending)
        assertFalse(MessageDeliveryStatus.FAILED_RETRYABLE.isDelivered)

        assertTrue(MessageDeliveryStatus.FAILED_TERMINAL.isFailed)
        assertFalse(MessageDeliveryStatus.FAILED_TERMINAL.isPending)
        assertFalse(MessageDeliveryStatus.FAILED_TERMINAL.isDelivered)

        assertTrue(MessageDeliveryStatus.DELIVERED.isDelivered)
        assertFalse(MessageDeliveryStatus.DELIVERED.isPending)
        assertFalse(MessageDeliveryStatus.DELIVERED.isFailed)
    }

    @Test
    fun `ChatMessageItem default deliveryStatus assigns PENDING to undelivered own message`() {
        val pendingItem = ChatMessageItem(
            id = "temp-1",
            senderDid = myDid,
            text = "Hello",
            timestamp = System.currentTimeMillis(),
            isOwn = true,
            isDelivered = false,
        )
        assertEquals(MessageDeliveryStatus.PENDING, pendingItem.deliveryStatus)

        val deliveredItem = ChatMessageItem(
            id = "msg-1",
            senderDid = myDid,
            text = "Hello",
            timestamp = System.currentTimeMillis(),
            isOwn = true,
            isDelivered = true,
        )
        assertEquals(MessageDeliveryStatus.DELIVERED, deliveredItem.deliveryStatus)

        val peerItem = ChatMessageItem(
            id = "msg-2",
            senderDid = "did:plc:other",
            text = "Hey",
            timestamp = System.currentTimeMillis(),
            isOwn = false,
            isDelivered = false,
        )
        assertEquals(MessageDeliveryStatus.DELIVERED, peerItem.deliveryStatus)
    }

    @Test
    fun `BskyConvoSession stamps PENDING deliveryStatus optimistically on send before completion`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        session.send("Optimistic test")
        // Optimistic pending item visible immediately before send worker completes
        val optimisticItems = session.state.value.items
        assertEquals(1, optimisticItems.size)
        assertTrue(optimisticItems[0].isPending)
        assertEquals(MessageDeliveryStatus.PENDING, optimisticItems[0].deliveryStatus)

        runCurrent()

        val finalItems = session.state.value.items
        assertEquals(1, finalItems.size)
        assertFalse(finalItems[0].isPending)
        assertEquals(MessageDeliveryStatus.DELIVERED, finalItems[0].deliveryStatus)
    }

    @Test
    fun `BskyConvoSession transitions to FAILED_RETRYABLE on network error and publishes snapshot`() = runTest {
        fakeRepo.sendException = IOException("Network timeout 503")
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        session.send("Failing message")
        runCurrent()

        val failed = session.state.value.items.find { it.text == "Failing message" }
        assertNotNull(failed)
        assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, failed!!.deliveryStatus)
        assertTrue(failed.deliveryStatus.isFailed)
        assertEquals(BskyConvoSession.SendFailure.RECOVERABLE, session.state.value.sendFailure)
    }

    @Test
    fun `BskyConvoSession retryMessage re-attempts transmission of failed message`() = runTest {
        fakeRepo.sendException = IOException("Temporary network error 500")
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        session.send("Retry test message")
        runCurrent()

        val failed = session.state.value.items.find { it.text == "Retry test message" }
        assertNotNull(failed)
        assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, failed!!.deliveryStatus)

        // Clear error and retry
        fakeRepo.sendException = null
        session.retryMessage(failed.id)
        runCurrent()

        // After successful retry, send failure is cleared and message is delivered
        assertEquals(BskyConvoSession.SendFailure.NONE, session.state.value.sendFailure)
        val delivered = session.state.value.items.find { it.text == "Retry test message" }
        assertNotNull(delivered)
        assertEquals(MessageDeliveryStatus.DELIVERED, delivered!!.deliveryStatus)
    }

    class FakeConvoRepo(private val convoId: String) : BlueskyConversationRepository {
        var sendException: Throwable? = null

        override suspend fun listConversations(cursor: String?, status: String?, readState: String?): Result<ConvoPage> =
            Result.success(ConvoPage(emptyList(), null))

        override suspend fun listConvoRequests(cursor: String?): Result<ConvoPage> =
            Result.success(ConvoPage(emptyList(), null))

        override suspend fun getConversation(convoId: String): Result<BlueskyConvo> =
            Result.success(BlueskyConvo(convoId, "1", emptyList(), null, 0, false, "accepted"))

        override suspend fun getMessages(convoId: String, cursor: String?): Result<MessagePage> =
            Result.success(MessagePage(emptyList(), null))

        override suspend fun sendMessage(
            convoId: String,
            text: String,
            replyToMessageId: String?,
            embed: BlueskyEmbedInput?
        ): Result<BlueskyMessage> {
            sendException?.let { return Result.failure(it) }
            return Result.success(
                BlueskyMessage(
                    id = "msg-${System.nanoTime()}",
                    rev = "rev-1",
                    senderDid = "did:plc:me",
                    text = text,
                    sentAt = Date(),
                    isFromMe = true,
                )
            )
        }

        override suspend fun getLog(cursor: String?): Result<ChatLogPage> =
            Result.success(ChatLogPage(emptyList(), null))

        override suspend fun deleteMessage(convoId: String, messageId: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateRead(convoId: String, messageId: String?): Result<BlueskyConvo> =
            getConversation(convoId)
        override suspend fun acceptConversation(convoId: String): Result<String?> = Result.success("accepted")
        override suspend fun getConvoAvailability(memberDids: List<String>): Result<ConvoAvailability> =
            Result.success(ConvoAvailability(true, null))
        override suspend fun addReaction(convoId: String, messageId: String, value: String): Result<BlueskyMessage> =
            Result.success(BlueskyMessage("m1", "r1", "did:1", "text", Date()))
        override suspend fun removeReaction(convoId: String, messageId: String, value: String): Result<BlueskyMessage> =
            Result.success(BlueskyMessage("m1", "r1", "did:1", "text", Date()))
        override suspend fun getUnreadCounts(): Result<UnreadCounts> = Result.success(UnreadCounts(0, 0))
        override suspend fun updateAllRead(status: String): Result<Unit> = Result.success(Unit)
        override suspend fun leaveConversation(convoId: String): Result<Unit> = Result.success(Unit)
        override suspend fun muteConversation(convoId: String): Result<Unit> = Result.success(Unit)
        override suspend fun unmuteConversation(convoId: String): Result<Unit> = Result.success(Unit)
        override suspend fun getOrCreateConversation(memberDids: List<String>): Result<BlueskyConvo> =
            getConversation("new")
        override suspend fun searchUsers(query: String, limit: Int): Result<List<BlueskyProfile>> =
            Result.success(emptyList())
    }
}

package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.ChatLogPage
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.MessageDeliveryStatus
import blue.catbird.domain.model.MessagePage
import blue.catbird.domain.model.UnreadCounts
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class BskyConvoSessionStressTest {

    private lateinit var fakeRepo: StressTestConvoRepo
    private lateinit var sessionManager: SessionManager
    private lateinit var testBus: ChatEventBus

    private val myDid = "did:plc:me"
    private val convoId = "c1"

    @Before
    fun setUp() {
        fakeRepo = StressTestConvoRepo(convoId)
        sessionManager = mockk(relaxed = true)
    }

    private fun createSession(
        scope: kotlinx.coroutines.CoroutineScope,
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler
    ): BskyConvoSession {
        testBus = ChatEventBus(
            repo = fakeRepo,
            sessionManager = sessionManager,
            scope = scope,
            dispatcher = StandardTestDispatcher(scheduler),
        )
        return BskyConvoSession(
            convoId = convoId,
            myDid = myDid,
            repo = fakeRepo,
            bus = testBus,
            scope = scope,
        )
    }

    @Test
    fun `burst of 10 rapid optimistic sends maintains FIFO order and transitions to DELIVERED`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        // Send 10 messages in rapid succession
        for (i in 1..10) {
            session.send("Message $i")
        }

        // Before coroutine workers run, all 10 messages should be visible optimistically as PENDING
        val itemsBefore = session.state.value.items
        assertEquals(10, itemsBefore.size)
        itemsBefore.forEachIndexed { index, msg ->
            assertEquals("Message ${index + 1}", msg.text)
            assertEquals(MessageDeliveryStatus.PENDING, msg.deliveryStatus)
            assertTrue(msg.isPending)
            assertNull(msg.errorMessage)
        }

        // Run send worker coroutines to completion
        runCurrent()

        // After processing, all 10 messages must be DELIVERED in the same FIFO order
        val itemsAfter = session.state.value.items
        assertEquals(10, itemsAfter.size)
        itemsAfter.forEachIndexed { index, msg ->
            assertEquals("Message ${index + 1}", msg.text)
            assertEquals(MessageDeliveryStatus.DELIVERED, msg.deliveryStatus)
            assertFalse(msg.isPending)
            assertNull(msg.errorMessage)
            assertTrue(msg.id.startsWith("server-msg-"))
        }
        assertEquals(BskyConvoSession.SendFailure.NONE, session.state.value.sendFailure)
    }

    @Test
    fun `transient network dropout transitions message to FAILED_RETRYABLE with retry prompt`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        fakeRepo.sendFailureException = IOException("HTTP 503 Service Unavailable")

        session.send("Transient failure test")
        runCurrent()

        val state = session.state.value
        assertEquals(BskyConvoSession.SendFailure.RECOVERABLE, state.sendFailure)
        assertEquals(1, state.items.size)

        val failedMsg = state.items[0]
        assertEquals("Transient failure test", failedMsg.text)
        assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, failedMsg.deliveryStatus)
        assertTrue(failedMsg.deliveryStatus.isFailed)
        assertFalse(failedMsg.deliveryStatus.isPending)
        assertEquals("Message failed to send — Tap to retry", failedMsg.errorMessage)
    }

    @Test
    fun `retryFailedSends re-drains pending outbox after network restoration`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        // Step 1: Send message while network is failing
        fakeRepo.sendFailureException = IOException("Network connection timed out (504)")
        session.send("Message to retry")
        runCurrent()

        assertEquals(BskyConvoSession.SendFailure.RECOVERABLE, session.state.value.sendFailure)
        assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, session.state.value.items[0].deliveryStatus)

        // Step 2: Restore network and trigger retryMessage
        fakeRepo.sendFailureException = null
        val failedId = session.state.value.items[0].id
        session.retryMessage(failedId)
        runCurrent()

        // Step 3: Message is successfully delivered
        assertEquals(BskyConvoSession.SendFailure.NONE, session.state.value.sendFailure)
        val deliveredMsg = session.state.value.items[0]
        assertEquals(MessageDeliveryStatus.DELIVERED, deliveredMsg.deliveryStatus)
        assertEquals("Message to retry", deliveredMsg.text)
        assertNull(deliveredMsg.errorMessage)
    }

    @Test
    fun `ChatEventBus Connected event triggers auto-retry of recoverable sends`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        fakeRepo.sendFailureException = IOException("502 Bad Gateway")
        session.send("Auto-recovery message")
        runCurrent()

        assertEquals(BskyConvoSession.SendFailure.RECOVERABLE, session.state.value.sendFailure)
        assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, session.state.value.items[0].deliveryStatus)

        // Restore network connectivity on server side
        fakeRepo.sendFailureException = null

        // Trigger bus connected event via bus.retry()
        testBus.retry()
        runCurrent()

        // Convo session must automatically retry and deliver the message upon Connected bus event
        assertEquals(BskyConvoSession.SendFailure.NONE, session.state.value.sendFailure)
        val delivered = session.state.value.items[0]
        assertEquals(MessageDeliveryStatus.DELIVERED, delivered.deliveryStatus)
        assertEquals("Auto-recovery message", delivered.text)
    }

    @Test
    fun `terminal non-network failure transitions message to FAILED_TERMINAL`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        // Simulate terminal HTTP 400 Bad Request error
        fakeRepo.sendFailureException = IllegalArgumentException("Recipient has blocked sender (400)")

        session.send("Terminal failure test")
        runCurrent()

        val state = session.state.value
        assertEquals(BskyConvoSession.SendFailure.UNRECOVERABLE, state.sendFailure)
        assertEquals(1, state.items.size)

        val terminalMsg = state.items[0]
        assertEquals(MessageDeliveryStatus.FAILED_TERMINAL, terminalMsg.deliveryStatus)
        assertTrue(terminalMsg.deliveryStatus.isFailed)
        assertEquals("Message failed to send", terminalMsg.errorMessage)
    }

    @Test
    fun `partial send failure with first succeeded second failed third queued then retry drains remaining`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        session.init()
        runCurrent()

        // Configure repo to fail on message 2
        var sendCount = 0
        fakeRepo.onSend = { text, replyTo ->
            sendCount++
            if (sendCount == 2) {
                Result.failure(IOException("500 Internal Server Error"))
            } else {
                Result.success(
                    BlueskyMessage(
                        id = "server-msg-$sendCount-${System.nanoTime()}",
                        rev = "rev-$sendCount",
                        senderDid = myDid,
                        text = text,
                        sentAt = Date(),
                        isFromMe = true,
                    )
                )
            }
        }

        session.send("Msg 1")
        session.send("Msg 2")
        session.send("Msg 3")
        runCurrent()

        // Msg 1 should be delivered; Msg 2 and Msg 3 should be pending/failed
        val items = session.state.value.items
        assertEquals(3, items.size)
        assertEquals(MessageDeliveryStatus.DELIVERED, items[0].deliveryStatus)
        assertEquals("Msg 1", items[0].text)

        assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, items[1].deliveryStatus)
        assertEquals("Msg 2", items[1].text)

        assertEquals(MessageDeliveryStatus.FAILED_RETRYABLE, items[2].deliveryStatus)
        assertEquals("Msg 3", items[2].text)

        assertEquals(BskyConvoSession.SendFailure.RECOVERABLE, session.state.value.sendFailure)

        // Clear send failure in repo and retry
        fakeRepo.onSend = null // default success with unique IDs
        session.retryFailedSends()
        runCurrent()

        // All 3 messages should now be delivered in order
        val finalItems = session.state.value.items
        assertEquals(3, finalItems.size)
        assertEquals(MessageDeliveryStatus.DELIVERED, finalItems[0].deliveryStatus)
        assertEquals("Msg 1", finalItems[0].text)
        assertEquals(MessageDeliveryStatus.DELIVERED, finalItems[1].deliveryStatus)
        assertEquals("Msg 2", finalItems[1].text)
        assertEquals(MessageDeliveryStatus.DELIVERED, finalItems[2].deliveryStatus)
        assertEquals("Msg 3", finalItems[2].text)
        assertEquals(BskyConvoSession.SendFailure.NONE, session.state.value.sendFailure)
    }

    @Test
    fun `optimistic reply to deleted message tombstones parent preview`() = runTest {
        val session = createSession(backgroundScope, testScheduler)
        val parentMsg = BlueskyMessage(
            id = "m1",
            rev = "rev-1",
            senderDid = "did:plc:other",
            text = "Parent message text",
            sentAt = Date(),
        )
        fakeRepo.initialMessages = listOf(parentMsg)
        session.init()
        runCurrent()

        assertEquals(1, session.state.value.items.size)
        assertEquals("m1", session.state.value.items[0].id)

        // Send optimistic reply to m1
        session.send(text = "Reply to m1", replyToId = "m1")
        // Don't runCurrent yet so reply is still pending

        // Delete parent message m1
        session.deleteForSelf("m1")
        runCurrent()

        // m1 should be filtered out, and the reply's repliedTo preview should be tombstoned
        val items = session.state.value.items
        val reply = items.find { it.text == "Reply to m1" }
        assertNotNull(reply)
        val repliedTo = reply!!.repliedTo
        assertNotNull(repliedTo)
        assertTrue(repliedTo!!.isUnavailable)
        assertEquals("", repliedTo.textPreview)
    }

    class StressTestConvoRepo(private val convoId: String) : BlueskyConversationRepository {
        var sendFailureException: Throwable? = null
        var onSend: ((String, String?) -> Result<BlueskyMessage>)? = null
        var initialMessages: List<BlueskyMessage> = emptyList()
        var logEntries: List<ChatLogEntry> = emptyList()
        private val counter = AtomicInteger(0)

        override suspend fun listConversations(cursor: String?, status: String?, readState: String?): Result<ConvoPage> =
            Result.success(ConvoPage(emptyList(), null))

        override suspend fun listConvoRequests(cursor: String?): Result<ConvoPage> =
            Result.success(ConvoPage(emptyList(), null))

        override suspend fun getConversation(convoId: String): Result<BlueskyConvo> =
            Result.success(BlueskyConvo(convoId, "1", emptyList(), null, 0, false, "accepted"))

        override suspend fun getMessages(convoId: String, cursor: String?): Result<MessagePage> =
            Result.success(MessagePage(initialMessages, null))

        override suspend fun sendMessage(
            convoId: String,
            text: String,
            replyToMessageId: String?,
            embed: BlueskyEmbedInput?
        ): Result<BlueskyMessage> {
            onSend?.let { return it(text, replyToMessageId) }
            sendFailureException?.let { return Result.failure(it) }

            val num = counter.incrementAndGet()
            val replyPreview = replyToMessageId?.let {
                BlueskyRepliedTo(
                    id = it,
                    senderDid = "did:plc:other",
                    textPreview = "Parent message text",
                )
            }
            return Result.success(
                BlueskyMessage(
                    id = "server-msg-$num-${System.nanoTime()}",
                    rev = "rev-$num",
                    senderDid = "did:plc:me",
                    text = text,
                    sentAt = Date(),
                    isFromMe = true,
                    repliedTo = replyPreview,
                )
            )
        }

        override suspend fun getLog(cursor: String?): Result<ChatLogPage> =
            Result.success(ChatLogPage(logEntries, null))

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

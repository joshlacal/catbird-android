package blue.catbird.data.outbox

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.domain.model.DraftPost
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.network.NetworkMonitor
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.posting.PostingService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class OutboxManagerTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var db: AppDatabase
    private lateinit var outboxDao: OutboxDao
    private lateinit var fakeNetworkMonitor: FakeNetworkMonitor
    private lateinit var sessionManager: SessionManager
    private lateinit var postingService: PostingService
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var mlsMessageProcessor: MLSMessageProcessor
    private lateinit var outboxManager: OutboxManagerImpl

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    class FakeNetworkMonitor(initialOnline: Boolean = true) : NetworkMonitor {
        private val _isOnline = MutableStateFlow(initialOnline)
        override val isOnline: Flow<Boolean> = _isOnline.asStateFlow()
        private var onlineState: Boolean = initialOnline

        fun setOnline(online: Boolean) {
            onlineState = online
            _isOnline.value = online
        }

        override fun isCurrentlyOnline(): Boolean = onlineState
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.buildInMemoryDatabase(context)
        outboxDao = db.outboxDao()

        fakeNetworkMonitor = FakeNetworkMonitor(initialOnline = true)

        sessionManager = mockk()
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:alice",
            accessToken = "token",
            refreshToken = "refresh",
            gatewaySessionId = "gw1",
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        postingService = mockk()
        postInteractionService = mockk()
        mlsMessageProcessor = mockk()

        outboxManager = OutboxManagerImpl(
            outboxDao = outboxDao,
            networkMonitor = fakeNetworkMonitor,
            sessionManager = sessionManager,
            postingService = { postingService },
            postInteractionService = { postInteractionService },
            mlsMessageProcessor = { mlsMessageProcessor },
            json = json,
            ioDispatcher = testDispatcher,
            applicationScope = testScope
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun testEnqueuePostStoresInDao() = testScope.runTest {
        fakeNetworkMonitor.setOnline(false)

        val draft = DraftPost(text = "Hello offline world!")
        val actionId = outboxManager.enqueuePost(draft, "did:plc:alice")
        advanceUntilIdle()

        val action = outboxDao.getActionById(actionId)
        assertNotNull(action)
        assertEquals(OutboxActionType.CREATE_POST, action!!.actionType)
        assertEquals("did:plc:alice", action.ownerDid)
        assertEquals(OutboxStatus.PENDING, action.status)
        assertTrue(action.payloadJson.contains("Hello offline world!"))
    }

    @Test
    fun testEnqueueLikeStoresInDao() = testScope.runTest {
        fakeNetworkMonitor.setOnline(false)

        val actionId = outboxManager.enqueueLike("at://did:plc:target/post/1", "cid1", "did:plc:alice")
        advanceUntilIdle()

        val action = outboxDao.getActionById(actionId)
        assertNotNull(action)
        assertEquals(OutboxActionType.LIKE_POST, action!!.actionType)
        assertEquals(OutboxStatus.PENDING, action.status)
    }

    @Test
    fun testEnqueueRepostStoresInDao() = testScope.runTest {
        fakeNetworkMonitor.setOnline(false)

        val actionId = outboxManager.enqueueRepost("at://did:plc:target/post/2", "cid2", "did:plc:alice")
        advanceUntilIdle()

        val action = outboxDao.getActionById(actionId)
        assertNotNull(action)
        assertEquals(OutboxActionType.REPOST, action!!.actionType)
        assertEquals(OutboxStatus.PENDING, action.status)
    }

    @Test
    fun testEnqueueUnlikeStoresInDao() = testScope.runTest {
        fakeNetworkMonitor.setOnline(false)

        val actionId = outboxManager.enqueueUnlike("at://did:plc:alice/like/1", "did:plc:alice")
        advanceUntilIdle()

        val action = outboxDao.getActionById(actionId)
        assertNotNull(action)
        assertEquals(OutboxActionType.UNLIKE_POST, action!!.actionType)
        assertEquals(OutboxStatus.PENDING, action.status)
    }

    @Test
    fun testEnqueueMessageStoresInDao() = testScope.runTest {
        fakeNetworkMonitor.setOnline(false)

        val actionId = outboxManager.enqueueMessage("conv_123", "Hello in chat", null, "did:plc:alice")
        advanceUntilIdle()

        val action = outboxDao.getActionById(actionId)
        assertNotNull(action)
        assertEquals(OutboxActionType.SEND_MLS_MESSAGE, action!!.actionType)
        assertEquals(OutboxStatus.PENDING, action.status)
    }

    @Test
    fun testDrainQueueExecutesInFifoOrder() = testScope.runTest {
        fakeNetworkMonitor.setOnline(true)

        val executionOrder = mutableListOf<String>()

        coEvery { postInteractionService.like(any(), any()) } answers {
            val uri = firstArg<String>()
            executionOrder.add(uri)
            Result.success("at://like/new")
        }

        // Insert two actions in specific timestamp order
        val action1 = OutboxEntity(
            id = "a1",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.LIKE_POST,
            payloadJson = json.encodeToString(InteractionOutboxPayload("post_1", "cid_1")),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.PENDING,
            idempotencyKey = "key_1"
        )
        val action2 = OutboxEntity(
            id = "a2",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.LIKE_POST,
            payloadJson = json.encodeToString(InteractionOutboxPayload("post_2", "cid_2")),
            createdAt = 200L,
            scheduledAt = 200L,
            status = OutboxStatus.PENDING,
            idempotencyKey = "key_2"
        )
        outboxDao.insertAction(action2)
        outboxDao.insertAction(action1)

        val result = outboxManager.drainQueue("did:plc:alice")
        advanceUntilIdle()

        assertEquals(2, result.totalProcessed)
        assertEquals(2, result.succeeded)
        assertEquals(listOf("post_1", "post_2"), executionOrder)
        assertEquals(0, outboxDao.getAllActions("did:plc:alice").size)
    }

    @Test
    fun testTransientFailureTriggersExponentialBackoff() = testScope.runTest {
        fakeNetworkMonitor.setOnline(true)

        coEvery { postingService.createPost(any(), any(), any()) } returns Result.failure(
            IOException("ConnectException: failed to connect")
        )

        val action = OutboxEntity(
            id = "fail_1",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.CREATE_POST,
            payloadJson = json.encodeToString(PostOutboxPayload("Hello")),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = "key_fail_1"
        )
        outboxDao.insertAction(action)

        val result = outboxManager.drainQueue("did:plc:alice")
        advanceUntilIdle()

        assertEquals(1, result.totalProcessed)
        assertEquals(0, result.succeeded)
        assertEquals(1, result.failedRetryable)

        val updated = outboxDao.getActionById("fail_1")
        assertNotNull(updated)
        assertEquals(OutboxStatus.FAILED_RETRYABLE, updated!!.status)
        assertEquals(1, updated.retryCount)
        assertTrue(updated.scheduledAt > 100L)
    }

    @Test
    fun testTerminalFailureAfterMaxRetries() = testScope.runTest {
        fakeNetworkMonitor.setOnline(true)

        coEvery { postingService.createPost(any(), any(), any()) } returns Result.failure(
            IOException("Network timeout")
        )

        val action = OutboxEntity(
            id = "max_retries",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.CREATE_POST,
            payloadJson = json.encodeToString(PostOutboxPayload("Hello")),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.FAILED_RETRYABLE,
            retryCount = 4, // Max is 5, next retry reaches 5
            idempotencyKey = "key_max"
        )
        outboxDao.insertAction(action)

        val result = outboxManager.drainQueue("did:plc:alice")
        advanceUntilIdle()

        assertEquals(1, result.failedTerminal)
        val updated = outboxDao.getActionById("max_retries")
        assertNotNull(updated)
        assertEquals(OutboxStatus.FAILED_TERMINAL, updated!!.status)
    }

    @Test
    fun testTerminalFailureOn400BadRequest() = testScope.runTest {
        fakeNetworkMonitor.setOnline(true)

        coEvery { postingService.createPost(any(), any(), any()) } returns Result.failure(
            Exception("HTTP 400 Bad Request: InvalidRequest - schema validation failed")
        )

        val action = OutboxEntity(
            id = "bad_req",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.CREATE_POST,
            payloadJson = json.encodeToString(PostOutboxPayload("Hello")),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = "key_bad"
        )
        outboxDao.insertAction(action)

        val result = outboxManager.drainQueue("did:plc:alice")
        advanceUntilIdle()

        assertEquals(1, result.failedTerminal)
        val updated = outboxDao.getActionById("bad_req")
        assertNotNull(updated)
        assertEquals(OutboxStatus.FAILED_TERMINAL, updated!!.status)
    }

    @Test
    fun testIdempotencyDuplicateRecordTreatedAsSuccess() = testScope.runTest {
        fakeNetworkMonitor.setOnline(true)

        coEvery { postInteractionService.like(any(), any()) } returns Result.failure(
            Exception("DuplicateRecord: Record already exists on server")
        )

        val action = OutboxEntity(
            id = "dup_like",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.LIKE_POST,
            payloadJson = json.encodeToString(InteractionOutboxPayload("post_dup", "cid_dup")),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.PENDING,
            idempotencyKey = "key_dup"
        )
        outboxDao.insertAction(action)

        val result = outboxManager.drainQueue("did:plc:alice")
        advanceUntilIdle()

        assertEquals(1, result.succeeded)
        assertNull(outboxDao.getActionById("dup_like"))
    }

    @Test
    fun testIdempotencyNotFoundOnUnlikeTreatedAsSuccess() = testScope.runTest {
        fakeNetworkMonitor.setOnline(true)

        coEvery { postInteractionService.unlike(any()) } returns Result.failure(
            Exception("RecordNotFound: 404 Record does not exist")
        )

        val action = OutboxEntity(
            id = "not_found_unlike",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.UNLIKE_POST,
            payloadJson = json.encodeToString(InteractionOutboxPayload("", "", "at://like/deleted")),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.PENDING,
            idempotencyKey = "key_not_found"
        )
        outboxDao.insertAction(action)

        val result = outboxManager.drainQueue("did:plc:alice")
        advanceUntilIdle()

        assertEquals(1, result.succeeded)
        assertNull(outboxDao.getActionById("not_found_unlike"))
    }

    @Test
    fun testManualRetryAction() = testScope.runTest {
        fakeNetworkMonitor.setOnline(false)

        val action = OutboxEntity(
            id = "retry_me",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.CREATE_POST,
            payloadJson = json.encodeToString(PostOutboxPayload("Retry text")),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.FAILED_TERMINAL,
            errorMessage = "Previous error",
            idempotencyKey = "key_retry"
        )
        outboxDao.insertAction(action)

        outboxManager.retryAction("retry_me")
        advanceUntilIdle()

        val resetAction = outboxDao.getActionById("retry_me")
        assertNotNull(resetAction)
        assertEquals(OutboxStatus.PENDING, resetAction!!.status)
        assertNull(resetAction.errorMessage)
    }

    @Test
    fun testRemoveAction() = testScope.runTest {
        val action = OutboxEntity(
            id = "delete_me",
            ownerDid = "did:plc:alice",
            actionType = OutboxActionType.CREATE_POST,
            payloadJson = "{}",
            idempotencyKey = "key_del"
        )
        outboxDao.insertAction(action)
        assertNotNull(outboxDao.getActionById("delete_me"))

        outboxManager.removeAction("delete_me")
        advanceUntilIdle()

        assertNull(outboxDao.getActionById("delete_me"))
    }

    @Test
    fun testObservePendingCountFlow() = testScope.runTest {
        fakeNetworkMonitor.setOnline(false)

        val countFlow = outboxManager.observePendingCount("did:plc:alice")
        assertEquals(0, countFlow.first())

        outboxManager.enqueueLike("at://post/1", "cid1", "did:plc:alice")
        advanceUntilIdle()

        assertEquals(1, countFlow.first())
    }
}

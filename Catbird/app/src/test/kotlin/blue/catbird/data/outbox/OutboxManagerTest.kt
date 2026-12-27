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
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.posting.PostingService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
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
    private lateinit var appScope: CoroutineScope

    private lateinit var db: AppDatabase
    private lateinit var outboxDao: OutboxDao
    private lateinit var fakeNetworkMonitor: FakeNetworkMonitor
    private lateinit var sessionManager: SessionManager
    private lateinit var postingService: PostingService
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var mlsMessageProcessor: MLSMessageProcessor
    private lateinit var outboxManager: OutboxManagerImpl

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
        }

    class FakeNetworkMonitor(
        initialOnline: Boolean = true,
    ) : NetworkMonitor {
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

        appScope = CoroutineScope(SupervisorJob() + testDispatcher)
        fakeNetworkMonitor = FakeNetworkMonitor(initialOnline = false)

        sessionManager = mockk()
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice",
                accessToken = "token",
                refreshToken = "refresh",
                gatewaySessionId = "gw1",
                email = "alice@example.com",
                handle = "alice.bsky.social",
            )

        postingService = mockk()
        postInteractionService = mockk()
        mlsMessageProcessor = mockk()

        outboxManager =
            OutboxManagerImpl(
                outboxDao = outboxDao,
                networkMonitor = fakeNetworkMonitor,
                sessionManager = sessionManager,
                postingService = { postingService },
                postInteractionService = { postInteractionService },
                mlsMessageProcessor = { mlsMessageProcessor },
                blueskyRepository = { mockk() },
                json = json,
                ioDispatcher = testDispatcher,
                applicationScope = appScope,
            )
    }

    @After
    fun tearDown() {
        appScope.cancel()
        db.close()
    }

    @Test
    fun testEnqueuePostStoresInDao() =
        runTest(testDispatcher) {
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
    fun testEnqueueLikeStoresInDao() =
        runTest(testDispatcher) {
            val actionId = outboxManager.enqueueLike("at://did:plc:target/post/1", "cid1", "did:plc:alice")
            advanceUntilIdle()

            val action = outboxDao.getActionById(actionId)
            assertNotNull(action)
            assertEquals(OutboxActionType.LIKE_POST, action!!.actionType)
            assertEquals(OutboxStatus.PENDING, action.status)
        }

    @Test
    fun testEnqueueRepostStoresInDao() =
        runTest(testDispatcher) {
            val actionId = outboxManager.enqueueRepost("at://did:plc:target/post/2", "cid2", "did:plc:alice")
            advanceUntilIdle()

            val action = outboxDao.getActionById(actionId)
            assertNotNull(action)
            assertEquals(OutboxActionType.REPOST, action!!.actionType)
            assertEquals(OutboxStatus.PENDING, action.status)
        }

    @Test
    fun testEnqueueUnlikeStoresInDao() =
        runTest(testDispatcher) {
            val actionId = outboxManager.enqueueUnlike("at://did:plc:alice/like/1", "did:plc:alice")
            advanceUntilIdle()

            val action = outboxDao.getActionById(actionId)
            assertNotNull(action)
            assertEquals(OutboxActionType.UNLIKE_POST, action!!.actionType)
            assertEquals(OutboxStatus.PENDING, action.status)
        }

    @Test
    fun testEnqueueMessageStoresInDao() =
        runTest(testDispatcher) {
            val actionId = outboxManager.enqueueMessage("conv_123", "Hello in chat", null, "did:plc:alice")
            advanceUntilIdle()

            val action = outboxDao.getActionById(actionId)
            assertNotNull(action)
            assertEquals(OutboxActionType.SEND_MLS_MESSAGE, action!!.actionType)
            assertEquals(OutboxStatus.PENDING, action.status)
        }

    @Test
    fun testDrainQueueExecutesInFifoOrder() =
        runTest(testDispatcher) {
            val executionOrder = mutableListOf<String>()

            coEvery { postInteractionService.like(any(), any()) } answers {
                val uri = firstArg<String>()
                executionOrder.add(uri)
                Result.success("at://like/new")
            }

            val action1 =
                OutboxEntity(
                    id = "a1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("post_1", "cid_1")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_1",
                )
            val action2 =
                OutboxEntity(
                    id = "a2",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("post_2", "cid_2")),
                    createdAt = 200L,
                    scheduledAt = 200L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_2",
                )
            outboxDao.insertAction(action2)
            outboxDao.insertAction(action1)

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(2, result.totalProcessed)
            assertEquals(2, result.succeeded)
            assertEquals(listOf("post_1", "post_2"), executionOrder)
            assertEquals(0, outboxDao.getAllActions("did:plc:alice").size)
        }

    @Test
    fun testTransientFailureTriggersExponentialBackoff() =
        runTest(testDispatcher) {
            coEvery { postingService.createPost(any(), any(), any(), any()) } returns
                Result.failure(
                    IOException("ConnectException: failed to connect"),
                )

            val action =
                OutboxEntity(
                    id = "fail_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(PostOutboxPayload("Hello")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "key_fail_1",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)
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
    fun testTerminalFailureAfterMaxRetries() =
        runTest(testDispatcher) {
            coEvery { postingService.createPost(any(), any(), any(), any()) } returns
                Result.failure(
                    IOException("Network timeout"),
                )

            val action =
                OutboxEntity(
                    id = "max_retries",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(PostOutboxPayload("Hello")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.FAILED_RETRYABLE,
                    retryCount = 4, // Max is 5, next retry reaches 5
                    idempotencyKey = "key_max",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.failedTerminal)
            val updated = outboxDao.getActionById("max_retries")
            assertNotNull(updated)
            assertEquals(OutboxStatus.FAILED_TERMINAL, updated!!.status)
        }

    @Test
    fun testTerminalFailureOn400BadRequest() =
        runTest(testDispatcher) {
            coEvery { postingService.createPost(any(), any(), any(), any()) } returns
                Result.failure(
                    Exception("HTTP 400 Bad Request: InvalidRequest - schema validation failed"),
                )

            val action =
                OutboxEntity(
                    id = "bad_req",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(PostOutboxPayload("Hello")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "key_bad",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.failedTerminal)
            val updated = outboxDao.getActionById("bad_req")
            assertNotNull(updated)
            assertEquals(OutboxStatus.FAILED_TERMINAL, updated!!.status)
        }

    @Test
    fun testIdempotencyDuplicateRecordTreatedAsSuccess() =
        runTest(testDispatcher) {
            coEvery { postInteractionService.like(any(), any()) } returns
                Result.failure(
                    Exception("DuplicateRecord: Record already exists on server"),
                )

            val action =
                OutboxEntity(
                    id = "dup_like",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("post_dup", "cid_dup")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_dup",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            assertNull(outboxDao.getActionById("dup_like"))
        }

    @Test
    fun testIdempotencyNotFoundOnUnlikeTreatedAsSuccess() =
        runTest(testDispatcher) {
            coEvery { postInteractionService.unlike(any()) } returns
                Result.failure(
                    Exception("RecordNotFound: 404 Record does not exist"),
                )

            val action =
                OutboxEntity(
                    id = "not_found_unlike",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.UNLIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("", "", "at://like/deleted")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_not_found",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            assertNull(outboxDao.getActionById("not_found_unlike"))
        }

    @Test
    fun testManualRetryAction() =
        runTest(testDispatcher) {
            val action =
                OutboxEntity(
                    id = "retry_me",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(PostOutboxPayload("Retry text")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.FAILED_TERMINAL,
                    errorMessage = "Previous error",
                    idempotencyKey = "key_retry",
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
    fun testRemoveAction() =
        runTest(testDispatcher) {
            val action =
                OutboxEntity(
                    id = "delete_me",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = "{}",
                    idempotencyKey = "key_del",
                )
            outboxDao.insertAction(action)
            assertNotNull(outboxDao.getActionById("delete_me"))

            outboxManager.removeAction("delete_me")
            advanceUntilIdle()

            assertNull(outboxDao.getActionById("delete_me"))
        }

    @Test
    fun testObservePendingCountFlow() =
        runTest(testDispatcher) {
            val countFlow = outboxManager.observePendingCount("did:plc:alice")
            assertEquals(0, countFlow.first())

            outboxManager.enqueueLike("at://post/1", "cid1", "did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, countFlow.first())
        }

    @Test
    fun testSendBskyDmRoutesToBlueskyRepository() =
        runTest(testDispatcher) {
            val bskyRepo = mockk<blue.catbird.data.repository.BlueskyConversationRepository>()
            coEvery { bskyRepo.sendMessage("bsky_123", "Hello Bluesky DM", null, null) } returns Result.success(mockk(relaxed = true))

            val localOutbox =
                OutboxManagerImpl(
                    outboxDao = outboxDao,
                    networkMonitor = fakeNetworkMonitor,
                    sessionManager = sessionManager,
                    postingService = { postingService },
                    postInteractionService = { postInteractionService },
                    mlsMessageProcessor = { mlsMessageProcessor },
                    blueskyRepository = { bskyRepo },
                    json = json,
                    ioDispatcher = testDispatcher,
                    applicationScope = appScope,
                )

            val actionId = localOutbox.enqueueBskyMessage("bsky_123", "Hello Bluesky DM", null, "did:plc:alice")
            advanceUntilIdle()

            fakeNetworkMonitor.setOnline(true)
            val result = localOutbox.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            io.mockk.coVerify(exactly = 1) { bskyRepo.sendMessage("bsky_123", "Hello Bluesky DM", null, null) }
            io.mockk.coVerify(exactly = 0) { mlsMessageProcessor.sendMessage(any(), any(), any()) }
        }

    @Test
    fun testDeletePostRoutesToPostInteractionService() =
        runTest(testDispatcher) {
            coEvery { postInteractionService.deletePost("at://did:plc:alice/app.bsky.feed.post/345") } returns Result.success(Unit)

            val action =
                OutboxEntity(
                    id = "del_post_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.DELETE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload(postUri = "at://did:plc:alice/app.bsky.feed.post/345")),
                    createdAt = System.currentTimeMillis(),
                    scheduledAt = System.currentTimeMillis(),
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "del_post_key",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            io.mockk.coVerify(exactly = 1) { postInteractionService.deletePost("at://did:plc:alice/app.bsky.feed.post/345") }
            io.mockk.coVerify(exactly = 0) { postInteractionService.unlike(any()) }
        }

    @Test
    fun testDrainQueueReconcilesPostShadowManagerOnSuccessAndTerminalFailure() =
        runTest(testDispatcher) {
            val shadowManager = PostShadowManager()
            val localOutbox =
                OutboxManagerImpl(
                    outboxDao = outboxDao,
                    networkMonitor = fakeNetworkMonitor,
                    sessionManager = sessionManager,
                    postingService = { postingService },
                    postInteractionService = { postInteractionService },
                    mlsMessageProcessor = { mlsMessageProcessor },
                    blueskyRepository = { mockk() },
                    json = json,
                    ioDispatcher = testDispatcher,
                    applicationScope = appScope,
                    postShadowManager = shadowManager,
                )

            val postUri1 = "at://did:plc:bob/app.bsky.feed.post/ok1"
            val postUri2 = "at://did:plc:bob/app.bsky.feed.post/fail2"
            shadowManager.update(postUri1) { it.copy(likeUri = ShadowUri.Pending) }
            shadowManager.update(postUri2) { it.copy(likeUri = ShadowUri.Pending) }

            coEvery { postInteractionService.like(postUri1, "cid1") } returns Result.success("at://did:plc:alice/app.bsky.feed.like/l1")
            coEvery { postInteractionService.like(postUri2, "cid2") } returns Result.failure(Exception("HTTP 400 Bad Request"))

            localOutbox.enqueueLike(postUri1, "cid1", "did:plc:alice")
            localOutbox.enqueueLike(postUri2, "cid2", "did:plc:alice")
            advanceUntilIdle()

            fakeNetworkMonitor.setOnline(true)
            val result = localOutbox.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            assertEquals(1, result.failedTerminal)
            assertEquals(ShadowUri.Set("at://did:plc:alice/app.bsky.feed.like/l1"), shadowManager.shadow(postUri1)?.likeUri)
            assertNull(shadowManager.shadow(postUri2)?.likeUri)
        }

    @Test
    fun testQueuedNestedReplyRoundTripsResolvedRoot() =
        runTest(testDispatcher) {
            val ref =
                blue.catbird.domain.model.ReplyRef(
                    parentUri = "at://did:plc:carol/app.bsky.feed.post/nested",
                    parentCid = "cid_nested",
                    rootUri = "at://did:plc:bob/app.bsky.feed.post/root",
                    rootCid = "cid_root",
                )
            val actionId = outboxManager.enqueuePost(DraftPost(text = "queued reply", replyTo = ref), "did:plc:alice")
            advanceUntilIdle()

            val stored = json.decodeFromString<PostOutboxPayload>(outboxDao.getActionById(actionId)!!.payloadJson)
            assertTrue(stored.replyRootResolved)
            assertEquals(ref.rootUri, stored.replyRootUri)

            val drafts = mutableListOf<DraftPost>()
            coEvery { postingService.createPost(capture(drafts), any(), any(), any()) } returns
                Result.success("at://did:plc:alice/app.bsky.feed.post/new")
            fakeNetworkMonitor.setOnline(true)
            outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            val sent = drafts.single().replyTo!!
            assertEquals(ref.parentUri, sent.parentUri)
            assertEquals(ref.rootUri, sent.rootUri)
            assertEquals(ref.rootCid, sent.rootCid)
            io.mockk.coVerify(exactly = 0) { postingService.healLegacyReplyRoot(any()) }
        }

    @Test
    fun testLegacyQueuedReplyWithParentAsRootIsHealedBeforeSend() =
        runTest(testDispatcher) {
            val parentUri = "at://did:plc:carol/app.bsky.feed.post/nested"
            // Shape written by older versions: no replyRootResolved field, root == parent.
            val legacyJson =
                """{"text":"old reply","replyParentUri":"$parentUri","replyParentCid":"cid_nested",""" +
                    """"replyRootUri":"$parentUri","replyRootCid":"cid_nested"}"""
            outboxDao.insertAction(
                OutboxEntity(
                    id = "legacy_reply",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = legacyJson,
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "key_legacy_reply",
                ),
            )
            coEvery { postingService.healLegacyReplyRoot(any()) } answers {
                firstArg<blue.catbird.domain.model.ReplyRef>().copy(
                    rootUri = "at://did:plc:bob/app.bsky.feed.post/root",
                    rootCid = "cid_root",
                )
            }
            val drafts = mutableListOf<DraftPost>()
            coEvery { postingService.createPost(capture(drafts), any(), any(), any()) } returns
                Result.success("at://did:plc:alice/app.bsky.feed.post/new")

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            val sent = drafts.single().replyTo!!
            assertEquals(parentUri, sent.parentUri)
            assertEquals("at://did:plc:bob/app.bsky.feed.post/root", sent.rootUri)
            assertEquals("cid_root", sent.rootCid)
        }

    @Test
    fun testRetryableFailurePersistsSanitizedPlainLanguageError() =
        runTest(testDispatcher) {
            val actionId = outboxManager.enqueuePost(DraftPost(text = "Retryable failure post"), "did:plc:alice")
            advanceUntilIdle()

            coEvery { postingService.createPost(any(), any(), any(), any()) } returns
                Result.failure(IOException("java.net.SocketTimeoutException: failed to connect to bsky.social/1.2.3.4"))

            fakeNetworkMonitor.setOnline(true)
            outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            val stored = outboxDao.getActionById(actionId)
            assertNotNull(stored)
            assertEquals(OutboxStatus.FAILED_RETRYABLE, stored!!.status)
            assertNotNull(stored.errorMessage)
            assertFalse(stored.errorMessage!!.contains("SocketTimeoutException"))
            assertFalse(stored.errorMessage!!.contains("1.2.3.4"))
        }

    @Test
    fun testSessionExpiredFailureMarksTerminalWithPlainLanguageMessage() =
        runTest(testDispatcher) {
            val actionId = outboxManager.enqueuePost(DraftPost(text = "Auth expired post"), "did:plc:alice")
            advanceUntilIdle()

            coEvery { postingService.createPost(any(), any(), any(), any()) } returns
                Result.failure(
                    blue.catbird.petrel.auth.gateway.GatewayException
                        .SessionExpired(),
                )

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.failedTerminal)
            val stored = outboxDao.getActionById(actionId)
            assertNotNull(stored)
            assertEquals(OutboxStatus.FAILED_TERMINAL, stored!!.status)
            assertEquals("Your session expired. Please sign in again to continue.", stored.errorMessage)
        }

    @Test
    fun testDrainAbortsWhenOwnerDidDiffersFromActiveAccount() =
        runTest(testDispatcher) {
            // Queue action owned by alice, then switch active session to bob before drain.
            val payload =
                json.encodeToString(
                    InteractionOutboxPayload(
                        postUri = "at://did:plc:carol/app.bsky.feed.post/1",
                        postCid = "cid1",
                    ),
                )
            outboxDao.insertAction(
                OutboxEntity(
                    id = "alice_like",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = payload,
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "key_alice_like",
                ),
            )
            every { sessionManager.getSession() } returns
                SessionData(
                    did = "did:plc:bob",
                    accessToken = "bob-token",
                    refreshToken = "bob-refresh",
                    gatewaySessionId = "gw-bob",
                    email = "bob@example.com",
                    handle = "bob.bsky.social",
                )

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(0, result.totalProcessed)
            assertEquals(0, result.succeeded)
            assertEquals(OutboxStatus.PENDING, outboxDao.getActionById("alice_like")?.status)
            io.mockk.coVerify(exactly = 0) { postInteractionService.like(any(), any()) }
        }
}

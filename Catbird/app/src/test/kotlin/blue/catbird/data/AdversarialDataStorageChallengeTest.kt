package blue.catbird.data

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.local.entities.toEntity
import blue.catbird.data.outbox.InteractionOutboxPayload
import blue.catbird.data.outbox.OutboxManagerImpl
import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.data.repository.FeedRepositoryImpl
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedState
import blue.catbird.domain.model.ThreadSliceKind
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.network.NetworkMonitor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyFeedGetTimelineOutput
import blue.catbird.petrel.generated.getTimeline
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.posting.PostingService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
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

/**
 * Adversarial and empirical stress tests for:
 * 1. Feed SWR & Cache Invalidation
 * 2. Outbox Resiliency & Idempotency
 * 3. Multi-Account Isolation
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class AdversarialDataStorageChallengeTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var appScope: CoroutineScope
    private lateinit var db: AppDatabase
    private lateinit var cachedPostDao: CachedPostDao
    private lateinit var feedCursorDao: FeedCursorDao
    private lateinit var outboxDao: OutboxDao
    private lateinit var fakeNetworkMonitor: FakeNetworkMonitor
    private lateinit var sessionManager: SessionManager
    private lateinit var postingService: PostingService
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var mlsMessageProcessor: MLSMessageProcessor
    private lateinit var outboxManager: OutboxManagerImpl
    private lateinit var atProtoClient: ATProtoClient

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
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetTimelineKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetFeedKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetAuthorFeedKt")

        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.buildInMemoryDatabase(context)
        cachedPostDao = db.cachedPostDao()
        feedCursorDao = db.feedCursorDao()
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
        atProtoClient = mockk(relaxed = true)
        every { atProtoClient.getDid() } returns "did:plc:alice"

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

    private fun createDummyPost(
        uri: String,
        cid: String = "cid_$uri",
        authorDid: String = "did:plc:alice",
        text: String = "Post text $uri",
        likeCount: Int = 0,
        isLiked: Boolean = false,
    ): FeedPost {
        return FeedPost(
            uri = uri,
            cid = cid,
            author = FeedAuthor(authorDid, "$authorDid.handle", "User $authorDid", null),
            text = text,
            indexedAt = "2026-08-24T00:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = likeCount,
            quoteCount = 0,
            isLiked = isLiked,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = null,
            parentPost = null,
            rootPost = null,
            sliceKind = ThreadSliceKind.SINGLE,
        )
    }

    // =========================================================================
    // 1. Feed SWR & Cache Invalidation
    // =========================================================================

    @Test
    fun `Feed SWR - cold start with network down renders cached posts without crash or error screen`() =
        runTest(testDispatcher) {
            every { atProtoClient.getDid() } returns "did:plc:alice"
            val cachedPosts =
                (0 until 5).map { i ->
                    createDummyPost("at://cached/post_$i").toEntity("timeline", "did:plc:alice", position = i)
                }
            cachedPostDao.insertPosts(cachedPosts)

            // Mock network failure
            coEvery {
                atProtoClient.app.bsky.feed
                    .getTimeline(any())
            } throws RuntimeException("Network down: connection refused")

            val feedSourceFactory =
                blue.catbird.data.feed.FeedSourceFactory(
                    client = atProtoClient,
                    preferencesRepository = io.mockk.mockk(relaxed = true),
                    settingsRepository = io.mockk.mockk(relaxed = true),
                )
            val repo =
                FeedRepositoryImpl(
                    atProtoClient = atProtoClient,
                    cachedPostDao = cachedPostDao,
                    feedCursorDao = feedCursorDao,
                    preferencesRepository = io.mockk.mockk(relaxed = true),
                    feedSourceFactory = feedSourceFactory,
                )
            val emissions = repo.getTimeline().toList()

            // Should emit cached posts and NOT emit an Error state that replaces cached content
            assertEquals(1, emissions.size)
            assertTrue(emissions[0] is FeedState.Success)
            val success = emissions[0] as FeedState.Success
            assertEquals(5, success.posts.size)
            assertEquals("at://cached/post_0", success.posts[0].uri)
            assertEquals("at://cached/post_4", success.posts[4].uri)
        }

    @Test
    fun `Feed SWR - fresh network posts cleanly replace cached initial page without duplicate key collisions`() =
        runTest(testDispatcher) {
            // Initial cache contains 3 old posts
            val initialCached =
                (0 until 3).map { i ->
                    createDummyPost("at://old/post_$i").toEntity("timeline", "did:plc:alice", position = i)
                }
            cachedPostDao.insertPosts(initialCached)
            assertEquals(3, cachedPostDao.getFeedPosts("timeline", "did:plc:alice").size)

            // Network returns 4 fresh posts (with one overlapping URI)
            coEvery {
                atProtoClient.app.bsky.feed
                    .getTimeline(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyFeedGetTimelineOutput(
                            feed = emptyList(), // mapFeedPage will produce empty domain list unless mapped
                            cursor = "cur_page_1",
                        ),
                )

            // Directly test replaceFeed atomic semantics
            val freshPosts =
                listOf(
                    createDummyPost("at://fresh/post_0").toEntity("timeline", "did:plc:alice", position = 0),
                    createDummyPost("at://old/post_0").toEntity("timeline", "did:plc:alice", position = 1),
                    createDummyPost("at://fresh/post_2").toEntity("timeline", "did:plc:alice", position = 2),
                )
            cachedPostDao.replaceFeed("timeline", "did:plc:alice", freshPosts)

            val updatedCache = cachedPostDao.getFeedPosts("timeline", "did:plc:alice")
            assertEquals(3, updatedCache.size)
            assertEquals(listOf("at://fresh/post_0", "at://old/post_0", "at://fresh/post_2"), updatedCache.map { it.uri })
            assertEquals(listOf(0, 1, 2), updatedCache.map { it.position })
        }

    @Test
    fun `Feed SWR - subsequent pagination appends cleanly without overwriting earlier pages`() =
        runTest(testDispatcher) {
            // Page 1 (positions 0..2)
            val page1 =
                (0 until 3).map { i ->
                    createDummyPost("at://page1/post_$i").toEntity("timeline", "did:plc:alice", position = i)
                }
            cachedPostDao.replaceFeed("timeline", "did:plc:alice", page1)
            assertEquals(3, cachedPostDao.getPostCount("timeline", "did:plc:alice"))

            // Page 2 appended (positions 3..5)
            val currentCount = cachedPostDao.getPostCount("timeline", "did:plc:alice")
            val page2 =
                (0 until 3).map { i ->
                    createDummyPost("at://page2/post_$i").toEntity("timeline", "did:plc:alice", position = currentCount + i)
                }
            cachedPostDao.insertPosts(page2)

            val allPosts = cachedPostDao.getFeedPosts("timeline", "did:plc:alice", limit = 100)
            assertEquals(6, allPosts.size)
            assertEquals(listOf(0, 1, 2, 3, 4, 5), allPosts.map { it.position })
            assertEquals("at://page1/post_0", allPosts.first().uri)
            assertEquals("at://page2/post_2", allPosts.last().uri)
        }

    // =========================================================================
    // 2. Outbox Resiliency & Idempotency
    // =========================================================================

    @Test
    fun `Outbox - simulated network flapping drains gracefully without action loss`() =
        runTest(testDispatcher) {
            val executedActions = mutableListOf<String>()
            coEvery { postInteractionService.like(any(), any()) } answers {
                val uri = firstArg<String>()
                executedActions.add(uri)
                if (uri == "at://post/flapping_fail") {
                    fakeNetworkMonitor.setOnline(false) // Flap offline mid-drain
                    throw IOException("Network dropped during request")
                }
                Result.success("at://like/$uri")
            }

            val a1 =
                OutboxEntity(
                    id = "a1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("at://post/1", "cid1")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_1",
                )
            val a2 =
                OutboxEntity(
                    id = "a2",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("at://post/flapping_fail", "cid2")),
                    createdAt = 200L,
                    scheduledAt = 200L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_2",
                )
            val a3 =
                OutboxEntity(
                    id = "a3",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("at://post/3", "cid3")),
                    createdAt = 300L,
                    scheduledAt = 300L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_3",
                )
            outboxDao.insertActions(listOf(a1, a2, a3))

            // First connect: a1 succeeds, a2 fails & sets offline, a3 is paused because offline
            fakeNetworkMonitor.setOnline(true)
            val drain1 = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, drain1.succeeded) // a1
            assertEquals(1, drain1.failedRetryable) // a2
            assertNull(outboxDao.getActionById("a1")) // a1 deleted
            assertNotNull(outboxDao.getActionById("a2")) // a2 scheduled for retry
            assertNotNull(outboxDao.getActionById("a3")) // a3 stayed pending

            // Second connect: flap online again, fix failure response
            coEvery { postInteractionService.like(any(), any()) } answers {
                val uri = firstArg<String>()
                executedActions.add(uri)
                Result.success("at://like/$uri")
            }
            // Force a2 schedule to now
            outboxDao.updateRetry("a2", OutboxStatus.PENDING, 0, System.currentTimeMillis(), null)
            fakeNetworkMonitor.setOnline(true)
            val drain2 = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(2, drain2.succeeded) // a2 and a3
            assertEquals(0, outboxDao.getAllActions("did:plc:alice").size)
        }

    @Test
    fun `Outbox - duplicate likes and reposts with 400 DuplicateRecord resolve as successes`() =
        runTest(testDispatcher) {
            // 1. Duplicate like error
            coEvery { postInteractionService.like(any(), any()) } returns
                Result.failure(
                    Exception("HTTP 400 Bad Request: DuplicateRecord - record already exists"),
                )
            // 2. Duplicate repost error
            coEvery { postInteractionService.repost(any(), any()) } returns
                Result.failure(
                    Exception("DuplicateRecord: already exists on server"),
                )

            val likeAction =
                OutboxEntity(
                    id = "dup_like",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("at://target/post", "cid")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_dup_like",
                )
            val repostAction =
                OutboxEntity(
                    id = "dup_repost",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.REPOST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("at://target/post", "cid")),
                    createdAt = 200L,
                    scheduledAt = 200L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_dup_repost",
                )
            outboxDao.insertActions(listOf(likeAction, repostAction))

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            // Both should be resolved as idempotency successes and deleted from queue
            assertEquals(2, result.totalProcessed)
            assertEquals(2, result.succeeded)
            assertEquals(0, result.failedRetryable)
            assertEquals(0, result.failedTerminal)
            assertEquals(0, outboxDao.getAllActions("did:plc:alice").size)
        }

    @Test
    fun `Outbox - 404 RecordNotFound on unlike or unrepost resolves as success`() =
        runTest(testDispatcher) {
            coEvery { postInteractionService.unlike(any()) } returns
                Result.failure(
                    Exception("RecordNotFound: 404 not found"),
                )
            coEvery { postInteractionService.unrepost(any()) } returns
                Result.failure(
                    Exception("HTTP 404 Not Found: record does not exist"),
                )

            val unlikeAction =
                OutboxEntity(
                    id = "del_unlike",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.UNLIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("", "", "at://like/1")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_un_1",
                )
            val unrepostAction =
                OutboxEntity(
                    id = "del_unrepost",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.UNREPOST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("", "", "at://repost/1")),
                    createdAt = 200L,
                    scheduledAt = 200L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_un_2",
                )
            outboxDao.insertActions(listOf(unlikeAction, unrepostAction))

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(2, result.succeeded)
            assertEquals(0, outboxDao.getAllActions("did:plc:alice").size)
        }

    @Test
    fun `Outbox - exponential backoff increments schedule and marks FAILED_TERMINAL at max retries`() =
        runTest(testDispatcher) {
            coEvery { postingService.createPost(any(), any(), any()) } returns
                Result.failure(
                    IOException("SocketTimeoutException: connection timed out"),
                )

            val now = System.currentTimeMillis()
            val action =
                OutboxEntity(
                    id = "backoff_test",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(PostOutboxPayload("Testing backoff")),
                    createdAt = now,
                    scheduledAt = now,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "key_bo",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)

            // Attempt 1: retryCount becomes 1, backoff = 1000 * 2^1 = 2000ms
            outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()
            var updated = outboxDao.getActionById("backoff_test")!!
            assertEquals(OutboxStatus.FAILED_RETRYABLE, updated.status)
            assertEquals(1, updated.retryCount)
            assertTrue("ScheduledAt must be >= 2000ms from start", updated.scheduledAt >= now + 2000L)

            // Attempt 2: retryCount becomes 2, backoff = 1000 * 2^2 = 4000ms
            outboxDao.updateRetry("backoff_test", OutboxStatus.PENDING, 1, System.currentTimeMillis(), null)
            outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()
            updated = outboxDao.getActionById("backoff_test")!!
            assertEquals(2, updated.retryCount)

            // Fast forward to retryCount = 4 (Attempt 5 max retries reached)
            outboxDao.updateRetry("backoff_test", OutboxStatus.PENDING, 4, System.currentTimeMillis(), null)
            val finalResult = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, finalResult.failedTerminal)
            updated = outboxDao.getActionById("backoff_test")!!
            assertEquals(OutboxStatus.FAILED_TERMINAL, updated.status)
        }

    @Test
    fun `Outbox - bad request terminal errors are immediately marked FAILED_TERMINAL`() =
        runTest(testDispatcher) {
            coEvery { postingService.createPost(any(), any(), any()) } returns
                Result.failure(
                    Exception("HTTP 400 Bad Request: InvalidRequest - invalid text encoding"),
                )

            val action =
                OutboxEntity(
                    id = "bad_req_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(PostOutboxPayload("Bad payload")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "key_bad_req",
                )
            outboxDao.insertAction(action)

            fakeNetworkMonitor.setOnline(true)
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.failedTerminal)
            assertEquals(0, result.failedRetryable)
            val entity = outboxDao.getActionById("bad_req_1")!!
            assertEquals(OutboxStatus.FAILED_TERMINAL, entity.status)
        }

    // =========================================================================
    // 3. Multi-Account Isolation
    // =========================================================================

    @Test
    fun `Multi-Account - feed cache and cursors are partitioned strictly by ownerDid`() =
        runTest(testDispatcher) {
            val alicePost = createDummyPost("at://post/shared", authorDid = "did:plc:alice").toEntity("timeline", "did:plc:alice", 0)
            val bobPost = createDummyPost("at://post/shared", authorDid = "did:plc:bob").toEntity("timeline", "did:plc:bob", 0)

            cachedPostDao.insertPosts(listOf(alicePost, bobPost))

            val aliceFeed = cachedPostDao.getFeedPosts("timeline", "did:plc:alice")
            val bobFeed = cachedPostDao.getFeedPosts("timeline", "did:plc:bob")

            assertEquals(1, aliceFeed.size)
            assertEquals("did:plc:alice", aliceFeed[0].authorDid)
            assertEquals(1, bobFeed.size)
            assertEquals("did:plc:bob", bobFeed[0].authorDid)

            // Replace Alice's feed does NOT clear Bob's feed
            cachedPostDao.replaceFeed("timeline", "did:plc:alice", emptyList())
            assertEquals(0, cachedPostDao.getFeedPosts("timeline", "did:plc:alice").size)
            assertEquals(1, cachedPostDao.getFeedPosts("timeline", "did:plc:bob").size)
        }

    @Test
    fun `Multi-Account - outbox queue and pending count are strictly partitioned by ownerDid`() =
        runTest(testDispatcher) {
            coEvery { postInteractionService.like(any(), any()) } returns Result.success("at://like/ok")

            val aliceAction =
                OutboxEntity(
                    id = "alice_act",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("at://post/1", "cid1")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_alice",
                )
            val bobAction =
                OutboxEntity(
                    id = "bob_act",
                    ownerDid = "did:plc:bob",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = json.encodeToString(InteractionOutboxPayload("at://post/2", "cid2")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_bob",
                )
            outboxDao.insertActions(listOf(aliceAction, bobAction))

            assertEquals(1, outboxDao.observePendingCount("did:plc:alice").first())
            assertEquals(1, outboxDao.observePendingCount("did:plc:bob").first())

            fakeNetworkMonitor.setOnline(true)
            // Drain ONLY Alice's outbox
            val result = outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            assertNull(outboxDao.getActionById("alice_act"))
            assertNotNull(outboxDao.getActionById("bob_act"))

            assertEquals(0, outboxDao.observePendingCount("did:plc:alice").first())
            assertEquals(1, outboxDao.observePendingCount("did:plc:bob").first())
        }
}

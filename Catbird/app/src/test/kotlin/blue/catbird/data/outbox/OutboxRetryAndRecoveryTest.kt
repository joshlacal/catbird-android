package blue.catbird.data.outbox

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.domain.model.AspectRatio
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostImage
import blue.catbird.services.posting.PostingService
import blue.catbird.workers.OutboxDrainWorker
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Stitch insight 772ba35d: scheduled retries, IN_FLIGHT recovery, durable media, ack-lost dedupe. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class OutboxRetryAndRecoveryTest {
    private val owner = "did:plc:alice"
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var appScope: CoroutineScope
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var outboxDao: OutboxDao
    private lateinit var network: OutboxManagerTest.FakeNetworkMonitor
    private lateinit var postingService: PostingService
    private lateinit var mediaStore: OutboxMediaStore
    private val scheduledDelays = mutableListOf<Long>()

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
        }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Room runs suspend DAO calls on its own executor unless told otherwise. That work
        // escapes advanceUntilIdle, so the startup re-arm landed at an arbitrary point in a
        // test. Running queries on the test dispatcher makes every schedule deterministic.
        db =
            Room
                .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .setQueryCoroutineContext(testDispatcher)
                .build()
        outboxDao = db.outboxDao()
        appScope = CoroutineScope(SupervisorJob() + testDispatcher)
        network = OutboxManagerTest.FakeNetworkMonitor(initialOnline = false)
        postingService = mockk()
        mediaStore = OutboxMediaStore(context)
    }

    @After
    fun tearDown() {
        appScope.cancel()
        db.close()
    }

    /** A fresh manager over the same Room database models a process restart. */
    private fun newManager(scope: CoroutineScope = appScope): OutboxManagerImpl {
        val sessionManager = mockk<SessionManager>()
        every { sessionManager.getSession() } returns
            SessionData(
                did = owner,
                accessToken = "t",
                refreshToken = "r",
                gatewaySessionId = "gw",
                email = "alice@example.com",
                handle = "alice.test",
            )
        return OutboxManagerImpl(
            outboxDao = outboxDao,
            networkMonitor = network,
            sessionManager = sessionManager,
            postingService = { postingService },
            postInteractionService = { mockk() },
            mlsMessageProcessor = { mockk() },
            blueskyRepository = { mockk() },
            json = json,
            ioDispatcher = testDispatcher,
            applicationScope = scope,
            retryScheduler = OutboxRetryScheduler { scheduledDelays += it },
            mediaStore = mediaStore,
        )
    }

    private fun postRow(
        id: String,
        status: OutboxStatus,
        payload: PostOutboxPayload,
        lastAttemptAt: Long?,
    ) = OutboxEntity(
        id = id,
        ownerDid = owner,
        actionType = OutboxActionType.CREATE_POST,
        payloadJson = json.encodeToString(payload),
        createdAt = 100L,
        scheduledAt = 100L,
        status = status,
        retryCount = 0,
        idempotencyKey = "key_$id",
        lastAttemptAt = lastAttemptAt,
    )

    @Test
    fun `transient failure schedules a background drain at the backoff time`() =
        runTest(testDispatcher) {
            coEvery { postingService.createPost(any(), any(), any(), any()) } returns
                Result.failure(IOException("ConnectException: failed to connect"))
            outboxDao.insertAction(postRow("t1", OutboxStatus.PENDING, PostOutboxPayload("hi"), null))
            val manager = newManager()
            advanceUntilIdle()
            scheduledDelays.clear()

            network.setOnline(true)
            manager.drainQueue(owner)
            advanceUntilIdle()

            val row = outboxDao.getActionById("t1")!!
            assertEquals(OutboxStatus.FAILED_RETRYABLE, row.status)
            // Before the fix nothing woke the queue until a network transition or new enqueue.
            assertTrue(
                "every drain after the failure waits for the backoff, was $scheduledDelays",
                scheduledDelays.isNotEmpty() &&
                    scheduledDelays.all { it in 1L..OutboxManagerImpl.BASE_BACKOFF_MS * 2 },
            )

            // The scheduled drain (what OutboxDrainWorker runs) sends it once due.
            coEvery { postingService.createPost(any(), any(), any(), any()) } returns Result.success("at://x/p/1")
            outboxDao.updateRetry("t1", OutboxStatus.FAILED_RETRYABLE, 1, System.currentTimeMillis() - 1, "e")
            val result = manager.drainQueue(owner)
            assertEquals(1, result.succeeded)
            assertNull(outboxDao.getActionById("t1"))
        }

    @Test
    fun `offline enqueue arms a network-constrained drain`() =
        runTest(testDispatcher) {
            val manager = newManager()
            advanceUntilIdle()
            scheduledDelays.clear()
            manager.enqueuePost(DraftPost(text = "offline"), owner)
            advanceUntilIdle()
            assertEquals(listOf(0L), scheduledDelays)

            val request = OutboxDrainWorker.buildRequest(1_500L)
            assertEquals(1_500L, request.workSpec.initialDelay)
            assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
            assertEquals(TimeUnit.MILLISECONDS.toMillis(0), OutboxDrainWorker.buildRequest(-5).workSpec.initialDelay)
        }

    @Test
    fun `offline enqueue is not pushed back to an older row's backoff time`() =
        runTest(testDispatcher) {
            // An older action is waiting out a long backoff.
            val farFuture = System.currentTimeMillis() + 240_000L
            outboxDao.insert(
                postRow("old", OutboxStatus.FAILED_RETRYABLE, PostOutboxPayload("old"), lastAttemptAt = 1L)
                    .copy(scheduledAt = farFuture),
            )
            val manager = newManager() // startup re-arm launches, not yet run
            manager.enqueuePost(DraftPost(text = "new"), owner)
            advanceUntilIdle()

            // Whatever the interleaving of the startup re-arm and the offline enqueue, the drain
            // that ends up scheduled (REPLACE: last one wins) is the immediate one.
            assertTrue("expected at least one schedule", scheduledDelays.isNotEmpty())
            assertEquals(0L, scheduledDelays.last())
        }

    @Test
    fun `row stranded in flight by process death is recovered and sent after restart`() =
        runTest(testDispatcher) {
            outboxDao.insertAction(postRow("stuck", OutboxStatus.IN_FLIGHT, PostOutboxPayload("stuck", recordRkey = "3kabc2222222a"), 500L))
            val manager = newManager()
            advanceUntilIdle()
            assertEquals("startup re-arms the drain for the stranded row", listOf(0L), scheduledDelays)
            // Before the fix getPendingActions skipped IN_FLIGHT forever.
            assertEquals(OutboxStatus.IN_FLIGHT, outboxDao.getActionById("stuck")!!.status)

            coEvery { postingService.findExistingPostUri("3kabc2222222a") } returns null
            coEvery { postingService.createPost(any(), any(), any(), "3kabc2222222a") } returns Result.success("at://x/p/stuck")
            network.setOnline(true)
            manager.drainQueue(owner)
            advanceUntilIdle()

            assertNull(outboxDao.getActionById("stuck"))
            coVerify(exactly = 1) { postingService.createPost(any(), any(), any(), "3kabc2222222a") }
        }

    @Test
    fun `send whose ack was lost is not published twice`() =
        runTest(testDispatcher) {
            // Previous process created the record, then died before deleting the row.
            outboxDao.insertAction(postRow("acked", OutboxStatus.IN_FLIGHT, PostOutboxPayload("once", recordRkey = "3kabc3333333a"), 500L))
            coEvery { postingService.findExistingPostUri("3kabc3333333a") } returns "at://$owner/app.bsky.feed.post/3kabc3333333a"
            network.setOnline(true)

            newManager().drainQueue(owner)
            advanceUntilIdle()

            assertNull(outboxDao.getActionById("acked"))
            coVerify(exactly = 0) { postingService.createPost(any(), any(), any(), any()) }
        }

    @Test
    fun `queued image survives cache eviction and restart with its aspect ratio`() =
        runTest(testDispatcher) {
            val cached = File(context.cacheDir, "img_test.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val firstProcess = CoroutineScope(SupervisorJob() + testDispatcher)
            val manager = newManager(firstProcess)
            val actionId =
                manager.enqueuePost(
                    DraftPost(
                        text = "photo",
                        images = listOf(PostImage(Uri.fromFile(cached), "alt", AspectRatio(1200, 800))),
                    ),
                    owner,
                )
            advanceUntilIdle()
            assertTrue(cached.delete()) // system evicts cacheDir
            firstProcess.cancel() // process death

            val sent = mutableListOf<DraftPost>()
            coEvery { postingService.createPost(capture(sent), any(), any(), any()) } returns Result.success("at://x/p/photo")
            network.setOnline(true)
            newManager().drainQueue(owner) // restarted process
            advanceUntilIdle()

            val image = sent.single().images.single()
            val path = image.uri.path!!
            assertTrue("durable copy under filesDir: $path", path.startsWith(context.filesDir.path))
            assertEquals(AspectRatio(1200, 800), image.aspectRatio)
            assertFalse("media cleaned up after success", mediaStore.directoryFor(actionId).exists())
            assertFalse(File(path).exists())
        }

    @Test
    fun `removing a queued post deletes its durable media`() =
        runTest(testDispatcher) {
            val cached = File(context.cacheDir, "img_rm.jpg").apply { writeBytes(byteArrayOf(9, 9)) }
            val manager = newManager()
            val actionId = manager.enqueuePost(DraftPost(text = "x", images = listOf(PostImage(Uri.fromFile(cached)))), owner)
            advanceUntilIdle()
            val dir = mediaStore.directoryFor(actionId)
            assertArrayEquals(byteArrayOf(9, 9), File(dir, "image_0").readBytes())

            manager.removeAction(actionId)
            assertFalse(dir.exists())
        }

    @Test
    fun `legacy payload without new fields still decodes`() {
        val legacy = """{"text":"old","imageUris":["file:///x.jpg"],"imageAltTexts":["a"]}"""
        val payload = json.decodeFromString<PostOutboxPayload>(legacy)
        assertNull(payload.recordRkey)
        assertNull(
            payload
                .toDraftPost()
                .images
                .single()
                .aspectRatio,
        )
    }
}

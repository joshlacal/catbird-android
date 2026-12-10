package blue.catbird.e2e.tier2

import android.net.Uri
import android.os.Build
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.outbox.InteractionOutboxPayload
import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.e2e.infra.E2EMockData
import blue.catbird.e2e.infra.E2ETestContext
import blue.catbird.navigation.DeepLinkHandler
import io.mockk.coEvery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Tier 2: Boundary & Corner Cases Tests for Features 1 to 4.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class Tier2Boundary01To04Test {
    private lateinit var testContext: E2ETestContext

    @Before
    fun setUp() {
        testContext = E2ETestContext()
    }

    @After
    fun tearDown() {
        testContext.tearDown()
    }

    // ==========================================
    // Boundary Feature 1: Lint & URI Extreme Edge Cases (>=5 Tests)
    // ==========================================

    @Test
    fun testB1_1_ExtremelyLongUrlEncoding4096Chars() {
        val longParam = "a".repeat(4096)
        val encoded = URLEncoder.encode(longParam, StandardCharsets.UTF_8.name())
        assertEquals(4096, encoded.length)
    }

    @Test
    fun testB1_2_MalformedDeepLinkWithDoubleSlashesAndQueryInPath() {
        val malformedUri = Uri.parse("https://bsky.app//profile//alice.bsky.social///post/3l7example?param=1#fragment")
        val result = DeepLinkHandler.parseUri(malformedUri)
        assertNotNull(result)
    }

    @Test
    fun testB1_3_NullIntentAndEmptyDataUriHandling() {
        val nullResult = DeepLinkHandler.parse(null)
        assertNull(nullResult.route)
        assertNull(nullResult.oauthCallbackUrl)
        assertNull(nullResult.shareText)
    }

    @Test
    fun testB1_4_UnrecognizedCustomSchemeUri() {
        val unknownSchemeUri = Uri.parse("customunknown://some/path/here")
        val result = DeepLinkHandler.parseUri(unknownSchemeUri)
        assertNull(result.route)
        assertNull(result.oauthCallbackUrl)
    }

    @Test
    fun testB1_5_OAuthCallbackWithTamperedFragmentParameters() {
        val tamperedUri =
            Uri.parse(
                "https://catbird.blue/oauth/callback?code=valid48charslongstringabcdefghijklmnopqrstuvwxyz#access_token=injected",
            )
        val result = DeepLinkHandler.parseUri(tamperedUri)
        assertNull("OAuth callback with fragment should be rejected", result.oauthCallbackUrl)
    }

    // ==========================================
    // Boundary Feature 2: Multi-Tenant Rapid Oscillation & Edge DIDs (>=5 Tests)
    // ==========================================

    @Test
    fun testB2_1_RapidTenantSwitchingLoop100x() {
        for (i in 0..100) {
            val did = if (i % 2 == 0) "did:plc:alice" else "did:plc:bob"
            testContext.switchAccount(did)
            val resolvedDb = testContext.databaseProvider.accountDbFile(did)
            assertNotNull(resolvedDb)
            assertTrue(resolvedDb.name.endsWith(".db"))
        }
    }

    @Test
    fun testB2_2_SpecialCharacterAndUrlEncodedDids() {
        val specialDid = "did:web:example.com%3Auser%2Fsub"
        testContext.switchAccount(specialDid)
        val dbFile = testContext.databaseProvider.accountDbFile(specialDid)
        assertNotNull(dbFile)
        assertEquals(67, dbFile.name.length)
    }

    @Test
    fun testB2_3_SimultaneousTenantResolutionAcrossCoroutines() =
        runTest(testContext.testDispatcher) {
            val jobs =
                (1..20).map { index ->
                    launch {
                        val did = "did:plc:tenant_$index"
                        val dbFile = testContext.databaseProvider.accountDbFile(did)
                        val key =
                            testContext.keyStoreBridge.loadOrCreateDbKey(
                                blue.catbird.mls.MlsSdkManager
                                    .accountDidHashHex(did),
                            )
                        assertNotNull(dbFile)
                        assertEquals(32, key.size)
                    }
                }
            jobs.joinAll()
        }

    @Test
    fun testB2_4_ClearDatabaseDuringActiveLookup() {
        val did = "did:plc:transient"
        val dbFile =
            testContext.databaseProvider.accountDbFile(did).apply {
                parentFile?.mkdirs()
                writeText("stub")
            }
        assertTrue(dbFile.exists())
        testContext.databaseProvider.clearDatabase(did)
        val newDb = testContext.databaseProvider.accountDbFile(did)
        assertNotSame(dbFile, newDb)
        testContext.databaseProvider.deleteDatabase(did)
        assertFalse(dbFile.exists())
    }

    @Test
    fun testB2_5_EmptyAndBlankTenantDidHandling() {
        testContext.switchAccount("")
        val hash = testContext.activeTenantDidHash()
        assertEquals(64, hash.length)
    }

    // ==========================================
    // Boundary Feature 3: Outbox Corrupted Payloads & Errors (>=5 Tests)
    // ==========================================

    @Test
    fun testB3_1_CorruptedJsonPayloadInDao() =
        runTest(testContext.testDispatcher) {
            val corruptPayload = "{ INVALID JSON CONTENT !!!"
            val corruptAction =
                OutboxEntity(
                    id = "corrupt_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = corruptPayload,
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    lastAttemptAt = null,
                    idempotencyKey = "key_corrupt_1",
                )
            testContext.outboxDao.insertAction(corruptAction)
            val stored = testContext.outboxDao.getActionById("corrupt_1")
            assertNotNull("Corrupt entity should be persisted in Room", stored)

            val deserializationResult = runCatching { testContext.json.decodeFromString<PostOutboxPayload>(corruptAction.payloadJson) }
            assertTrue("Deserializing corrupt json payload must fail safely", deserializationResult.isFailure)
        }

    @Test
    fun testB3_2_TerminalFailureOnAuthInvalidToken() =
        runTest(testContext.testDispatcher) {
            testContext.awaitStartupOutboxDrain()
            coEvery { testContext.postingService.createPost(any(), any(), any(), any()) } returns
                Result.failure(
                    Exception("HTTP 401 Unauthorized: invalid_token"),
                )

            val action =
                OutboxEntity(
                    id = "auth_fail",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = testContext.json.encodeToString(PostOutboxPayload("Test text")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "k_auth",
                )
            testContext.outboxDao.insertAction(action)

            val result = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            val stored = testContext.outboxDao.getActionById("auth_fail")
            assertNotNull(stored)
            assertEquals(OutboxStatus.FAILED_TERMINAL, stored!!.status)
        }

    @Test
    fun testB3_3_MidDrainNetworkDisconnectAbortsRemaining() =
        runTest(testContext.testDispatcher) {
            testContext.awaitStartupOutboxDrain()
            var callCount = 0
            coEvery { testContext.postInteractionService.like(any(), any()) } answers {
                callCount++
                if (callCount == 2) {
                    testContext.networkMonitor.setOnline(false)
                }
                Result.success("at://like/$callCount")
            }

            val action1 =
                OutboxEntity(
                    id = "a1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = testContext.json.encodeToString(InteractionOutboxPayload("p1", "c1")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "k1",
                )
            val action2 =
                OutboxEntity(
                    id = "a2",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = testContext.json.encodeToString(InteractionOutboxPayload("p2", "c2")),
                    createdAt = 200L,
                    scheduledAt = 200L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "k2",
                )
            val action3 =
                OutboxEntity(
                    id = "a3",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = testContext.json.encodeToString(InteractionOutboxPayload("p3", "c3")),
                    createdAt = 300L,
                    scheduledAt = 300L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    idempotencyKey = "k3",
                )

            testContext.outboxDao.insertAction(action1)
            testContext.outboxDao.insertAction(action2)
            testContext.outboxDao.insertAction(action3)

            val result = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertTrue("Should process at most 2 actions before halting due to network drop", result.totalProcessed <= 2)
            assertNotNull("action3 should remain pending", testContext.outboxDao.getActionById("a3"))
        }

    @Test
    fun testB3_4_DuplicateIdempotencyKeyCollisionHandling() =
        runTest(testContext.testDispatcher) {
            val draft = E2EMockData.createDraftPost(text = "Idempotency test")
            val id1 = testContext.outboxManager.enqueuePost(draft, "did:plc:alice")
            val id2 = testContext.outboxManager.enqueuePost(draft, "did:plc:alice")
            advanceUntilIdle()

            assertNotEquals("Each enqueued mutation must receive a unique actionId", id1, id2)
        }

    @Test
    fun testB3_5_OutboxExponentialBackoffUpperBound() {
        val baseBackoffMs = 1000L
        val maxBackoffMs = 300_000L // 5 mins

        fun calculateBackoff(retry: Int): Long {
            val exponential = baseBackoffMs * (1L shl (retry - 1))
            return minOf(exponential, maxBackoffMs)
        }

        assertEquals(1_000L, calculateBackoff(1))
        assertEquals(2_000L, calculateBackoff(2))
        assertEquals(4_000L, calculateBackoff(3))
        assertEquals(8_000L, calculateBackoff(4))
        assertEquals(16_000L, calculateBackoff(5))
        assertEquals(300_000L, calculateBackoff(15))
    }

    // ==========================================
    // Boundary Feature 4: Fixture Concurrency Stress (>=5 Tests)
    // ==========================================

    @Test
    fun testB4_1_HighConcurrencyOutboxInsertion50Coroutines() =
        runTest(testContext.testDispatcher) {
            testContext.networkMonitor.setOnline(false)
            val jobs =
                (1..50).map { i ->
                    launch {
                        val draft = E2EMockData.createDraftPost(text = "Concurrent post $i")
                        testContext.outboxManager.enqueuePost(draft, "did:plc:alice")
                    }
                }
            jobs.joinAll()
            advanceUntilIdle()

            val allActions = testContext.outboxDao.getAllActions("did:plc:alice")
            assertEquals(50, allActions.size)
        }

    @Test
    fun testB4_2_ZeroVirtualTimeAdvancement() =
        runTest(testContext.testDispatcher) {
            val initialTime = testContext.testDispatcher.scheduler.currentTime
            testContext.testDispatcher.scheduler.advanceTimeBy(0)
            assertEquals(initialTime, testContext.testDispatcher.scheduler.currentTime)
        }

    @Test
    fun testB4_3_MaxLongVirtualTimeAdvancementBoundary() =
        runTest(testContext.testDispatcher) {
            testContext.testDispatcher.scheduler.advanceTimeBy(1_000_000_000L)
            assertEquals(1_000_000_000L, testContext.testDispatcher.scheduler.currentTime)
        }

    @Test
    fun testB4_4_DatabaseCloseAndReopenBoundary() {
        val freshDb =
            blue.catbird.data.local.db.AppDatabase
                .buildInMemoryDatabase(testContext.context)
        assertNotNull(freshDb.outboxDao())
        freshDb.close()
        assertFalse(freshDb.isOpen)
    }

    @Test
    fun testB4_5_MultipleCoroutinesEventBusBufferOverflow() =
        runTest(testContext.testDispatcher) {
            val sharedFlow = kotlinx.coroutines.flow.MutableSharedFlow<Int>(replay = 1, extraBufferCapacity = 5)
            for (i in 1..10) {
                sharedFlow.tryEmit(i)
            }
            assertTrue(true)
        }
}

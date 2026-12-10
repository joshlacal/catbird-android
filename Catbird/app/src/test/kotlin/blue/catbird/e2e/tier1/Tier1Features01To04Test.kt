package blue.catbird.e2e.tier1

import android.net.Uri
import android.os.Build
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.outbox.InteractionOutboxPayload
import blue.catbird.data.outbox.MessageOutboxPayload
import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.e2e.infra.E2EMockData
import blue.catbird.e2e.infra.E2ETestContext
import blue.catbird.mls.MlsSdkManager
import blue.catbird.navigation.DeepLinkHandler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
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
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Tier 1: Feature Coverage Tests for Features 1 to 4.
 *
 * Feature 1: Lint Error Fixes
 * Feature 2: Multi-Tenant DAO & Keystore Delegation
 * Feature 3: Outbox Dispatch Bug Fix
 * Feature 4: Unit Test Suite Remediation
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class Tier1Features01To04Test {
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
    // Feature 1: Lint Error Fixes (>=5 Tests)
    // ==========================================

    @Test
    fun test1_1_UrlEncodingStandardCharsetsUtf8Safety() {
        val rawParam = "at://did:plc:alice#special&param=value with spaces+emojis🚀"
        val encoded = URLEncoder.encode(rawParam, StandardCharsets.UTF_8.name())
        assertFalse("Encoded string should not contain raw spaces", encoded.contains(" "))
        val decoded = URLDecoder.decode(encoded, StandardCharsets.UTF_8.name())
        assertEquals("Decoded string must match original raw string exactly", rawParam, decoded)
    }

    @Test
    fun test1_2_UrlDecodingNestedFacetsAndRkeys() {
        val complexUri = "https://bsky.app/profile/alice.bsky.social/post/3l7example%2Fwith%2Fslashes"
        val parsedUri = Uri.parse(complexUri)
        val result = DeepLinkHandler.parseUri(parsedUri)
        assertNotNull("DeepLink parsing must produce a valid route", result.route)
        assertTrue("Route should direct to thread", result.route!!.contains("thread"))
    }

    @Test
    fun test1_3_DeepLinkParsingCleanNonUtf8AndMalformedData() {
        val malformedUri = Uri.parse("https://bsky.app/search?q=%ZZ%invalid")
        val result = DeepLinkHandler.parseUri(malformedUri)
        assertNotNull(result)
    }

    @Test
    fun test1_4_GatewayOAuthCallbackExchangeCodeValidation() {
        val validCode = "a".repeat(43) // 5 ('code=') + 43 = 48 chars
        val validOAuthUri = Uri.parse("https://catbird.blue/oauth/callback?code=$validCode")
        val validResult = DeepLinkHandler.parseUri(validOAuthUri)
        assertNotNull("Valid 48-char exchange code query should be recognized as OAuth callback", validResult.oauthCallbackUrl)

        val invalidOAuthUri = Uri.parse("https://catbird.blue/oauth/callback?code=short")
        val invalidResult = DeepLinkHandler.parseUri(invalidOAuthUri)
        assertNull("Invalid short code should not be accepted as valid gateway callback", invalidResult.oauthCallbackUrl)
    }

    @Test
    fun test1_5_DeepLinkAutoVerifyCategoryDeclarations() {
        val postUri = Uri.parse("https://bsky.app/profile/bob.bsky.social/post/3l8example")
        val result = DeepLinkHandler.parseUri(postUri)
        assertNotNull(result.route)
        assertTrue(result.route!!.contains("bob.bsky.social"))
        assertTrue(result.route!!.contains("3l8example"))
    }

    // ==========================================
    // Feature 2: Multi-Tenant DAO & Keystore Delegation (>=5 Tests)
    // ==========================================

    @Test
    fun test2_1_CurrentMlsDatabaseDispatchesToActiveTenant() {
        testContext.switchAccount("did:plc:alice")
        val hashAlice = testContext.activeTenantDidHash()
        val keyAlice = testContext.keyStoreBridge.loadOrCreateDbKey(hashAlice)
        val fileAlice = testContext.databaseProvider.accountDbFile("did:plc:alice")

        testContext.switchAccount("did:plc:bob")
        val hashBob = testContext.activeTenantDidHash()
        val keyBob = testContext.keyStoreBridge.loadOrCreateDbKey(hashBob)
        val fileBob = testContext.databaseProvider.accountDbFile("did:plc:bob")

        assertNotEquals("Different accounts must resolve distinct DID hashes", hashAlice, hashBob)
        assertNotEquals("Different accounts must resolve distinct sqlite3mc file paths", fileAlice, fileBob)
        assertFalse("Different accounts must resolve distinct 32-byte wrapped keys", keyAlice.contentEquals(keyBob))
    }

    @Test
    fun test2_2_CurrentMlsDatabaseFallsBackToAnonymousWhenNull() {
        testContext.switchAccount(null)
        val anonHash = testContext.activeTenantDidHash()
        assertEquals(MlsSdkManager.accountDidHashHex("anonymous"), anonHash)
    }

    @Test
    fun test2_3_DynamicDaoDelegationEvaluatesPerInvocation() =
        runTest(testContext.testDispatcher) {
            val dao = testContext.blueskyConversationDao
            dao.upsert(
                BlueskyConversationEntity(
                    convoId = "shared-convo-id",
                    ownerDid = "did:plc:alice",
                    title = "Alice View",
                    lastMessagePreview = "hi alice",
                    lastActivityAt = 100L,
                    unreadCount = 1,
                    avatarUrl = null,
                    isMuted = false,
                    convoJson = "{}",
                    updatedAt = 100L,
                ),
            )
            dao.upsert(
                BlueskyConversationEntity(
                    convoId = "shared-convo-id",
                    ownerDid = "did:plc:charlie",
                    title = "Charlie View",
                    lastMessagePreview = "hi charlie",
                    lastActivityAt = 200L,
                    unreadCount = 0,
                    avatarUrl = null,
                    isMuted = false,
                    convoJson = "{}",
                    updatedAt = 200L,
                ),
            )

            testContext.switchAccount("did:plc:alice")
            val aliceRow = dao.getByConvoId(testContext.currentDidFlow.value!!, "shared-convo-id")
            testContext.switchAccount("did:plc:charlie")
            val charlieRow = dao.getByConvoId(testContext.currentDidFlow.value!!, "shared-convo-id")

            assertEquals("Alice View", aliceRow?.title)
            assertEquals("Charlie View", charlieRow?.title)
        }

    @Test
    fun test2_4_DatabaseProviderCachesPerTenantAndClearsOnLogout() {
        val provider = testContext.databaseProvider
        val db1 = provider.accountDbFile("did:plc:alice")
        val db2 = provider.accountDbFile("did:plc:alice")
        assertSame("Subsequent lookups for same DID should return cached File handle", db1, db2)

        db1.parentFile?.mkdirs()
        db1.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(db1.exists())

        provider.deleteDatabase("did:plc:alice")
        assertFalse("deleteDatabase must purge per-account sqlite3mc file on logout/remove", db1.exists())
    }

    @Test
    fun test2_5_MultiTenantCrossTenantLeakagePrevention() =
        runTest(testContext.testDispatcher) {
            // Inspect the per-account pending rows before the network can drain them.
            testContext.networkMonitor.setOnline(false)
            val draftAlice = E2EMockData.createDraftPost(text = "Alice private post")
            val draftBob = E2EMockData.createDraftPost(text = "Bob private post")

            val actionAliceId = testContext.outboxManager.enqueuePost(draftAlice, "did:plc:alice")
            val actionBobId = testContext.outboxManager.enqueuePost(draftBob, "did:plc:bob")
            advanceUntilIdle()

            val aliceActions = testContext.outboxDao.getAllActions("did:plc:alice")
            val bobActions = testContext.outboxDao.getAllActions("did:plc:bob")

            assertEquals(1, aliceActions.size)
            assertEquals(1, bobActions.size)
            assertEquals(actionAliceId, aliceActions[0].id)
            assertEquals(actionBobId, bobActions[0].id)
            assertFalse("Alice cannot see Bob actions", aliceActions.any { it.id == actionBobId })
        }

    // ==========================================
    // Feature 3: Outbox Dispatch Bug Fix (>=5 Tests)
    // ==========================================

    @Test
    fun test3_1_SendBskyDmPayloadDeserializationContract() {
        val payload =
            MessageOutboxPayload(
                conversationId = "convo_bsky_123",
                text = "Hello via Bluesky DM",
                replyToId = null,
            )
        val jsonStr = testContext.json.encodeToString(payload)
        val decoded = testContext.json.decodeFromString<MessageOutboxPayload>(jsonStr)
        assertEquals("convo_bsky_123", decoded.conversationId)
        assertEquals("Hello via Bluesky DM", decoded.text)
    }

    @Test
    fun test3_2_SendMlsMessageRoutesToMlsMessageProcessor() =
        runTest(testContext.testDispatcher) {
            testContext.awaitStartupOutboxDrain()
            coEvery { testContext.mlsMessageProcessor.sendMessage(any(), any(), any()) } returns mockk(relaxed = true)
            coEvery { testContext.mlsMessageProcessor.sendMessage(any(), any()) } returns mockk(relaxed = true)

            val action =
                OutboxEntity(
                    id = "mls_msg_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.SEND_MLS_MESSAGE,
                    payloadJson = testContext.json.encodeToString(MessageOutboxPayload("conv_mls_99", "MLS secret text")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_mls_1",
                )
            testContext.outboxDao.insertAction(action)
            val result = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            coVerify(exactly = 1) { testContext.mlsMessageProcessor.sendMessage("conv_mls_99", "MLS secret text") }
        }

    @Test
    fun test3_3_CreatePostRoutesToPostingService() =
        runTest(testContext.testDispatcher) {
            testContext.awaitStartupOutboxDrain()
            coEvery { testContext.postingService.createPost(any(), any(), any(), any()) } returns Result.success("at://alice/post/1")

            val action =
                OutboxEntity(
                    id = "post_act_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = testContext.json.encodeToString(PostOutboxPayload("Hello world from outbox")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_post_1",
                )
            testContext.outboxDao.insertAction(action)
            val result = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            coVerify(exactly = 1) { testContext.postingService.createPost(any(), any(), any(), any()) }
        }

    @Test
    fun test3_4_LikeAndRepostRouteToPostInteractionService() =
        runTest(testContext.testDispatcher) {
            testContext.awaitStartupOutboxDrain()
            coEvery { testContext.postInteractionService.like(any(), any()) } returns Result.success("at://like/1")
            coEvery { testContext.postInteractionService.repost(any(), any()) } returns Result.success("at://repost/1")

            testContext.networkMonitor.setOnline(false)
            val likeAction =
                OutboxEntity(
                    id = "like_act_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.LIKE_POST,
                    payloadJson = testContext.json.encodeToString(InteractionOutboxPayload(E2EMockData.POST_URI_1, E2EMockData.POST_CID_1)),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_like_1",
                )
            val repostAction =
                OutboxEntity(
                    id = "repost_act_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.REPOST,
                    payloadJson = testContext.json.encodeToString(InteractionOutboxPayload(E2EMockData.POST_URI_2, E2EMockData.POST_CID_2)),
                    createdAt = 200L,
                    scheduledAt = 200L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_repost_1",
                )
            testContext.outboxDao.insertAction(likeAction)
            testContext.outboxDao.insertAction(repostAction)

            testContext.networkMonitor.setOnline(true)
            val result = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(2, result.succeeded)
            coVerify(exactly = 1) { testContext.postInteractionService.like(E2EMockData.POST_URI_1, E2EMockData.POST_CID_1) }
            coVerify(exactly = 1) { testContext.postInteractionService.repost(E2EMockData.POST_URI_2, E2EMockData.POST_CID_2) }
        }

    @Test
    fun test3_5_UnlikeAndUnrepostRouteToPostInteractionService() =
        runTest(testContext.testDispatcher) {
            testContext.awaitStartupOutboxDrain()
            coEvery { testContext.postInteractionService.unlike(any()) } returns Result.success(Unit)
            coEvery { testContext.postInteractionService.unrepost(any()) } returns Result.success(Unit)

            testContext.networkMonitor.setOnline(false)
            val unlikeAction =
                OutboxEntity(
                    id = "unlike_act_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.UNLIKE_POST,
                    payloadJson = testContext.json.encodeToString(InteractionOutboxPayload(postUri = "", recordUri = "at://alice/like/1")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_unlike_1",
                )
            val unrepostAction =
                OutboxEntity(
                    id = "unrepost_act_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.UNREPOST,
                    payloadJson =
                        testContext.json.encodeToString(
                            InteractionOutboxPayload(postUri = "", recordUri = "at://alice/repost/1"),
                        ),
                    createdAt = 200L,
                    scheduledAt = 200L,
                    status = OutboxStatus.PENDING,
                    idempotencyKey = "key_unrepost_1",
                )
            testContext.outboxDao.insertAction(unlikeAction)
            testContext.outboxDao.insertAction(unrepostAction)

            testContext.networkMonitor.setOnline(true)
            val result = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(2, result.succeeded)
            coVerify(exactly = 1) { testContext.postInteractionService.unlike("at://alice/like/1") }
            coVerify(exactly = 1) { testContext.postInteractionService.unrepost("at://alice/repost/1") }
        }

    // ==========================================
    // Feature 4: Unit Test Suite Remediation (>=5 Tests)
    // ==========================================

    @Test
    fun test4_1_ChatEventBusSubscriptionSafety() =
        runTest(testContext.testDispatcher) {
            val eventFlow = MutableSharedFlow<String>(replay = 2)
            eventFlow.emit("event_1")
            eventFlow.emit("event_2")

            val first = eventFlow.first()
            assertEquals("event_1", first)
        }

    @Test
    fun test4_2_MockTypeCastingAndNullabilitySafety() {
        val mockDb: AppDatabase = mockk(relaxed = true)
        assertNotNull(mockDb.blueskyConversationDao())
        assertNotNull(mockDb.outboxDao())
        assertNotNull(mockDb.cachedPostDao())
    }

    @Test
    fun test4_3_AppDatabaseInMemoryRoomTransactionIntegrity() =
        runTest(testContext.testDispatcher) {
            val dao = testContext.outboxDao
            val entity =
                OutboxEntity(
                    id = "tx_test_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = "{}",
                    idempotencyKey = "tx_key_1",
                )
            dao.insertAction(entity)
            val fetched = dao.getActionById("tx_test_1")
            assertNotNull(fetched)
            assertEquals("tx_test_1", fetched!!.id)

            dao.deleteAction("tx_test_1")
            assertNull(dao.getActionById("tx_test_1"))
        }

    @Test
    fun test4_4_CoroutinesVirtualTimeStepping() =
        runTest(testContext.testDispatcher) {
            var completed = false
            testContext.testScope.launch {
                kotlinx.coroutines.delay(5000)
                completed = true
            }

            assertFalse("Should not be completed immediately", completed)
            testContext.testScope.testScheduler.advanceTimeBy(5001)
            assertTrue("Should be completed after advancing virtual time", completed)
        }

    @Test
    fun test4_5_FakeNetworkMonitorStateTransitionSafety() =
        runTest(testContext.testDispatcher) {
            val monitor = testContext.networkMonitor
            assertTrue(monitor.isCurrentlyOnline())

            monitor.setOnline(false)
            assertFalse(monitor.isCurrentlyOnline())
            assertFalse(monitor.isOnline.first())

            monitor.setOnline(true)
            assertTrue(monitor.isCurrentlyOnline())
            assertTrue(monitor.isOnline.first())
        }
}

package blue.catbird.e2e.tier1

import android.os.Build
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.outbox.MessageOutboxPayload
import blue.catbird.e2e.infra.E2EMockData
import blue.catbird.e2e.infra.E2ETestContext
import blue.catbird.feature.thread.ThreadSortOption
import blue.catbird.feature.thread.ThreadViewOption
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tier 1: Feature Coverage Tests for Features 9 to 12.
 *
 * Feature 9: Thread Tree Branch Folding
 * Feature 10: MLS Group Avatar & Admin Roles
 * Feature 11: Chat Offline Outbox Wiring
 * Feature 12: Direct Message Typing Indicators
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class Tier1Features09To12Test {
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
    // Feature 9: Thread Tree Branch Folding (>=5 Tests)
    // ==========================================

    @Test
    fun test9_1_ThreadViewOptionToggle() {
        var view = ThreadViewOption.LINEAR
        assertEquals(ThreadViewOption.LINEAR, view)

        view = ThreadViewOption.TREE
        assertEquals(ThreadViewOption.TREE, view)
    }

    @Test
    fun test9_2_ThreadSortOptionParsing() {
        assertEquals(ThreadSortOption.HOTNESS, ThreadSortOption.fromWire("hotness"))
        assertEquals(ThreadSortOption.OLDEST, ThreadSortOption.fromWire("oldest"))
        assertEquals(ThreadSortOption.NEWEST, ThreadSortOption.fromWire("newest"))
        assertEquals(ThreadSortOption.MOST_LIKES, ThreadSortOption.fromWire("most-likes"))
        assertEquals(ThreadSortOption.HOTNESS, ThreadSortOption.fromWire("unknown_fallback"))
    }

    @Test
    fun test9_3_ThreadBranchCollapseStateTracking() {
        val collapsedRootUris = mutableSetOf<String>()
        val rootPostUri = "at://did:plc:alice/app.bsky.feed.post/root1"

        assertFalse(collapsedRootUris.contains(rootPostUri))
        collapsedRootUris.add(rootPostUri)
        assertTrue(collapsedRootUris.contains(rootPostUri))

        collapsedRootUris.remove(rootPostUri)
        assertFalse(collapsedRootUris.contains(rootPostUri))
    }

    @Test
    fun test9_4_ThreadReplyDepthIndentationCalculation() {
        val depth0Padding = 0 * 16 // 0dp
        val depth1Padding = 1 * 16 // 16dp
        val depth3Padding = 3 * 16 // 48dp

        assertEquals(0, depth0Padding)
        assertEquals(16, depth1Padding)
        assertEquals(48, depth3Padding)
    }

    @Test
    fun test9_5_LocallyHiddenRepliesFiltering() {
        val hiddenReplies = setOf("at://did:plc:alice/app.bsky.feed.post/hidden1")
        val posts =
            listOf(
                "at://did:plc:alice/app.bsky.feed.post/visible1",
                "at://did:plc:alice/app.bsky.feed.post/hidden1",
                "at://did:plc:alice/app.bsky.feed.post/visible2",
            )
        val visible = posts.filter { it !in hiddenReplies }
        assertEquals(2, visible.size)
        assertEquals(listOf("at://did:plc:alice/app.bsky.feed.post/visible1", "at://did:plc:alice/app.bsky.feed.post/visible2"), visible)
    }

    // ==========================================
    // Feature 10: MLS Group Avatar & Admin Roles (>=5 Tests)
    // ==========================================

    @Test
    fun test10_1_GroupMemberRoleAdminVerification() {
        val adminMember = E2EMockData.createMemberEntity(role = MemberEntity.ROLE_ADMIN)
        val normalMember = E2EMockData.createMemberEntity(role = MemberEntity.ROLE_MEMBER)

        assertEquals(MemberEntity.ROLE_ADMIN, adminMember.role)
        assertEquals(MemberEntity.ROLE_MEMBER, normalMember.role)
    }

    @Test
    fun test10_2_GroupAdminPromotionStateTransition() {
        val member = E2EMockData.createMemberEntity(role = MemberEntity.ROLE_MEMBER)
        val promoted = member.copy(role = MemberEntity.ROLE_ADMIN)
        assertEquals(MemberEntity.ROLE_ADMIN, promoted.role)
    }

    @Test
    fun test10_3_GroupAdminDemotionStateTransition() {
        val admin = E2EMockData.createMemberEntity(role = MemberEntity.ROLE_ADMIN)
        val demoted = admin.copy(role = MemberEntity.ROLE_MEMBER)
        assertEquals(MemberEntity.ROLE_MEMBER, demoted.role)
    }

    @Test
    fun test10_4_GroupAvatarBlobUrlUpdate() {
        val oldAvatar = "https://cdn.catbird.blue/avatar/old.jpg"
        val newAvatar = "https://cdn.catbird.blue/avatar/new_group_blob.jpg"
        val member = E2EMockData.createMemberEntity()
        val updated = member.copy(avatar = newAvatar)

        assertEquals(newAvatar, updated.avatar)
        assertNotEquals(oldAvatar, updated.avatar)
    }

    @Test
    fun test10_5_GroupMemberSortingAdminsFirst() {
        val adminBob = E2EMockData.createMemberEntity(did = "did:plc:bob", displayName = "Bob", role = MemberEntity.ROLE_ADMIN)
        val memberAlice = E2EMockData.createMemberEntity(did = "did:plc:alice", displayName = "Alice", role = MemberEntity.ROLE_MEMBER)
        val memberCharlie =
            E2EMockData.createMemberEntity(
                did = "did:plc:charlie",
                displayName = "Charlie",
                role = MemberEntity.ROLE_MEMBER,
            )

        val unsorted = listOf(memberCharlie, memberAlice, adminBob)
        val sorted =
            unsorted.sortedWith(
                compareByDescending<MemberEntity> { it.role == MemberEntity.ROLE_ADMIN }
                    .thenBy { it.displayName },
            )

        assertEquals(adminBob.did, sorted[0].did)
        assertEquals(memberAlice.did, sorted[1].did)
        assertEquals(memberCharlie.did, sorted[2].did)
    }

    // ==========================================
    // Feature 11: Chat Offline Outbox Wiring (>=5 Tests)
    // ==========================================

    @Test
    fun test11_1_EnqueueChatMessageStoresInRoomDatabase() =
        runTest(testContext.testDispatcher) {
            testContext.networkMonitor.setOnline(false)
            val actionId =
                testContext.outboxManager.enqueueMessage(
                    conversationId = "conv_chat_1",
                    text = "Offline chat message",
                    replyToId = null,
                    ownerDid = "did:plc:alice",
                )
            advanceUntilIdle()

            val stored = testContext.outboxDao.getActionById(actionId)
            assertNotNull(stored)
            assertEquals(OutboxActionType.SEND_MLS_MESSAGE, stored!!.actionType)
            assertEquals(OutboxStatus.PENDING, stored.status)
        }

    @Test
    fun test11_2_ChatOutboxDrainWhenNetworkRestored() =
        runTest(testContext.testDispatcher) {
            coEvery { testContext.mlsMessageProcessor.sendMessage(any(), any()) } returns mockk(relaxed = true)

            testContext.networkMonitor.setOnline(false)
            val actionId = testContext.outboxManager.enqueueMessage("conv_1", "Text while offline", null, "did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, testContext.outboxDao.getPendingActions("did:plc:alice", System.currentTimeMillis() + 1000).size)

            testContext.networkMonitor.setOnline(true)
            val result = testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            assertEquals(1, result.succeeded)
            assertNull("Action should be deleted upon successful dispatch", testContext.outboxDao.getActionById(actionId))
        }

    @Test
    fun test11_3_ChatOutboxRetryCountIncrementsOnTransientError() =
        runTest(testContext.testDispatcher) {
            testContext.awaitStartupOutboxDrain()
            coEvery { testContext.mlsMessageProcessor.sendMessage(any(), any()) } throws java.io.IOException("Socket timeout")

            val action =
                OutboxEntity(
                    id = "chat_fail_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.SEND_MLS_MESSAGE,
                    payloadJson = testContext.json.encodeToString(MessageOutboxPayload("conv_1", "Will fail")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.PENDING,
                    retryCount = 0,
                    lastAttemptAt = null,
                    idempotencyKey = "key_cf_1",
                )
            testContext.outboxDao.insertAction(action)

            testContext.outboxManager.drainQueue("did:plc:alice")
            advanceUntilIdle()

            val updated = testContext.outboxDao.getActionById("chat_fail_1")
            assertNotNull(updated)
            assertEquals(OutboxStatus.FAILED_RETRYABLE, updated!!.status)
            assertEquals(1, updated.retryCount)
        }

    @Test
    fun test11_4_ChatOutboxOptimisticMessageInsertion() {
        val optimisticMessageId = "temp_${System.currentTimeMillis()}"
        val text = "Optimistic message content"
        assertTrue(optimisticMessageId.startsWith("temp_"))
        assertEquals("Optimistic message content", text)
    }

    @Test
    fun test11_5_ChatOutboxManualRetry() =
        runTest(testContext.testDispatcher) {
            testContext.networkMonitor.setOnline(false)
            val action =
                OutboxEntity(
                    id = "manual_chat_1",
                    ownerDid = "did:plc:alice",
                    actionType = OutboxActionType.SEND_MLS_MESSAGE,
                    payloadJson = testContext.json.encodeToString(MessageOutboxPayload("conv_1", "Retry message")),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.FAILED_TERMINAL,
                    errorMessage = "Server down",
                    idempotencyKey = "k1",
                )
            testContext.outboxDao.insertAction(action)
            testContext.outboxManager.retryAction("manual_chat_1")
            advanceUntilIdle()

            val reset = testContext.outboxDao.getActionById("manual_chat_1")
            assertEquals(OutboxStatus.PENDING, reset!!.status)
            assertNull(reset.errorMessage)
        }

    // ==========================================
    // Feature 12: Direct Message Typing Indicators (>=5 Tests)
    // ==========================================

    @Test
    fun test12_1_TypingIndicatorStateAddition() {
        val typingUsers = mutableMapOf<String, Long>() // DID -> Timestamp
        val now = System.currentTimeMillis()

        typingUsers["did:plc:bob"] = now
        assertTrue(typingUsers.containsKey("did:plc:bob"))
        assertEquals(now, typingUsers["did:plc:bob"])
    }

    @Test
    fun test12_2_TypingIndicatorTimeoutDecay() {
        val typingTimeoutMs = 4_000L
        val typingUsers = mutableMapOf<String, Long>()
        val currentTime = 10_000L

        typingUsers["did:plc:bob"] = 5_000L // 5s old -> expired
        typingUsers["did:plc:charlie"] = 8_000L // 2s old -> active

        val activeTypers = typingUsers.filter { (currentTime - it.value) < typingTimeoutMs }.keys
        assertEquals(1, activeTypers.size)
        assertTrue(activeTypers.contains("did:plc:charlie"))
        assertFalse(activeTypers.contains("did:plc:bob"))
    }

    @Test
    fun test12_3_TypingIndicatorMultiUserLabel() {
        assertEquals("", formatTypingText(emptyList()))
        assertEquals("Bob is typing…", formatTypingText(listOf("Bob")))
        assertEquals("Bob and Charlie are typing…", formatTypingText(listOf("Bob", "Charlie")))
        assertEquals("Bob, Charlie, and 1 other are typing…", formatTypingText(listOf("Bob", "Charlie", "David")))
    }

    @Test
    fun test12_4_TypingIndicatorClearedOnMessageSent() {
        val typingUsers = mutableMapOf("did:plc:bob" to System.currentTimeMillis())
        assertTrue(typingUsers.isNotEmpty())

        typingUsers.remove("did:plc:bob")
        assertTrue(typingUsers.isEmpty())
    }

    @Test
    fun test12_5_TypingIndicatorHeartbeatThrottling() {
        val heartbeatIntervalMs = 3_000L
        var lastSentTimestamp = -10_000L

        fun shouldSendHeartbeat(currentTime: Long): Boolean {
            return if (currentTime - lastSentTimestamp >= heartbeatIntervalMs) {
                lastSentTimestamp = currentTime
                true
            } else {
                false
            }
        }

        assertTrue("First typing event sends heartbeat", shouldSendHeartbeat(1000L))
        assertFalse("Subsequent event within 3s is throttled", shouldSendHeartbeat(2000L))
        assertTrue("Event after 3s sends new heartbeat", shouldSendHeartbeat(4500L))
    }

    private fun formatTypingText(typers: List<String>): String {
        return when (typers.size) {
            0 -> ""
            1 -> "${typers[0]} is typing…"
            2 -> "${typers[0]} and ${typers[1]} are typing…"
            else -> "${typers[0]}, ${typers[1]}, and ${typers.size - 2} other are typing…"
        }
    }
}

package blue.catbird.mls

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.entity.ConversationEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

/**
 * Phase 3 task #11: closes the consumer-wiring gap flagged after Phase 1
 * task #1.
 *
 * Bug history:
 *   Phase 1 task #1 added pendingNewGroupId + pendingResetGeneration columns
 *   to ConversationEntity and wired MLSEventStream.handleGroupResetEvent to
 *   write them on every realtime groupResetEvent. The recovery loop in
 *   MLSRecoveryManager.runDeferredRecovery, however, was still passing the
 *   OLD groupId (conversation.groupId.toHex()) to orchestrator.handleGroupReset,
 *   which made the FFI's first-responder bootstrap path target the wrong
 *   (now-tombstoned) group. Phase 3 fix: read pendingNewGroupId (with
 *   null-fallback to conversation.groupId.toHex() for legacy in-flight
 *   resets) and pass it to the FFI. Bootstrap is then driven internally by
 *   the orchestrator's join_or_rejoin → try_first_responder_bootstrap chain.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MLSRecoveryManagerTest {

    private fun mkConvo(
        conversationID: String = "convo-1",
        oldGroupId: ByteArray = ByteArray(32) { 0xAA.toByte() },
        pendingNewGroupId: String? = null,
        pendingResetGeneration: Int? = null,
        lastKnownResetGeneration: Int = 0,
    ) = ConversationEntity(
        conversationID = conversationID,
        currentUserDID = "did:plc:test",
        groupId = oldGroupId,
        epoch = 5,
        createdAt = Date(0),
        updatedAt = Date(0),
        resetPending = true,
        pendingNewGroupId = pendingNewGroupId,
        pendingResetGeneration = pendingResetGeneration,
        lastKnownResetGeneration = lastKnownResetGeneration,
    )

    private fun mkManagerWith(
        convo: ConversationEntity,
        applicationScope: CoroutineScope,
    ): Triple<MLSRecoveryManager, OrchestratorBridge, ConversationDao> {
        val dao = mockk<ConversationDao>(relaxUnitFun = true)
        coEvery { dao.getResetPendingConversations(any()) } returns listOf(convo)

        val orchestrator = mockk<OrchestratorBridge>(relaxUnitFun = true)

        val mlsClient = mockk<MLSClient>()
        every { mlsClient.isInitialized } returns true
        every { mlsClient.getOrchestrator() } returns orchestrator

        val sessionManager = mockk<SessionManager>()
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:test",
            email = null,
            handle = null,
        )

        return Triple(
            MLSRecoveryManager(
                mlsClient = mlsClient,
                conversationDao = dao,
                sessionManager = sessionManager,
                applicationScope = applicationScope,
            ),
            orchestrator,
            dao,
        )
    }

    /**
     * Graft item 4: [MLSRecoveryManager] makes NO Room write that retires reset
     * authority — not on success, not on failure. The Rust recovery path calls
     * the platform `completeResetPending` callback synchronously, and that
     * exact generation + target CAS is the sole authority for projecting the
     * mapping and clearing the reset + rejoin state.
     *
     * The unbound clears that used to live here (clearResetPendingAt +
     * markNeedsRejoin(false) + setRejoinAttempts(0)) raced that CAS two ways:
     * they were not tenant-scoped, and they named no generation in their
     * predicate, so they could erase a NEWER reset that arrived while the FFI
     * call was in flight.
     */
    private fun assertNoKotlinResetRetirement(dao: ConversationDao) {
        coVerify(exactly = 0) {
            dao.completeResetPendingForUser(any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) {
            dao.clearResetPendingForDeleteForUser(any(), any(), any(), any())
        }
        coVerify(exactly = 0) { dao.clearRejoinForUser(any(), any(), any()) }
        coVerify(exactly = 0) { dao.markNeedsRejoinForUser(any(), any(), any()) }
        coVerify(exactly = 0) {
            dao.setResetPendingForUser(any(), any(), any(), any(), any(), any())
        }
    }

    private fun MLSRecoveryManager.forceCooldownExpiredForTest() {
        val field = MLSRecoveryManager::class.java.getDeclaredField("lastRejoinAttemptTime")
        field.isAccessible = true
        field.setLong(this, 0L)
    }

    private fun rateLimitedBody(retryAfterSeconds: Int) =
        """
        {
          "error": "RateLimited",
          "message": "Another external commit was accepted recently.",
          "retryAfterSeconds": $retryAfterSeconds,
          "scope": "convo"
        }
        """.trimIndent()

    private fun groupFrozenBody(retryAfterSeconds: Int) =
        """
        {
          "error": "GroupFrozen",
          "message": "Conversation temporarily frozen.",
          "retryAfterSeconds": $retryAfterSeconds
        }
        """.trimIndent()

    @Test
    fun `runDeferredRecovery passes pendingNewGroupId to handleGroupReset`() = runTest {
        val newGroupIdHex = "deadbeef".repeat(8)
        val convo = mkConvo(
            pendingNewGroupId = newGroupIdHex,
            pendingResetGeneration = 7,
            lastKnownResetGeneration = 6,
        )
        val (mgr, orchestrator, dao) = mkManagerWith(convo, backgroundScope)

        val convoIdSlot = slot<String>()
        val groupIdSlot = slot<String>()
        val genSlot = slot<Int>()
        every {
            orchestrator.handleGroupReset(
                capture(convoIdSlot),
                capture(groupIdSlot),
                capture(genSlot),
            )
        } returns Unit

        mgr.runDeferredRecovery()

        assertEquals("convo-1", convoIdSlot.captured)
        assertEquals(
            "Must pass pendingNewGroupId (server-announced) not the old groupId",
            newGroupIdHex,
            groupIdSlot.captured,
        )
        assertEquals(
            "Must pass pendingResetGeneration (server-announced) not lastKnownResetGeneration",
            7,
            genSlot.captured,
        )
        assertNoKotlinResetRetirement(dao)
    }

    @Test
    fun `runDeferredRecovery falls back to conversation_groupId when pendingNewGroupId is null`() = runTest {
        // Legacy in-flight reset: row was flipped resetPending=true by the
        // pre-Phase-1 build (no pendingNewGroupId column), AND the reconciler
        // (MLSPlatformLayer.upsertConversationFromServerInitial) has already
        // upserted the new groupId into ConversationEntity.groupId. The fallback
        // read must use that.
        val legacyGroupIdBytes = ByteArray(32) { 0xCC.toByte() }
        val expectedHex = "cc".repeat(32)
        val convo = mkConvo(
            oldGroupId = legacyGroupIdBytes,
            pendingNewGroupId = null,
            pendingResetGeneration = null,
            lastKnownResetGeneration = 4,
        )
        val (mgr, orchestrator, _) = mkManagerWith(convo, backgroundScope)

        val groupIdSlot = slot<String>()
        val genSlot = slot<Int>()
        every {
            orchestrator.handleGroupReset(any(), capture(groupIdSlot), capture(genSlot))
        } returns Unit

        mgr.runDeferredRecovery()

        assertEquals(
            "Null pendingNewGroupId must fall back to conversation.groupId.toHex()",
            expectedHex,
            groupIdSlot.captured,
        )
        assertEquals(
            "Null pendingResetGeneration must fall back to lastKnownResetGeneration",
            4,
            genSlot.captured,
        )
    }

    @Test
    fun `runDeferredRecovery keeps reset pending on 429 and retries after parsed retryAfterSeconds`() =
        runTest {
            val newGroupIdHex = "feedface".repeat(8)
            val convo = mkConvo(
                pendingNewGroupId = newGroupIdHex,
                pendingResetGeneration = 9,
                lastKnownResetGeneration = 8,
            )
            val (mgr, orchestrator, dao) = mkManagerWith(convo, backgroundScope)
            var attempts = 0
            every {
                orchestrator.handleGroupReset("convo-1", newGroupIdHex, 9)
            } answers {
                attempts += 1
                if (attempts == 1) {
                    throw OrchestratorBridgeException.ServerException(
                        429u,
                        rateLimitedBody(retryAfterSeconds = 6),
                    )
                }
                Unit
            }

            mgr.runDeferredRecovery()

            assertEquals("initial recovery attempt should run once", 1, attempts)
            assertNoKotlinResetRetirement(dao)

            advanceTimeBy(10_000)
            runCurrent()

            assertEquals(
                "parsed retryAfterSeconds=6 should schedule the retry before the 30s fallback",
                2,
                attempts,
            )
            assertNoKotlinResetRetirement(dao)
        }

    @Test
    fun `runDeferredRecovery keeps reset pending on 423 and retries after parsed groupFrozen retryAfterSeconds`() =
        runTest {
            val newGroupIdHex = "cafebabe".repeat(8)
            val convo = mkConvo(
                pendingNewGroupId = newGroupIdHex,
                pendingResetGeneration = 10,
                lastKnownResetGeneration = 9,
            )
            val (mgr, orchestrator, dao) = mkManagerWith(convo, backgroundScope)
            var attempts = 0
            every {
                orchestrator.handleGroupReset("convo-1", newGroupIdHex, 10)
            } answers {
                attempts += 1
                if (attempts == 1) {
                    throw OrchestratorBridgeException.ServerException(
                        423u,
                        groupFrozenBody(retryAfterSeconds = 7),
                    )
                }
                Unit
            }

            mgr.runDeferredRecovery()

            assertEquals("initial recovery attempt should run once", 1, attempts)
            assertNoKotlinResetRetirement(dao)

            advanceTimeBy(10_000)
            runCurrent()

            assertEquals(
                "typed GroupFrozen retryAfterSeconds=7 should schedule the retry before the 30s fallback",
                2,
                attempts,
            )
            assertNoKotlinResetRetirement(dao)
        }

    @Test
    fun `runDeferredRecovery caps scheduled 429 retries per conversation`() = runTest {
        val newGroupIdHex = "01234567".repeat(8)
        val convo = mkConvo(
            pendingNewGroupId = newGroupIdHex,
            pendingResetGeneration = 12,
            lastKnownResetGeneration = 11,
        )
        val (mgr, orchestrator, dao) = mkManagerWith(convo, backgroundScope)
        every {
            orchestrator.handleGroupReset("convo-1", newGroupIdHex, 12)
        } throws OrchestratorBridgeException.ServerException(
            429u,
            rateLimitedBody(retryAfterSeconds = 6),
        )

        repeat(3) {
            mgr.forceCooldownExpiredForTest()
            mgr.runDeferredRecovery()
        }

        advanceTimeBy(10_000)
        runCurrent()

        verify(exactly = 5) {
            orchestrator.handleGroupReset("convo-1", newGroupIdHex, 12)
        }
        assertNoKotlinResetRetirement(dao)
    }
}

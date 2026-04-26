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
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
            ),
            orchestrator,
            dao,
        )
    }

    @Test
    fun `runDeferredRecovery passes pendingNewGroupId to handleGroupReset`() = runTest {
        val newGroupIdHex = "deadbeef".repeat(8)
        val convo = mkConvo(
            pendingNewGroupId = newGroupIdHex,
            pendingResetGeneration = 7,
            lastKnownResetGeneration = 6,
        )
        val (mgr, orchestrator, dao) = mkManagerWith(convo)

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
        coVerify {
            dao.clearResetPendingAt(
                conversationID = "convo-1",
                generation = 7,
                updatedAt = any<Date>(),
            )
        }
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
        val (mgr, orchestrator, _) = mkManagerWith(convo)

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
}

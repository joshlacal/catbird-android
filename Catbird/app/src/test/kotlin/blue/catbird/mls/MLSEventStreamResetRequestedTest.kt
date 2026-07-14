package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.MlsChatResetRequestedEvent
import io.mockk.coVerify
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/**
 * Phase 2.5 spec (`docs/plans/phase-2-5-indirect-funneling.md` §3): when a
 * `resetRequestedEvent` arrives over the realtime stream, the handler MUST:
 *
 * 1. Call `OrchestratorBridge.recordResetRequested(...)` with a non-null
 *    `expectedNewMlsGroupIdHex` (server-supplied if available, else a
 *    Kotlin-minted UUIDv4-style 32-hex-char candidate). This makes Rust's
 *    `ResetPending.new_group_id` agree with what we're about to write
 *    into Room — see the in-code comment block in
 *    [MLSEventStream.handleResetRequestedEvent] for the alignment
 *    invariant.
 * 2. Write `setResetPending(...)` into Room with the SAME candidate id so
 *    [MLSRecoveryManager.runDeferredRecovery] sees the row on the next
 *    sync tick and passes the right new_group_id to
 *    `orchestrator.handleGroupReset(...)` — without the Room write the
 *    Rust state would be flagged but the Android recovery loop would
 *    never fire; without the SAME id, `record_group_reset` would
 *    overwrite Rust's minted candidate with the OLD tombstoned id and
 *    bootstrap would target the wrong group.
 *
 * Mirrors the structural pattern of [MLSEventStreamGroupResetTest]; the
 * body asserts both side effects (FFI + DAO) since Phase 2.5 introduces
 * the Rust-side bridge call that `groupResetEvent` does not have.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MLSEventStreamResetRequestedTest {

    /** UUIDv4-style 32-hex-char id (no hyphens), all lowercase. */
    private val candidateRegex = Regex("^[0-9a-f]{32}$")

    private fun conversation(id: String) = ConversationEntity(
        conversationID = id,
        currentUserDID = "did:plc:test",
        groupId = byteArrayOf(1),
        epoch = 1,
        createdAt = Date(0),
        updatedAt = Date(0),
    )

    private fun sessionManager() = mockk<SessionManager> {
        every { getSession() } returns SessionData(
            "did:plc:test", "access", "refresh", null, null, null,
        )
    }

    @Test
    fun `unowned reset request performs no Rust mutation`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        coEvery { convoDao.getConversationForUser("victim-convo", "did:plc:test") } returns null
        val orchestrator = mockk<OrchestratorBridge>(relaxUnitFun = true)
        val mlsClient = mockk<MLSClient>()
        every { mlsClient.getOrchestrator() } returns orchestrator
        val stream = MLSEventStream(
            mockk(relaxed = true), convoDao, mockk(relaxed = true), mockk(relaxed = true),
            mlsClient, sessionManager(),
        )
        val event = MlsChatResetRequestedEvent(
            "cursor", "victim-convo", "session", 9, "quorum_vote", "event",
            "aabb", null, null,
        )

        val error = runCatching { stream.handleResetRequestedEvent(event) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        verify(exactly = 0) { orchestrator.recordResetRequested(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `resetRequestedEvent without server group id mints same candidate for FFI and Room`() =
        runTest {
            val convoDao = mockk<ConversationDao>(relaxed = true)
            coEvery { convoDao.getConversationForUser("test-convo-id", "did:plc:test") } returns conversation("test-convo-id")
            coEvery { convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any()) } returns 1
            val orchestrator = mockk<OrchestratorBridge>(relaxUnitFun = true)
            val mlsClient = mockk<MLSClient>()
            every { mlsClient.getOrchestrator() } returns orchestrator

            val stream = MLSEventStream(
                atProtoClient = mockk<ATProtoClient>(relaxed = true),
                conversationDao = convoDao,
                reactionDao = mockk<ReactionDao>(relaxed = true),
                syncEngine = mockk<MLSSyncEngine>(relaxed = true),
                mlsClient = mlsClient,
                sessionManager = sessionManager(),
            )

            val event = MlsChatResetRequestedEvent(
                cursor = "cursor-1",
                convoId = "test-convo-id",
                cryptoSessionId = "old-crypto-session-id",
                generation = 7,
                trigger = "quorum_vote",
                requestEventId = "request-event-id-1",
                expectedNewMlsGroupId = null,
                reason = null,
                requestedAt = "2026-04-28T19:55:37Z",
            )

            // Capture the id passed through both call sites so we can assert
            // they're (a) shaped like a 32-lowercase-hex UUIDv4 and (b) equal.
            // The FFI argument is nullable, while the durable DAO tuple is not.
            val ffiCaptures = mutableListOf<String?>()
            val daoCaptures = mutableListOf<String>()

            stream.handleResetRequestedEvent(event)

            // 1. Rust bridge call goes through with a non-null candidate id.
            verify {
                orchestrator.recordResetRequested(
                    convoId = "test-convo-id",
                    cryptoSessionId = "old-crypto-session-id",
                    resetGeneration = 7,
                    trigger = "quorum_vote",
                    requestEventId = "request-event-id-1",
                    expectedNewMlsGroupIdHex = captureNullable(ffiCaptures),
                )
            }

            // 2. Room flag is set with the SAME candidate id (so
            //    MLSRecoveryManager doesn't fall back to the OLD groupId).
            coVerify {
                convoDao.setResetPendingForUser(
                    conversationID = "test-convo-id",
                    userDID = "did:plc:test",
                    pendingNewGroupId = capture(daoCaptures),
                    pendingResetGeneration = 7,
                    pendingResetNotifiedAtMs = any(),
                    updatedAt = any<Date>(),
                )
            }

            val ffiId = ffiCaptures.lastOrNull()
                ?: error("recordResetRequested expected non-null candidate id")
            val daoId = daoCaptures.lastOrNull()
                ?: error("setResetPending expected non-null pendingNewGroupId")
            assertTrue(
                "FFI candidate \"$ffiId\" must be UUIDv4-style 32 lowercase hex",
                candidateRegex.matches(ffiId),
            )
            assertTrue(
                "DAO candidate \"$daoId\" must be UUIDv4-style 32 lowercase hex",
                candidateRegex.matches(daoId),
            )
            assertEquals(
                "FFI and DAO candidates must agree so Rust ResetPending and " +
                    "Kotlin pendingNewGroupId converge on the same bootstrap target",
                ffiId,
                daoId,
            )
        }

    @Test
    fun `resetRequestedEvent forwards server-supplied expectedNewMlsGroupId without minting`() =
        runTest {
            val convoDao = mockk<ConversationDao>(relaxed = true)
            coEvery { convoDao.getConversationForUser("convo-with-server-id", "did:plc:test") } returns conversation("convo-with-server-id")
            coEvery { convoDao.setResetPendingForUser(any(), any(), any(), any(), any(), any()) } returns 1
            val orchestrator = mockk<OrchestratorBridge>(relaxUnitFun = true)
            val mlsClient = mockk<MLSClient>()
            every { mlsClient.getOrchestrator() } returns orchestrator

            val stream = MLSEventStream(
                atProtoClient = mockk<ATProtoClient>(relaxed = true),
                conversationDao = convoDao,
                reactionDao = mockk<ReactionDao>(relaxed = true),
                syncEngine = mockk<MLSSyncEngine>(relaxed = true),
                mlsClient = mlsClient,
                sessionManager = sessionManager(),
            )

            val event = MlsChatResetRequestedEvent(
                cursor = "cursor-2",
                convoId = "convo-with-server-id",
                cryptoSessionId = "another-crypto-session",
                generation = 11,
                trigger = "system_sweep",
                requestEventId = "request-event-id-2",
                expectedNewMlsGroupId = "abcdef0123456789abcdef0123456789",
                reason = null,
                requestedAt = null,
            )

            stream.handleResetRequestedEvent(event)

            verify {
                orchestrator.recordResetRequested(
                    convoId = "convo-with-server-id",
                    cryptoSessionId = "another-crypto-session",
                    resetGeneration = 11,
                    trigger = "system_sweep",
                    requestEventId = "request-event-id-2",
                    expectedNewMlsGroupIdHex = "abcdef0123456789abcdef0123456789",
                )
            }

            coVerify {
                convoDao.setResetPendingForUser(
                    conversationID = "convo-with-server-id",
                    userDID = "did:plc:test",
                    pendingNewGroupId = "abcdef0123456789abcdef0123456789",
                    pendingResetGeneration = 11,
                    pendingResetNotifiedAtMs = any(),
                    updatedAt = any<Date>(),
                )
            }
        }
}

package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import com.atproto.client.ATProtoClient
import com.atproto.client.MlsChatResetRequestedEvent
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.Date

/**
 * Phase 2.5 spec (`docs/plans/phase-2-5-indirect-funneling.md` §3): when a
 * `resetRequestedEvent` arrives over the realtime stream, the handler MUST:
 *
 * 1. Call `OrchestratorBridge.recordResetRequested(...)` so the Rust
 *    orchestrator pre-stages `ResetPending` state and (when no
 *    `expectedNewMlsGroupId` is supplied) mints a fresh client-side
 *    candidate for the race-bootstrap.
 * 2. Write `setResetPending(...)` into Room so
 *    [MLSRecoveryManager.runDeferredRecovery] sees the row on the next
 *    sync tick — without the Room write the Rust state would be flagged
 *    but the Android recovery loop would never fire.
 *
 * Mirrors the structural pattern of [MLSEventStreamGroupResetTest]; the
 * body asserts both side effects (FFI + DAO) since Phase 2.5 introduces
 * the Rust-side bridge call that `groupResetEvent` does not have.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MLSEventStreamResetRequestedTest {

    @Test
    fun `resetRequestedEvent calls recordResetRequested and persists Room flag`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        val orchestrator = mockk<OrchestratorBridge>(relaxUnitFun = true)
        val mlsClient = mockk<MLSClient>()
        every { mlsClient.getOrchestrator() } returns orchestrator

        val stream = MLSEventStream(
            atProtoClient = mockk<ATProtoClient>(relaxed = true),
            conversationDao = convoDao,
            syncEngine = mockk<MLSSyncEngine>(relaxed = true),
            mlsClient = mlsClient,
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

        stream.handleResetRequestedEvent(event)

        // 1. Rust bridge call goes through with the right arguments.
        verify {
            orchestrator.recordResetRequested(
                convoId = "test-convo-id",
                cryptoSessionId = "old-crypto-session-id",
                resetGeneration = 7,
                trigger = "quorum_vote",
                requestEventId = "request-event-id-1",
                expectedNewMlsGroupIdHex = null,
            )
        }

        // 2. Room flag is set so MLSRecoveryManager picks up the row. With
        //    expectedNewMlsGroupId == null we expect pendingNewGroupId == null
        //    and runDeferredRecovery falls back to conversation.groupId.toHex().
        coVerify {
            convoDao.setResetPending(
                conversationID = "test-convo-id",
                resetPending = true,
                pendingNewGroupId = null,
                pendingResetGeneration = 7,
                updatedAt = any<Date>(),
            )
        }
    }

    @Test
    fun `resetRequestedEvent forwards expectedNewMlsGroupId when server supplies it`() = runTest {
        val convoDao = mockk<ConversationDao>(relaxed = true)
        val orchestrator = mockk<OrchestratorBridge>(relaxUnitFun = true)
        val mlsClient = mockk<MLSClient>()
        every { mlsClient.getOrchestrator() } returns orchestrator

        val stream = MLSEventStream(
            atProtoClient = mockk<ATProtoClient>(relaxed = true),
            conversationDao = convoDao,
            syncEngine = mockk<MLSSyncEngine>(relaxed = true),
            mlsClient = mlsClient,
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
            convoDao.setResetPending(
                conversationID = "convo-with-server-id",
                resetPending = true,
                pendingNewGroupId = "abcdef0123456789abcdef0123456789",
                pendingResetGeneration = 11,
                updatedAt = any<Date>(),
            )
        }
    }
}

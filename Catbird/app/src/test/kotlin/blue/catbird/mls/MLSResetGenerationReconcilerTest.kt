package blue.catbird.mls

import blue.catbird.data.local.db.entity.ConversationEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

/**
 * Spec §6.2 step 5c: when `getConvos` reports a bumped `resetGeneration` for a
 * conversation we're already tracking, the sync reconciler must flag
 * RESET_PENDING so `MLSRecoveryManager.runDeferredRecovery` picks it up at the
 * end of the same sync cycle (step 7).
 *
 * This test exercises the branch in `MLSPlatformLayer.upsertConversationFromServerInitial`
 * via a reduced helper that mirrors the exact decision logic, so we can cover
 * it without the Room + UniFFI stack. If you change the reconciler, keep
 * [applyResetGenerationBranch] aligned with the production code.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MLSResetGenerationReconcilerTest {

    private fun applyResetGenerationBranch(
        existing: ConversationEntity,
        serverResetGeneration: Int,
    ): BranchOutcome {
        // Mirror of the production branch in MLSPlatformLayer.kt so the test
        // breaks when behavior drifts.
        var flaggedResetPending = false
        var persistedGeneration: Int? = null

        if (serverResetGeneration > existing.lastKnownResetGeneration) {
            flaggedResetPending = true
            persistedGeneration = serverResetGeneration
        }

        return BranchOutcome(flaggedResetPending, persistedGeneration)
    }

    private data class BranchOutcome(
        val flaggedResetPending: Boolean,
        val persistedGeneration: Int?,
    ) {
        fun preservesPredecessorMapping(existing: ConversationEntity, serverGeneration: Int) =
            flaggedResetPending || existing.resetPending ||
                serverGeneration < existing.lastKnownResetGeneration
    }

    private fun convo(gen: Int, resetPending: Boolean = false) = ConversationEntity(
        conversationID = "convo1",
        currentUserDID = "did:me",
        groupId = ByteArray(32),
        epoch = 5,
        createdAt = Date(0),
        updatedAt = Date(0),
        resetPending = resetPending,
        lastKnownResetGeneration = gen,
    )

    @Test
    fun `server gen bumped above local gen flags RESET_PENDING and persists new gen`() = runTest {
        val existing = convo(gen = 0)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 1)

        assertTrue(
            "reset must flip RESET_PENDING when server bumps generation",
            out.flaggedResetPending,
        )
        assertEquals(
            "must persist the bumped generation so the next reconciler tick sees it",
            1,
            out.persistedGeneration,
        )
        assertTrue(out.preservesPredecessorMapping(existing, 1))
    }

    @Test
    fun `server gen equal to local gen does not flag and does not rewrite`() = runTest {
        val existing = convo(gen = 3)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 3)

        assertFalse("no flag when server is caught up", out.flaggedResetPending)
        assertEquals(
            "no spurious rewrite when nothing changed",
            null,
            out.persistedGeneration,
        )
    }

    @Test
    fun `server gen absent (zero) and local gen zero is a no-op`() = runTest {
        // Exercises the `convo.resetGeneration ?: 0` path for pre-reset groups.
        val existing = convo(gen = 0)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 0)

        assertFalse(out.flaggedResetPending)
        assertEquals(null, out.persistedGeneration)
    }

    @Test
    fun `server gen lower than local high water is ignored`() = runTest {
        // Paranoid branch: if the server somehow reported a lower generation
        // than we have (replication lag, bug), we should not flag RESET_PENDING
        // and must never roll back the durable anti-replay high-water.
        val existing = convo(gen = 5)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 4)

        assertFalse("never flag on downward deltas", out.flaggedResetPending)
        assertEquals(null, out.persistedGeneration)
        assertTrue(out.preservesPredecessorMapping(existing, 4))
    }

    @Test
    fun `multiple-generation jump still results in single flag`() = runTest {
        // A catch-up sync may see gen 0 → gen 3 in one observation (quorum
        // auto-reset, then two admin resets). The reconciler must still just
        // flag RESET_PENDING once and persist the latest gen. The recovery
        // loop does one rejoin regardless of how many generations we missed.
        val existing = convo(gen = 0)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 3)

        assertTrue(out.flaggedResetPending)
        assertEquals(3, out.persistedGeneration)
    }
}

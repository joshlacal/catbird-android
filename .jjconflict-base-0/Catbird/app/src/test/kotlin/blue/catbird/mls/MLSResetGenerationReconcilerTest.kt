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
        val adoptingReset = serverResetGeneration > existing.lastKnownResetGeneration
        val staleServerView = serverResetGeneration < existing.lastKnownResetGeneration

        // Graft item 2: the authority commit advances lastKnownResetGeneration
        // in the SAME statement that publishes the reset. There is no longer a
        // separate `setLastKnownResetGeneration` write, and in particular the
        // high-water mark is never LOWERED from a lagging server view.
        val persistedGeneration = if (adoptingReset) serverResetGeneration else null

        // Graft item 2 / storage.rs:209: the durable conversation-to-group
        // mapping survives until the join lands. Anything other than a settled,
        // equal-generation view is a metadata-only refresh.
        val mappingProjected = !(adoptingReset || existing.resetPending || staleServerView)

        return BranchOutcome(adoptingReset, persistedGeneration, mappingProjected)
    }

    private data class BranchOutcome(
        val flaggedResetPending: Boolean,
        val persistedGeneration: Int?,
        val mappingProjected: Boolean,
    )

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
    fun `server gen lower than local gen (clock skew) never lowers the high-water mark`() =
        runTest {
            // Graft item 2 inverted the old policy here. Previously a lagging
            // server view (replication lag, a paginated stale read) overwrote
            // lastKnownResetGeneration DOWNWARD, which re-armed the reconciler
            // to re-flag a reset it had already adopted and — with the old
            // unconditional writer — repointed groupId at the same time.
            // The high-water mark is monotonic now, and a stale view is
            // metadata-only.
            val existing = convo(gen = 5)
            val out = applyResetGenerationBranch(existing, serverResetGeneration = 4)

            assertFalse("never flag on downward deltas", out.flaggedResetPending)
            assertEquals("never lower the durable high-water mark", null, out.persistedGeneration)
            assertFalse("a stale server view must not project the mapping", out.mappingProjected)
        }

    @Test
    fun `an in-flight reset keeps the predecessor mapping even at an equal generation`() = runTest {
        // storage.rs:209 — the server view names the SUCCESSOR group as soon
        // as the reset is announced, so between markResetPending and the join
        // landing, sync must not project it. completeResetPending's exact
        // generation + target CAS is what moves the mapping.
        val existing = convo(gen = 3, resetPending = true)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 3)

        assertFalse(out.flaggedResetPending)
        assertEquals(null, out.persistedGeneration)
        assertFalse("reset in flight must stay metadata-only", out.mappingProjected)
    }

    @Test
    fun `a settled equal-generation view is the only case that touches the mapping`() = runTest {
        val existing = convo(gen = 3)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 3)

        assertFalse(out.flaggedResetPending)
        assertEquals(null, out.persistedGeneration)
        assertTrue(out.mappingProjected)
    }

    @Test
    fun `adopting a reset stays metadata-only in the same pass`() = runTest {
        // The pass that flags the reset is also the pass that first sees the
        // successor group id. It must publish authority and stop there.
        val existing = convo(gen = 0)
        val out = applyResetGenerationBranch(existing, serverResetGeneration = 2)

        assertTrue(out.flaggedResetPending)
        assertEquals(2, out.persistedGeneration)
        assertFalse(out.mappingProjected)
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

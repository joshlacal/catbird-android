package blue.catbird.mls

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [MLSBlockCoordinator] — block publishes an ATProto block record
 * and then leaves every MLS conversation that shares a member with the
 * blocked DID. Unblock does not rejoin. Reconciliation is idempotent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MLSBlockCoordinatorTest {
    @Test
    fun `block leaves affected conversations`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(
                        ConvoSnapshot("c1", listOf("did:me", "did:bob")),
                        ConvoSnapshot("c2", listOf("did:me", "did:charlie")),
                    ),
                )
            val fakeGraph = FakeGraphBlockPublisher()
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            coord.block("did:bob")

            assertEquals(listOf("did:bob"), fakeGraph.blocked)
            assertEquals(listOf("c1"), fakeMls.leftIds)
        }

    @Test
    fun `block leaves group chat with blocked member when others are present`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(
                        ConvoSnapshot("group1", listOf("did:me", "did:bob", "did:alice")),
                        ConvoSnapshot("group2", listOf("did:me", "did:alice")),
                    ),
                )
            val fakeGraph = FakeGraphBlockPublisher()
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            coord.block("did:bob")

            assertEquals(listOf("group1"), fakeMls.leftIds)
        }

    @Test
    fun `unblock does not rejoin`() =
        runTest {
            val fakeMls = FakeMlsGroupEnumerator(emptyList())
            val fakeGraph = FakeGraphBlockPublisher()
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            coord.unblock("did:bob")

            assertEquals(listOf("did:bob"), fakeGraph.unblocked)
            assertEquals(emptyList<String>(), fakeMls.leftIds)
        }

    @Test
    fun `block publishes before leaving`() =
        runTest {
            val counter = SequenceCounter()
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(ConvoSnapshot("c1", listOf("did:me", "did:bob"))),
                    sequenceCounter = counter,
                )
            val fakeGraph = FakeGraphBlockPublisher(sequenceCounter = counter)
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            coord.block("did:bob")

            // Graph block call happens first (sequence 1), leave follows (sequence 2).
            assertEquals(1, fakeGraph.blockSequence)
            assertEquals(2, fakeMls.firstLeaveSequence)
        }

    @Test
    fun `block with no affected conversations still publishes`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(ConvoSnapshot("c1", listOf("did:me", "did:alice"))),
                )
            val fakeGraph = FakeGraphBlockPublisher()
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            coord.block("did:bob")

            assertEquals(listOf("did:bob"), fakeGraph.blocked)
            assertEquals(emptyList<String>(), fakeMls.leftIds)
        }

    @Test
    fun `leave failure after block does not throw`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(
                        ConvoSnapshot("c1", listOf("did:me", "did:bob")),
                        ConvoSnapshot("c2", listOf("did:me", "did:bob")),
                    ),
                    failOnLeaveIds = setOf("c1"),
                )
            val fakeGraph = FakeGraphBlockPublisher()
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            coord.block("did:bob")

            // block still published; c2 still left despite c1 failing
            assertEquals(listOf("did:bob"), fakeGraph.blocked)
            assertEquals(listOf("c2"), fakeMls.leftIds)
        }

    @Test
    fun `reconcile leaves conversations containing any blocked member`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(
                        ConvoSnapshot("c1", listOf("did:me", "did:bob")),
                        ConvoSnapshot("c2", listOf("did:me", "did:alice")),
                        ConvoSnapshot("c3", listOf("did:me", "did:charlie", "did:bob")),
                    ),
                )
            val fakeGraph =
                FakeGraphBlockPublisher(
                    ownBlocks = setOf("did:bob"),
                )
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            val left = coord.reconcile()

            assertEquals(setOf("c1", "c3"), left.toSet())
            assertEquals(setOf("c1", "c3"), fakeMls.leftIds.toSet())
        }

    @Test
    fun `reconcile is no-op when no blocks`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(ConvoSnapshot("c1", listOf("did:me", "did:alice"))),
                )
            val fakeGraph = FakeGraphBlockPublisher(ownBlocks = emptySet())
            val coord = MLSBlockCoordinator(fakeMls, fakeGraph)

            val left = coord.reconcile()

            assertTrue(left.isEmpty())
            assertTrue(fakeMls.leftIds.isEmpty())
        }

    @Test
    fun `block distinguishes left, leaveRequested, blockedByLastAdmin, and failed`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(
                        ConvoSnapshot("c-left", listOf("did:me", "did:bob")),
                        ConvoSnapshot("c-req", listOf("did:me", "did:bob")),
                        ConvoSnapshot("c-admin", listOf("did:me", "did:bob")),
                        ConvoSnapshot("c-fail", listOf("did:me", "did:bob")),
                    ),
                    failById =
                        mapOf(
                            "c-admin" to IllegalStateException("LastAdminCannotLeave"),
                            "c-fail" to RuntimeException("Network timeout"),
                        ),
                )
            val fakeGraph = FakeGraphBlockPublisher()
            val store = InMemoryPendingBlockLeaveStore()
            val coord =
                MLSBlockCoordinator(fakeMls, fakeGraph).apply {
                    pendingLeaveStore = store
                    leaveOutcomeProvider = { convoId ->
                        when (convoId) {
                            "c-left" -> LeaveConversationOutcome(leftImmediately = true, leaveRequestId = null, rearchivedMessages = 0u)
                            "c-req" -> LeaveConversationOutcome(leftImmediately = false, leaveRequestId = "req-1", rearchivedMessages = 0u)
                            else -> null
                        }
                    }
                }

            val outcome = coord.block("did:bob")

            assertEquals(listOf("c-left"), outcome.left)
            assertEquals(listOf("c-req"), outcome.leaveRequested)
            assertEquals(listOf("c-admin"), outcome.blockedByLastAdmin)
            assertEquals(listOf("c-fail"), outcome.failed.map { it.conversationId })
            assertTrue(outcome.hasPendingOrFailedLeaves)
            assertTrue(outcome.summaryMessage().contains("last admin"))
            // Only unfinished leaves stay persisted for reconcile() retry.
            assertEquals(setOf("c-admin", "c-fail"), store.loadAll().map { it.conversationId }.toSet())
        }

    @Test
    fun `reconcileDetailed retries persisted pending leaves even without graph block hit`() =
        runTest {
            val fakeMls =
                FakeMlsGroupEnumerator(
                    listOf(ConvoSnapshot("c-retry", listOf("did:me", "did:bob"))),
                )
            val fakeGraph = FakeGraphBlockPublisher(ownBlocks = emptySet())
            val store =
                InMemoryPendingBlockLeaveStore().apply {
                    upsert(PendingBlockLeave(conversationId = "c-retry", blockedDid = "did:bob", reason = "failed"))
                }
            val coord =
                MLSBlockCoordinator(fakeMls, fakeGraph).apply {
                    pendingLeaveStore = store
                }

            val outcome = coord.reconcileDetailed()

            assertEquals(listOf("c-retry"), outcome.left)
            assertTrue(store.loadAll().isEmpty())
        }
}

// ── Test fakes ──────────────────────────────────────────────────────────

private class SequenceCounter {
    private var counter = 0

    fun next(): Int {
        counter += 1
        return counter
    }
}

private class FakeMlsGroupEnumerator(
    private val snapshots: List<ConvoSnapshot>,
    private val failOnLeaveIds: Set<String> = emptySet(),
    private val sequenceCounter: SequenceCounter = SequenceCounter(),
    private val failById: Map<String, Throwable> = emptyMap(),
) : MLSGroupEnumerator {
    val leftIds = mutableListOf<String>()
    var firstLeaveSequence: Int = -1

    override suspend fun listConversationSnapshots(): List<ConvoSnapshot> = snapshots

    override suspend fun leaveConversation(convoId: String) {
        failById[convoId]?.let { throw it }
        if (convoId in failOnLeaveIds) {
            throw RuntimeException("Simulated leave failure for $convoId")
        }
        val seq = sequenceCounter.next()
        if (firstLeaveSequence == -1) {
            firstLeaveSequence = seq
        }
        leftIds += convoId
    }
}

private class FakeGraphBlockPublisher(
    private val ownBlocks: Set<String> = emptySet(),
    private val sequenceCounter: SequenceCounter = SequenceCounter(),
) : MLSGraphBlockPublisher {
    val blocked = mutableListOf<String>()
    val unblocked = mutableListOf<String>()
    var blockSequence: Int = -1

    override suspend fun blockUser(did: String) {
        blockSequence = sequenceCounter.next()
        blocked += did
    }

    override suspend fun unblockUser(did: String) {
        unblocked += did
    }

    override suspend fun listOwnBlocks(): Set<String> = ownBlocks
}

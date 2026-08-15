package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber

/**
 * WS-3 stage 1 escalations: `OrchestratorEventCallback.onCredentialBindingWarning`
 * and `onSequencerEquivocation` must never be silent — each logs at error level
 * with all fields and re-broadcasts on the matching
 * [MLSQuarantineObserver] SharedFlow for diagnostics UI, mirroring the WS-5.2
 * storage-failure pattern ([MLSQuarantineObserverStorageFailureTest]).
 */
class MLSQuarantineObserverWs3EventTest {

    private class RecordingTree : Timber.Tree() {
        val entries = mutableListOf<Pair<Int, String>>()
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            synchronized(entries) { entries += priority to message }
        }
    }

    private lateinit var tree: RecordingTree

    @Before
    fun setUp() {
        tree = RecordingTree()
        Timber.plant(tree)
    }

    @After
    fun tearDown() {
        Timber.uproot(tree)
    }

    @Test
    fun `onCredentialBindingWarning logs error with all fields and emits event`() =
        runBlocking {
            val observer = MLSQuarantineObserver(
                conversationDao = mockk<ConversationDao>(relaxed = true),
            )

            // Subscribe BEFORE invoking the callback (replay = 0).
            val subscribed = CompletableDeferred<Unit>()
            val collected = CompletableDeferred<MLSCredentialBindingWarningEvent>()
            val collector = launch(Dispatchers.Default) {
                val event = observer.credentialBindingWarnings
                    .onSubscription { subscribed.complete(Unit) }
                    .first()
                collected.complete(event)
            }
            withTimeout(5_000) { subscribed.await() }

            observer.onCredentialBindingWarning(
                convoId = "convo-1",
                operation = "message",
                expectedDid = "did:plc:alice",
                claimedIdentity = "did:plc:mallory",
                reason = "credential DID does not match key-package owner",
            )

            val event = withTimeout(5_000) { collected.await() }
            collector.cancel()
            assertEquals(
                MLSCredentialBindingWarningEvent(
                    conversationId = "convo-1",
                    operation = "message",
                    expectedDid = "did:plc:alice",
                    claimedIdentity = "did:plc:mallory",
                    reason = "credential DID does not match key-package owner",
                ),
                event,
            )

            val errorLogs = synchronized(tree.entries) {
                tree.entries.filter { it.first == android.util.Log.ERROR }
            }
            assertTrue(
                "expected an error-level log carrying all credential-binding warning fields",
                errorLogs.any { (_, message) ->
                    "convo-1" in message &&
                        "message" in message &&
                        "did:plc:alice" in message &&
                        "did:plc:mallory" in message &&
                        "credential DID does not match key-package owner" in message
                },
            )
        }

    @Test
    fun `onSequencerEquivocation logs error with all fields and emits event`() =
        runBlocking {
            val observer = MLSQuarantineObserver(
                conversationDao = mockk<ConversationDao>(relaxed = true),
            )

            // Subscribe BEFORE invoking the callback (replay = 0).
            val subscribed = CompletableDeferred<Unit>()
            val collected = CompletableDeferred<MLSSequencerEquivocationEvent>()
            val collector = launch(Dispatchers.Default) {
                val event = observer.sequencerEquivocations
                    .onSubscription { subscribed.complete(Unit) }
                    .first()
                collected.complete(event)
            }
            withTimeout(5_000) { subscribed.await() }

            observer.onSequencerEquivocation(
                convoId = "convo-2",
                epoch = 42,
                storedCommitHashHex = "aabb01",
                newCommitHashHex = "ccdd02",
                sequencerDid = "did:web:sequencer",
            )

            val event = withTimeout(5_000) { collected.await() }
            collector.cancel()
            assertEquals(
                MLSSequencerEquivocationEvent(
                    conversationId = "convo-2",
                    epoch = 42,
                    storedCommitHashHex = "aabb01",
                    newCommitHashHex = "ccdd02",
                    sequencerDid = "did:web:sequencer",
                ),
                event,
            )

            val errorLogs = synchronized(tree.entries) {
                tree.entries.filter { it.first == android.util.Log.ERROR }
            }
            assertTrue(
                "expected an error-level log carrying all equivocation fields",
                errorLogs.any { (_, message) ->
                    "convo-2" in message &&
                        "42" in message &&
                        "aabb01" in message &&
                        "ccdd02" in message &&
                        "did:web:sequencer" in message
                },
            )
        }
}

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
 * WS-5.2 escalation: `OrchestratorEventCallback.onRecoveryStorageWriteFailed`
 * must never be silent — it logs at error level with all three fields and
 * re-broadcasts on [MLSQuarantineObserver.storageFailures] for diagnostics UI.
 */
class MLSQuarantineObserverStorageFailureTest {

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
    fun `onRecoveryStorageWriteFailed logs error with all three fields and emits event`() =
        runBlocking {
            val observer = MLSQuarantineObserver(
                conversationDao = mockk<ConversationDao>(relaxed = true),
            )

            // Subscribe BEFORE invoking the callback (replay = 0).
            val subscribed = CompletableDeferred<Unit>()
            val collected = CompletableDeferred<MLSRecoveryStorageFailureEvent>()
            val collector = launch(Dispatchers.Default) {
                val event = observer.storageFailures
                    .onSubscription { subscribed.complete(Unit) }
                    .first()
                collected.complete(event)
            }
            withTimeout(5_000) { subscribed.await() }

            observer.onRecoveryStorageWriteFailed(
                conversationId = "convo-1",
                operation = "mark_needs_rejoin",
                error = "disk full",
            )

            val event = withTimeout(5_000) { collected.await() }
            collector.cancel()
            assertEquals(
                MLSRecoveryStorageFailureEvent(
                    conversationId = "convo-1",
                    operation = "mark_needs_rejoin",
                    error = "disk full",
                ),
                event,
            )

            val errorLogs = synchronized(tree.entries) {
                tree.entries.filter { it.first == android.util.Log.ERROR }
            }
            assertTrue(
                "expected an error-level log carrying conversationId, operation, and error",
                errorLogs.any { (_, message) ->
                    "convo-1" in message && "mark_needs_rejoin" in message && "disk full" in message
                },
            )
        }
}

package blue.catbird.mls

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.math.pow

/**
 * Spec §6: Sync Loop.
 * Runs every 5 seconds (or triggered by SSE event).
 * Fetches conversations, reconciles, syncs messages, runs deferred recovery.
 */
@Singleton
class MLSSyncEngine @Inject constructor(
    private val mlsClient: MLSClient,
    private val recoveryManager: MLSRecoveryManager,
    private val messageProcessor: MLSMessageProcessor,
) {
    companion object {
        const val SYNC_INTERVAL_MS = 5_000L
        const val SYNC_INTERVAL_ACTIVE_MS = 30_000L
        const val CIRCUIT_BREAKER_THRESHOLD = 5
        const val CIRCUIT_BREAKER_BASE_MS = 30_000L
        const val CIRCUIT_BREAKER_MAX_MS = 300_000L
    }

    private val syncMutex = Mutex()
    private var syncJob: Job? = null
    private var consecutiveFailures = 0
    private var lastFailureTime = 0L

    @Volatile
    private var isStreamConnected = false

    /** Update whether the realtime event stream is actively connected. */
    fun setStreamConnected(connected: Boolean) {
        if (isStreamConnected != connected) {
            isStreamConnected = connected
            Timber.d("MLSSyncEngine: stream connected state changed to $connected")
        }
    }

    /** Whether the realtime event stream is actively connected. */
    val isRealtimeStreamConnected: Boolean
        get() = isStreamConnected

    /**
     * Start the periodic sync loop. Call after MLS initialization (spec §2, Phase 7).
     */
    fun start(scope: CoroutineScope) {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (isActive) {
                try {
                    syncWithServer(fullSync = false)
                } catch (e: Exception) {
                    Timber.e(e, "Sync cycle failed")
                }
                val interval = if (isStreamConnected) SYNC_INTERVAL_ACTIVE_MS else SYNC_INTERVAL_MS
                delay(interval)
            }
        }
    }

    fun stop() {
        syncJob?.cancel()
        syncJob = null
    }

    /**
     * Trigger an immediate sync (e.g., from SSE event).
     */
    fun triggerSync(scope: CoroutineScope) {
        scope.launch { syncWithServer(fullSync = false) }
    }

    /**
     * SYNC_WITH_SERVER per spec §6.2.
     */
    suspend fun syncWithServer(fullSync: Boolean = false) {
        if (!syncMutex.tryLock()) {
            Timber.d("Sync already in progress, skipping")
            return
        }

        try {
            if (!mlsClient.isInitialized) return

            // Circuit breaker: exponential backoff after repeated failures
            if (consecutiveFailures >= CIRCUIT_BREAKER_THRESHOLD) {
                val cooldown = min(
                    CIRCUIT_BREAKER_BASE_MS * 2.0.pow(consecutiveFailures - 1).toLong(),
                    CIRCUIT_BREAKER_MAX_MS,
                )
                if (System.currentTimeMillis() - lastFailureTime < cooldown) {
                    Timber.d("Circuit breaker active, skipping sync")
                    return
                }
                consecutiveFailures = 0
            }

            // Delegate to orchestrator which handles conversation
            // reconciliation and per-conversation sync internally
            guardFfi("CatbirdClientBridge.sync") {
                mlsClient.getClientBridge().sync(fullSync)
            }

            // Deferred recovery (spec §8.5)
            recoveryManager.runDeferredRecovery()

            // Cleanup expired dedup entries
            messageProcessor.cleanupExpired()

            consecutiveFailures = 0
        } catch (e: Exception) {
            consecutiveFailures++
            lastFailureTime = System.currentTimeMillis()
            Timber.e(e, "Sync failed (consecutive: $consecutiveFailures)")
            throw e
        } finally {
            syncMutex.unlock()
        }
    }
}

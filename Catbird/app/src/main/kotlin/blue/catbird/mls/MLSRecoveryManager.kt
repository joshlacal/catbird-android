package blue.catbird.mls

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §8: Recovery state machine.
 * Stub — full implementation in Task 10.
 */
@Singleton
class MLSRecoveryManager @Inject constructor(
    private val mlsClient: MLSClient,
) {
    /**
     * Run deferred recovery for conversations flagged NEEDS_REJOIN.
     * Called post-sync by MLSSyncEngine (spec §8.5).
     */
    suspend fun runDeferredRecovery() {
        // TODO(Task 10): Iterate NEEDS_REJOIN conversations, attempt rejoin
        Timber.d("Deferred recovery check (stub)")
    }
}

package blue.catbird.mls

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §3.2: Key Package Management.
 * Maintains key package inventory. Target: 50, replenish below 10.
 *
 * Key package replenishment is handled internally by the Rust orchestrator
 * during sync. This manager provides the Android-side entry point and
 * exposes key package stats for UI display (e.g., device settings).
 */
@Singleton
class MLSKeyPackageManager @Inject constructor(
    private val mlsClient: MLSClient,
) {
    /**
     * REPLENISH_KEY_PACKAGES_IF_NEEDED per spec §3.2.
     * Triggers a sync which internally checks key package inventory
     * and replenishes via OrchestratorApiCallback.publishKeyPackage().
     * Called periodically by WorkManager and on app launch.
     */
    suspend fun replenishIfNeeded() {
        if (!mlsClient.isInitialized) return

        try {
            guardFfi("CatbirdClientBridge.sync") {
                mlsClient.getClientBridge().sync(false)
            }
            Timber.d("Key package replenishment check complete")
        } catch (e: Exception) {
            Timber.e(e, "Key package replenishment failed")
        }
    }

    /**
     * Create a new key package locally via MlsContext.
     * The orchestrator handles publishing to the server.
     */
    suspend fun createKeyPackage(identityBytes: ByteArray): KeyPackageResult {
        return mlsClient.getContext().createKeyPackage(identityBytes)
    }
}

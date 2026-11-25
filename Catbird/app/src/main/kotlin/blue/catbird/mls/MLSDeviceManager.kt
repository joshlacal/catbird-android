package blue.catbird.mls

import kotlinx.coroutines.CancellationException
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §3.1: Device Registration.
 * Ensures this device is registered with the MLS server.
 *
 * Device registration is handled internally by the Rust orchestrator
 * during CatbirdClientBridge construction and sync. This manager
 * provides the Android-side entry point that triggers that flow.
 */
@Singleton
class MLSDeviceManager @Inject constructor(
    private val mlsClient: MLSClient,
    private val deviceAuthBinding: MLSDeviceAuthBinding,
    private val deviceRecordPublisher: AndroidDeviceRecordPublisher,
    private val credentialStore: MLSCredentialStore,
) {
    /**
     * ENSURE_DEVICE_REGISTERED per spec §3.1.
     * Creates the MLS context (which triggers orchestrator initialization
     * including device registration via callbacks) and runs a full sync.
     * Returns the user DID on success. Throws on 429 (device limit).
     */
    suspend fun ensureDeviceRegistered(userDid: String, sessionRevision: Long): String {
        val bridge = try {
            mlsClient.ensureContext(userDid, sessionRevision)
        } catch (e: Exception) {
            if (e is OrchestratorBridgeException.ServerException && e.status.toInt() == 429) {
                Timber.e(e, "Device limit reached for $userDid")
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.", e)
            }
            throw e
        }

        try {
            bridge.sync(true)
        } catch (e: Exception) {
            if (e is OrchestratorBridgeException.ServerException && e.status.toInt() == 429) {
                Timber.e(e, "Device limit reached during sync for $userDid")
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.", e)
            }
            throw e
        }

        val (deviceId, signingKey) = when (val readiness = deviceAuthBinding.evaluateDeviceReadiness(userDid, sessionRevision)) {
            is DeviceReadinessResult.Ready -> {
                Timber.i("Device ${readiness.deviceId} is ready for $userDid (authGeneration=${readiness.authGeneration})")
                readiness.deviceId to readiness.signaturePublicKey
            }
            is DeviceReadinessResult.Enrolled -> {
                Timber.i("Device ${readiness.deviceId} auto-enrolled and ready for $userDid (authGeneration=${readiness.authGeneration})")
                readiness.deviceId to readiness.signaturePublicKey
            }
            is DeviceReadinessResult.Blocked -> {
                Timber.e("Device readiness probe blocked: ${readiness.reason}")
                throw DeviceAuthBindingException(readiness.reason)
            }
        }

        ensureDeviceRecordPublished(userDid, deviceId, signingKey, sessionRevision)

        Timber.i("Device registered and ready for ${userDid.take(16)}...")
        return userDid
    }

    private suspend fun ensureDeviceRecordPublished(
        userDid: String,
        deviceId: String,
        signingKey: ByteArray,
        sessionRevision: Long,
    ) {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        fun requireCurrentSession() {
            if (MLSStorageCoordinator.currentRevision(normalized) != sessionRevision) {
                throw DeviceAuthBindingException(DeviceAuthBindingFailure.SESSION_CHANGED)
            }
        }
        requireCurrentSession()
        if (credentialStore.isDeviceRecordPublished(userDid, deviceId, signingKey, sessionRevision)) {
            Timber.d("Device record already published in ATProto repository for $deviceId")
            return
        }

        Timber.i("Publishing device record for $deviceId (${signingKey.size} bytes) to ATProto repository...")
        try {
            deviceRecordPublisher.publish(userDid, deviceId, signingKey)
            requireCurrentSession()
            credentialStore.storeDeviceRecordPublished(userDid, deviceId, signingKey, sessionRevision)
            Timber.i("Successfully published device record for $deviceId to ATProto repository")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: DeviceAuthBindingException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Failed to publish device record for $deviceId to ATProto repository; failing closed")
            throw DeviceRecordSecurityException(DeviceRecordFailure.PUBLICATION_FAILED, e)
        }
    }
}

class DeviceLimitReachedException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

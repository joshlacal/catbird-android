package blue.catbird.mls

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
) {
    /**
     * ENSURE_DEVICE_REGISTERED per spec §3.1.
     * Creates the MLS context (which triggers orchestrator initialization
     * including device registration via callbacks) and runs a full sync.
     * Returns the user DID on success. Throws on 429 (device limit).
     */
    suspend fun ensureDeviceRegistered(userDid: String): String {
        val bridge = try {
            mlsClient.ensureContext(userDid)
        } catch (e: Exception) {
            if (e.message?.contains("429") == true || e.message?.contains("device limit") == true) {
                Timber.e(e, "Device limit reached for $userDid")
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.", e)
            }
            throw e
        }

        try {
            bridge.sync(true)
        } catch (e: Exception) {
            if (e.message?.contains("429") == true || e.message?.contains("device limit") == true) {
                Timber.e(e, "Device limit reached during sync for $userDid")
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.", e)
            }
            throw e
        }

        when (val readiness = deviceAuthBinding.evaluateDeviceReadiness(userDid)) {
            is DeviceReadinessResult.Ready -> {
                Timber.i("Device ${readiness.deviceId} is ready for $userDid (authGeneration=${readiness.authGeneration})")
            }
            is DeviceReadinessResult.Enrolled -> {
                Timber.i("Device ${readiness.deviceId} auto-enrolled and ready for $userDid (authGeneration=${readiness.authGeneration})")
            }
            is DeviceReadinessResult.Blocked -> {
                Timber.e("Device readiness probe blocked: ${readiness.reason}")
                throw DeviceAuthBindingException(readiness.reason)
            }
        }

        Timber.i("Device registered and ready for ${userDid.take(16)}...")
        return userDid
    }
}

class DeviceLimitReachedException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

package blue.catbird.mls

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayStrategy
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.generated.BlueCatbirdMlsChatBeginDeviceAuthBindingInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatCompleteDeviceAuthBindingInput
import blue.catbird.petrel.generated.BlueCatbirdMlsChatListDevicesParameters
import blue.catbird.petrel.generated.beginDeviceAuthBinding
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.generated.completeDeviceAuthBinding
import blue.catbird.petrel.generated.listDevices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

data class DeviceAuthBindingStatus(
    val deviceId: String,
    val bindingVersion: Int,
    val boundAt: String,
    /** DPoP JKT observed from the authenticated gateway binding, when known. */
    val dpopJkt: String? = null,
)

internal class BeginBinding(
    val challengeId: String,
    val challenge: ByteArray,
    val expiresAt: String,
    val bindingVersion: Int,
)

internal data class CompleteBinding(
    val deviceId: String,
    val boundAt: String,
    val bindingVersion: Int,
)

internal class DeviceAuthSessionSnapshot(
    val did: String,
    val opaqueSession: String,
)

enum class DeviceAuthBindingFailure {
    GATEWAY_REQUIRED,
    DEVICE_NOT_FOUND,
    MALFORMED_RESPONSE,
    INVALID_CHALLENGE,
    UNSUPPORTED_VERSION,
    SIGNING_FAILED,
    INVALID_SIGNATURE,
    SESSION_CHANGED,
    BINDING_MISMATCH,
    CONCURRENT_ENROLLMENT,
}

class DeviceAuthBindingException(
    val failure: DeviceAuthBindingFailure,
) : Exception(failure.name)

internal interface DeviceAuthBindingApi {
    suspend fun resolveServerDeviceId(userDid: String): String?
    suspend fun begin(deviceId: String): BeginBinding?
    suspend fun complete(challengeId: String, signature: ByteArray): CompleteBinding?
}

internal data class ServerDeviceRecord(
    val deviceId: String,
    val deviceUUID: String?,
)

internal fun resolveServerDeviceId(
    localDeviceUuid: String?,
    devices: List<ServerDeviceRecord>,
): String? {
    val local = localDeviceUuid?.takeIf { it.isNotBlank() } ?: return null
    return devices.singleOrNull { it.deviceUUID == local }?.deviceId
}

internal fun interface DeviceAuthChallengeSigner {
    fun sign(userDid: String, challenge: ByteArray): ByteArray
}

internal interface DeviceAuthSessionGuard {
    suspend fun snapshot(expectedDid: String): DeviceAuthSessionSnapshot
    suspend fun isCurrent(snapshot: DeviceAuthSessionSnapshot, expectedDid: String): Boolean
}

internal interface DeviceAuthBindingStatusStore {
    fun begin(userDid: String): Long
    fun saveIfCurrent(userDid: String, generation: Long, status: DeviceAuthBindingStatus): Boolean
}

/**
 * Establishes the server-authoritative DPoP-to-MLS-device binding after registration sync.
 * Challenge material and session credentials remain in memory only for the duration of one call.
 */
@Singleton
class MLSDeviceAuthBinding internal constructor(
    private val api: DeviceAuthBindingApi,
    private val signer: DeviceAuthChallengeSigner,
    private val sessionGuard: DeviceAuthSessionGuard,
    private val statusStore: DeviceAuthBindingStatusStore,
    private val now: () -> Instant,
) {
    private val inFlight = Mutex()

    @Inject
    constructor(
        atProtoClient: ATProtoClient,
        mlsClient: MLSClient,
        credentialStore: MLSCredentialStore,
    ) : this(
        api = PetrelDeviceAuthBindingApi(atProtoClient, credentialStore),
        signer = DeviceAuthChallengeSigner { userDid, challenge ->
            mlsClient.signDeviceAuthChallenge(userDid, challenge)
        },
        sessionGuard = PetrelDeviceAuthSessionGuard(atProtoClient),
        statusStore = credentialStore,
        now = Instant::now,
    )

    suspend fun bind(userDid: String): DeviceAuthBindingStatus {
        if (!inFlight.tryLock()) {
            throw DeviceAuthBindingException(DeviceAuthBindingFailure.CONCURRENT_ENROLLMENT)
        }
        try {
            // A restored login, re-registration, rekey, or rebind makes prior status stale.
            // The server registry remains authoritative until this fresh flow succeeds.
            val lifecycleGeneration = statusStore.begin(userDid)
            val session = sessionGuard.snapshot(userDid)
            if (session.did != userDid) {
                throw DeviceAuthBindingException(DeviceAuthBindingFailure.SESSION_CHANGED)
            }

            val deviceId = api.resolveServerDeviceId(userDid)
                ?.takeIf { it.isNotBlank() }
                ?: throw DeviceAuthBindingException(DeviceAuthBindingFailure.DEVICE_NOT_FOUND)
            val begin = api.begin(deviceId)
                ?: throw DeviceAuthBindingException(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
            validateBegin(begin)

            val signature = try {
                signer.sign(userDid, begin.challenge)
            } catch (_: Exception) {
                throw DeviceAuthBindingException(DeviceAuthBindingFailure.SIGNING_FAILED)
            }
            if (signature.size != SIGNATURE_BYTES) {
                throw DeviceAuthBindingException(DeviceAuthBindingFailure.INVALID_SIGNATURE)
            }
            requireCurrentSession(session, userDid)

            // Deliberately one attempt: completion is single-use and is never retried locally.
            val complete = api.complete(begin.challengeId, signature)
                ?: throw DeviceAuthBindingException(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
            validateComplete(complete, deviceId, begin.bindingVersion)
            requireCurrentSession(session, userDid)

            val status = DeviceAuthBindingStatus(
                deviceId = complete.deviceId,
                bindingVersion = complete.bindingVersion,
                boundAt = complete.boundAt,
            )
            if (!statusStore.saveIfCurrent(userDid, lifecycleGeneration, status)) {
                throw DeviceAuthBindingException(DeviceAuthBindingFailure.SESSION_CHANGED)
            }
            return status
        } finally {
            inFlight.unlock()
        }
    }

    private fun validateBegin(begin: BeginBinding) {
        if (begin.bindingVersion != SUPPORTED_BINDING_VERSION) {
            throw DeviceAuthBindingException(DeviceAuthBindingFailure.UNSUPPORTED_VERSION)
        }
        val expiry = runCatching { Instant.parse(begin.expiresAt) }.getOrNull()
        if (begin.challengeId.isBlank() || begin.challenge.isEmpty() ||
            begin.challenge.size > MAX_CHALLENGE_BYTES || expiry == null || !expiry.isAfter(now())
        ) {
            throw DeviceAuthBindingException(DeviceAuthBindingFailure.INVALID_CHALLENGE)
        }
    }

    private fun validateComplete(complete: CompleteBinding, deviceId: String, version: Int) {
        if (complete.deviceId != deviceId || complete.bindingVersion != version) {
            throw DeviceAuthBindingException(DeviceAuthBindingFailure.BINDING_MISMATCH)
        }
        if (runCatching { Instant.parse(complete.boundAt) }.getOrNull() == null) {
            throw DeviceAuthBindingException(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
        }
    }

    private suspend fun requireCurrentSession(session: DeviceAuthSessionSnapshot, userDid: String) {
        if (!sessionGuard.isCurrent(session, userDid)) {
            throw DeviceAuthBindingException(DeviceAuthBindingFailure.SESSION_CHANGED)
        }
    }

    private companion object {
        const val SUPPORTED_BINDING_VERSION = 1
        const val MAX_CHALLENGE_BYTES = 512
        const val SIGNATURE_BYTES = 64
    }
}

private class PetrelDeviceAuthBindingApi(
    private val client: ATProtoClient,
    private val credentialStore: MLSCredentialStore,
) : DeviceAuthBindingApi {
    override suspend fun resolveServerDeviceId(userDid: String): String? {
        val localDeviceUuid = credentialStore.getDeviceUuid(userDid)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val devices = client.blue.catbird.mlsChat
            .listDevices(BlueCatbirdMlsChatListDevicesParameters(deviceId = null))
            .data
            ?.devices
            ?: return null
        return resolveServerDeviceId(
            localDeviceUuid,
            devices.map { ServerDeviceRecord(deviceId = it.deviceId, deviceUUID = it.deviceUUID) },
        )
    }

    override suspend fun begin(deviceId: String): BeginBinding? {
        val output = client.blue.catbird.mlsChat
            .beginDeviceAuthBinding(BlueCatbirdMlsChatBeginDeviceAuthBindingInput(deviceId))
            .data
            ?: return null
        return BeginBinding(
            challengeId = output.challengeId,
            challenge = output.challenge.data,
            expiresAt = output.expiresAt.value,
            bindingVersion = output.bindingVersion,
        )
    }

    override suspend fun complete(challengeId: String, signature: ByteArray): CompleteBinding? {
        val output = client.blue.catbird.mlsChat.completeDeviceAuthBinding(
            BlueCatbirdMlsChatCompleteDeviceAuthBindingInput(
                challengeId = challengeId,
                signature = Bytes(signature),
            )
        ).data ?: return null
        return CompleteBinding(
            deviceId = output.deviceId,
            boundAt = output.boundAt.value,
            bindingVersion = output.bindingVersion,
        )
    }
}

private class PetrelDeviceAuthSessionGuard(
    private val client: ATProtoClient,
) : DeviceAuthSessionGuard {
    override suspend fun snapshot(expectedDid: String): DeviceAuthSessionSnapshot {
        if (client.getAuthMode() != AuthMode.Gateway) {
            throw DeviceAuthBindingException(DeviceAuthBindingFailure.GATEWAY_REQUIRED)
        }
        val strategy = client.gatewayStrategy
            ?: throw DeviceAuthBindingException(DeviceAuthBindingFailure.GATEWAY_REQUIRED)
        val did = client.getDid()
            ?: throw DeviceAuthBindingException(DeviceAuthBindingFailure.GATEWAY_REQUIRED)
        val session = try {
            strategy.currentSessionId()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
            ?.takeIf { it.isNotBlank() }
            ?: throw DeviceAuthBindingException(DeviceAuthBindingFailure.GATEWAY_REQUIRED)
        return DeviceAuthSessionSnapshot(did, session)
    }

    override suspend fun isCurrent(
        snapshot: DeviceAuthSessionSnapshot,
        expectedDid: String,
    ): Boolean {
        if (client.getAuthMode() != AuthMode.Gateway || client.getDid() != expectedDid) return false
        val strategy = client.gatewayStrategy ?: return false
        val currentSession = try {
            strategy.currentSessionId()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        return snapshot.did == expectedDid && snapshot.opaqueSession == currentSession
    }
}

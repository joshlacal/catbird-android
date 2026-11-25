package blue.catbird.mls

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayStrategy
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsDeviceStatus
import blue.catbird.petrel.generated.BlueCatbirdChatGetOwnDevicesOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetOwnDevicesParameters
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.generated.getOwnDevices
import blue.catbird.petrel.network.ATProtoResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class DeviceAuthBindingStatus(
    val deviceId: String,
    val bindingVersion: Int,
    val boundAt: String,
    /** DPoP JKT observed from the authenticated gateway binding, when known. */
    val dpopJkt: String? = null,
)

sealed interface DeviceReadinessResult {
    data class Ready(
        val deviceId: String,
        val authGeneration: Long,
        val signaturePublicKey: ByteArray,
    ) : DeviceReadinessResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Ready) return false
            return deviceId == other.deviceId &&
                authGeneration == other.authGeneration &&
                signaturePublicKey.contentEquals(other.signaturePublicKey)
        }
        override fun hashCode(): Int {
            var res = deviceId.hashCode()
            res = 31 * res + authGeneration.hashCode()
            res = 31 * res + signaturePublicKey.contentHashCode()
            return res
        }
    }

    data class Enrolled(
        val deviceId: String,
        val authGeneration: Long,
        val signaturePublicKey: ByteArray,
    ) : DeviceReadinessResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Enrolled) return false
            return deviceId == other.deviceId &&
                authGeneration == other.authGeneration &&
                signaturePublicKey.contentEquals(other.signaturePublicKey)
        }
        override fun hashCode(): Int {
            var res = deviceId.hashCode()
            res = 31 * res + authGeneration.hashCode()
            res = 31 * res + signaturePublicKey.contentHashCode()
            return res
        }
    }

    data class Blocked(val reason: DeviceAuthBindingFailure) : DeviceReadinessResult
}

enum class DeviceAuthBindingFailure {
    GATEWAY_REQUIRED,
    DEVICE_NOT_FOUND,
    MALFORMED_RESPONSE,
    SESSION_CHANGED,
    BINDING_MISMATCH,
    CONCURRENT_ENROLLMENT,
    DEVICE_REVOKED,
    NETWORK_ERROR,
}

class DeviceAuthBindingException(
    val failure: DeviceAuthBindingFailure,
    cause: Throwable? = null,
) : Exception(failure.name, cause)

internal class DeviceAuthSessionSnapshot(
    val did: String,
    val opaqueSession: String,
)

internal interface DeviceAuthSessionGuard {
    suspend fun snapshot(expectedDid: String): DeviceAuthSessionSnapshot
    suspend fun isCurrent(snapshot: DeviceAuthSessionSnapshot, expectedDid: String): Boolean
}

internal interface DeviceAuthBindingStatusStore {
    fun begin(userDid: String, sessionRevision: Long? = null): Long
    fun saveIfCurrent(userDid: String, generation: Long, status: DeviceAuthBindingStatus, sessionRevision: Long? = null): Boolean
}

internal interface DeviceAuthBindingApi {
    suspend fun getOwnDevices(actorDeviceId: String): ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput>
    suspend fun enrollDevice(userDid: String, sessionRevision: Long): Boolean
}

/**
 * Evaluates server-authoritative device readiness per ADR-001.
 * Uses `blue.catbird.chat.getOwnDevices(actorDeviceId)` probe to verify device state
 * and public key binding, triggering automatic enrollment when missing.
 */
@Singleton
class MLSDeviceAuthBinding internal constructor(
    private val api: DeviceAuthBindingApi,
    private val sessionGuard: DeviceAuthSessionGuard,
    private val statusStore: DeviceAuthBindingStatusStore,
    private val credentialStore: MLSCredentialStore,
    private val localPublicKeyProvider: (String, String, Long) -> ByteArray?,
    private val now: () -> Instant,
) {
    private val userLocks = ConcurrentHashMap<String, Mutex>()
    private val recentProbes = ConcurrentHashMap<String, ProbeRecord>()

    private data class ProbeRecord(
        val result: DeviceReadinessResult,
        val session: ReadinessSession,
    )

    private data class ReadinessSession(val auth: DeviceAuthSessionSnapshot, val revision: Long)

    private suspend fun ReadinessSession.isCurrent(userDid: String): Boolean =
        revision == MLSStorageCoordinator.currentRevision(MLSStorageGeneration.normalizeDid(userDid)) &&
            sessionGuard.isCurrent(auth, userDid)

    private fun lockFor(userDid: String): Mutex =
        userLocks.computeIfAbsent(userDid) { Mutex() }

    companion object {
        fun defaultPublicKeyProvider(
            mlsClient: MLSClient,
            credentialStore: MLSCredentialStore,
        ): (String, String, Long) -> ByteArray? = { userDid, deviceId, revision ->
            credentialStore.getSigningPublicKey(userDid, revision) ?: runCatching {
                val context = mlsClient.getContext()
                runCatching { context.identityPublicKey(userDid) }.getOrNull()
                    ?: context.identityPublicKey("$userDid#$deviceId")
            }.getOrNull()
        }
    }

    @Inject
    constructor(
        atProtoClient: ATProtoClient,
        mlsClient: MLSClient,
        credentialStore: MLSCredentialStore,
    ) : this(
        api = PetrelDeviceAuthBindingApi(atProtoClient, mlsClient, credentialStore),
        sessionGuard = PetrelDeviceAuthSessionGuard(atProtoClient),
        statusStore = credentialStore,
        credentialStore = credentialStore,
        localPublicKeyProvider = defaultPublicKeyProvider(mlsClient, credentialStore),
        now = Instant::now,
    )

    suspend fun evaluateDeviceReadiness(userDid: String, sessionRevision: Long): DeviceReadinessResult {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        val previous = recentProbes[normalized]
        val auth = try {
            sessionGuard.snapshot(userDid)
        } catch (e: DeviceAuthBindingException) {
            return DeviceReadinessResult.Blocked(e.failure)
        }
        val session = ReadinessSession(auth, sessionRevision)
        return lockFor(normalized).withLock {
            if (auth.did != userDid || !session.isCurrent(userDid)) {
                return@withLock DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
            }
            val recent = recentProbes[normalized]
            if (recent != null && recent !== previous && recent.session.revision == sessionRevision &&
                recent.session.auth.opaqueSession == auth.opaqueSession) {
                return@withLock recent.result
            }
            recentProbes.remove(normalized)
            val result = try {
                executeReadinessProbe(userDid, session)
            } catch (failure: MLSStorageInitializationException) {
                if (sessionRevision == MLSStorageCoordinator.currentRevision(normalized)) throw failure
                return@withLock DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
            }
            if (result is DeviceReadinessResult.Ready || result is DeviceReadinessResult.Enrolled) {
                if (!session.isCurrent(userDid)) {
                    return@withLock DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
                }
                recentProbes[normalized] = ProbeRecord(result, session)
            }
            result
        }
    }

    private suspend fun executeReadinessProbe(userDid: String, session: ReadinessSession): DeviceReadinessResult {
        val lifecycleGeneration = statusStore.begin(userDid, session.revision)
        val localDeviceId = credentialStore.getDeviceUuid(userDid, session.revision)
            ?: credentialStore.getServerDeviceId(userDid, session.revision)

        if (localDeviceId.isNullOrBlank()) {
            Timber.i("No local device UUID found for $userDid; triggering auto-enrollment per ADR-001")
            return enrollAndVerify(userDid, session)
        }

        val response = try {
            api.getOwnDevices(localDeviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Timber.w(e, "Network error probing getOwnDevices for $localDeviceId")
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR)
        }

        if (!session.isCurrent(userDid)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }

        return when {
            response.responseCode in 200..299 -> {
                val output = response.data
                    ?: return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
                handleSuccessfulProbe(userDid, localDeviceId, output, lifecycleGeneration, session)
            }
            response.responseCode in listOf(400, 401, 404) -> {
                handleErrorResponse(userDid, localDeviceId, response, session)
            }
            response.responseCode == 0 -> {
                DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR)
            }
            else -> {
                Timber.w("Unexpected getOwnDevices response: HTTP ${response.responseCode}")
                DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR)
            }
        }
    }

    private suspend fun handleSuccessfulProbe(
        userDid: String,
        localDeviceId: String,
        output: BlueCatbirdChatGetOwnDevicesOutput,
        lifecycleGeneration: Long,
        session: ReadinessSession,
    ): DeviceReadinessResult {
        val matchingItem = output.items.firstOrNull { it.device.deviceId == localDeviceId }
        if (matchingItem == null) {
            Timber.i("Device row $localDeviceId missing from server inventory; triggering auto-enrollment")
            return enrollAndVerify(userDid, session)
        }

        val serverDevice = matchingItem.device

        if (serverDevice.status != BlueCatbirdChatDefsDefsDeviceStatus.value_active) {
            Timber.w("Device $localDeviceId revoked on server (status=${serverDevice.status})")
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_REVOKED)
        }

        val localPublicKey = localPublicKeyProvider(userDid, localDeviceId, session.revision)
        if (localPublicKey == null || localPublicKey.size != 32) {
            Timber.e("Missing or invalid local 32-byte Ed25519 identity key for $userDid")
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH)
        }

        if (!serverDevice.signaturePublicKey.data.contentEquals(localPublicKey)) {
            Timber.e("Server signaturePublicKey does not match local identity key for $localDeviceId")
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH)
        }

        if (!session.isCurrent(userDid)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }

        val authGen = serverDevice.authGeneration.toLong()
        val status = DeviceAuthBindingStatus(
            deviceId = serverDevice.deviceId,
            bindingVersion = 1,
            boundAt = now().toString(),
        )

        if (!saveReadiness(userDid, lifecycleGeneration, session.revision, status, localPublicKey, authGen)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }

        return DeviceReadinessResult.Ready(
            deviceId = serverDevice.deviceId,
            authGeneration = authGen,
            signaturePublicKey = localPublicKey,
        )
    }

    private suspend fun handleErrorResponse(
        userDid: String,
        localDeviceId: String,
        response: ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput>,
        session: ReadinessSession,
    ): DeviceReadinessResult {
        val errorName = parseErrorName(response.errorBody)
        Timber.w("getOwnDevices error: HTTP ${response.responseCode} error=$errorName body=${response.errorBody}")

        return when (errorName) {
            "DeviceNotRegistered" -> {
                Timber.i("Device $localDeviceId not registered on server; auto-enrolling per ADR-001")
                enrollAndVerify(userDid, session)
            }
            "DeviceRevoked" -> {
                Timber.w("Device $localDeviceId revoked on server; failing closed")
                DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_REVOKED)
            }
            "AccountSessionExpired", "NotAuthorized" -> {
                DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.GATEWAY_REQUIRED)
            }
            "DeviceBindingMismatch" -> {
                DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH)
            }
            else -> {
                if (response.responseCode == 404) {
                    Timber.i("Device $localDeviceId 404 on server; auto-enrolling per ADR-001")
                    enrollAndVerify(userDid, session)
                } else {
                    DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR)
                }
            }
        }
    }

    private suspend fun enrollAndVerify(
        userDid: String,
        session: ReadinessSession,
    ): DeviceReadinessResult {
        if (!session.isCurrent(userDid)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }

        val success = api.enrollDevice(userDid, session.revision)
        if (!session.isCurrent(userDid)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }
        if (!success) {
            Timber.e("Auto-enrollment failed for $userDid")
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_NOT_FOUND)
        }

        // Auto-enrollment resets MLS credentials via clearAll(), advancing the credential store's
        // device auth generation counter. Re-sync a fresh lifecycle generation window for the newly enrolled
        // device so saveIfCurrent validates against the active post-enrollment state.
        val postEnrollGeneration = statusStore.begin(userDid, session.revision)

        val newLocalDeviceId = credentialStore.getDeviceUuid(userDid, session.revision)
            ?: credentialStore.getServerDeviceId(userDid, session.revision)
            ?: return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_NOT_FOUND)

        val probeResponse = try {
            api.getOwnDevices(newLocalDeviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Timber.w(e, "getOwnDevices failed after auto-enrollment")
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR)
        }

        if (!session.isCurrent(userDid)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }
        val output = probeResponse.data
        if (probeResponse.responseCode !in 200..299 || output == null) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
        }

        val serverDevice = output.items
            .firstOrNull { it.device.deviceId == newLocalDeviceId }
            ?.device
            ?: return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_NOT_FOUND)

        if (serverDevice.status != BlueCatbirdChatDefsDefsDeviceStatus.value_active) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_REVOKED)
        }

        val localPublicKey = localPublicKeyProvider(userDid, newLocalDeviceId, session.revision)
        if (localPublicKey == null || localPublicKey.size != 32) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH)
        }

        if (!serverDevice.signaturePublicKey.data.contentEquals(localPublicKey)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH)
        }

        if (!session.isCurrent(userDid)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }

        val authGen = serverDevice.authGeneration.toLong()
        val status = DeviceAuthBindingStatus(
            deviceId = serverDevice.deviceId,
            bindingVersion = 1,
            boundAt = now().toString(),
        )

        if (!saveReadiness(userDid, postEnrollGeneration, session.revision, status, localPublicKey, authGen)) {
            return DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED)
        }

        return DeviceReadinessResult.Enrolled(
            deviceId = serverDevice.deviceId,
            authGeneration = authGen,
            signaturePublicKey = localPublicKey,
        )
    }

    private fun saveReadiness(
        userDid: String,
        generation: Long,
        revision: Long,
        status: DeviceAuthBindingStatus,
        publicKey: ByteArray,
        authGeneration: Long,
    ): Boolean = synchronized(credentialStore.containerLock(userDid)) {
        if (!statusStore.saveIfCurrent(userDid, generation, status, revision)) return@synchronized false
        credentialStore.storeSigningPublicKey(userDid, publicKey, revision)
        credentialStore.storeServerDeviceId(userDid, status.deviceId, revision)
        credentialStore.storeServerAuthGeneration(userDid, authGeneration, revision)
        true
    }

    suspend fun bind(userDid: String, sessionRevision: Long): DeviceAuthBindingStatus {
        return when (val result = evaluateDeviceReadiness(userDid, sessionRevision)) {
            is DeviceReadinessResult.Ready -> {
                DeviceAuthBindingStatus(
                    deviceId = result.deviceId,
                    bindingVersion = 1,
                    boundAt = now().toString(),
                )
            }
            is DeviceReadinessResult.Enrolled -> {
                DeviceAuthBindingStatus(
                    deviceId = result.deviceId,
                    bindingVersion = 1,
                    boundAt = now().toString(),
                )
            }
            is DeviceReadinessResult.Blocked -> {
                throw DeviceAuthBindingException(result.reason)
            }
        }
    }

    private fun parseErrorName(errorBody: String?): String? {
        if (errorBody.isNullOrBlank()) return null
        val trimmed = errorBody.trim()
        val jsonName = runCatching {
            val json = Json.parseToJsonElement(trimmed)
            (json as? JsonObject)?.get("error")?.jsonPrimitive?.content
        }.getOrNull()
        if (jsonName != null) return jsonName
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) {
            return trimmed
        }
        return null
    }
}

private class PetrelDeviceAuthBindingApi(
    private val client: ATProtoClient,
    private val mlsClient: MLSClient,
    private val credentialStore: MLSCredentialStore,
) : DeviceAuthBindingApi {
    override suspend fun getOwnDevices(actorDeviceId: String): ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput> {
        return client.blue.catbird.chat.getOwnDevices(
            BlueCatbirdChatGetOwnDevicesParameters(actorDeviceId = actorDeviceId)
        )
    }

    override suspend fun enrollDevice(userDid: String, sessionRevision: Long): Boolean {
        return try {
            credentialStore.clearAll(userDid, sessionRevision)
            val bridge = mlsClient.ensureContext(userDid, sessionRevision)
            bridge.sync(true)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: MLSStorageInitializationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Automatic device enrollment failed for ${userDid.take(16)}")
            false
        }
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

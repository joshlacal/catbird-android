package blue.catbird.mls

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayStrategy
import blue.catbird.petrel.generated.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Establish host signing metadata from the exact current native signer and authenticated registry. */
@Singleton
class CanonicalDeviceAuthBinding @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val mlsClient: MLSClient,
    private val credentials: MLSCredentialStore,
) {
    private val mutex = Mutex()

    suspend fun bind(owner: String): DeviceAuthBindingStatus = mutex.withLock {
        val operation = mlsClient.captureAccountOperation(owner)
        operation.run {
            check(atProtoClient.getAuthMode() == AuthMode.Gateway && atProtoClient.getDid() == owner)
            val strategy = requireNotNull(atProtoClient.gatewayStrategy)
            val session = requireNotNull(strategy.currentSessionId())
            // Native enrollment owns keys, signed intent and exact server acknowledgement.
            val identity = orchestrator.ensureDeviceRegistered()
            check()
            val deviceId = requireNotNull(credentials.getDeviceUuid(owner))
            check(identity == "$owner#$deviceId" && credentials.getMlsDid(owner) == identity)
            val publicKey = context.identityPublicKey(identity)
            val response = atProtoClient.blue.catbird.chat.getOwnDevices(BlueCatbirdChatGetOwnDevicesParameters(actorDeviceId = deviceId))
            check()
            check(atProtoClient.getDid() == owner && atProtoClient.getAuthMode() == AuthMode.Gateway && strategy.currentSessionId() == session)
            check(response.responseCode == 200) { "Device authority refresh failed (${response.responseCode})" }
            val record = requireNotNull(response.data).items.map { it.device }.single { it.deviceId.toString() == deviceId }
            validateCanonicalDeviceAuthority(record, deviceId, publicKey)
            check()
            credentials.storeCanonicalBinding(owner, deviceId, publicKey, record.authGeneration.toLong(), record.updatedAt.toString())
            requireNotNull(credentials.getDeviceAuthBinding(owner))
        }
    }
}

internal fun validateCanonicalDeviceAuthority(record: BlueCatbirdChatDefsDeviceView, deviceId: String, nativePublicKey: ByteArray) {
    require(record.deviceId.toString() == deviceId)
    require(record.status == BlueCatbirdChatDefsDefsDeviceStatus.value_active)
    require(record.authGeneration > 0 && nativePublicKey.size == 32)
    require(record.signaturePublicKey.data.contentEquals(nativePublicKey))
    require(record.keyId.toString() == deriveCleanChatKeyId(nativePublicKey))
    java.time.Instant.parse(record.updatedAt.toString())
}

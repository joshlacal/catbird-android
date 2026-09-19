package blue.catbird.mls

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayStrategy
import blue.catbird.petrel.generated.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

internal class CanonicalGatewaySession(val strategy: Any, val session: String) {
    fun isSame(other: CanonicalGatewaySession) = strategy === other.strategy && session == other.session
}

/** Establish host signing metadata from the exact current native signer and authenticated registry. */
@Singleton
class CanonicalDeviceAuthBinding internal constructor(
    private val capture: (String) -> MlsAccountOperation,
    private val credentials: MLSCredentialStore,
    private val sessionSnapshot: suspend (String) -> CanonicalGatewaySession,
    private val fetchDevices: suspend (String, String?) -> BlueCatbirdChatGetOwnDevicesOutput,
) {
    @Inject constructor(atProtoClient: ATProtoClient, mlsClient: MLSClient, credentials: MLSCredentialStore) : this(
        capture = { mlsClient.captureAccountOperation(it) },
        credentials = credentials,
        sessionSnapshot = { owner ->
            check(atProtoClient.getAuthMode() == AuthMode.Gateway && atProtoClient.getDid() == owner)
            val strategy = requireNotNull(atProtoClient.gatewayStrategy)
            val session = strategy.currentSessionId()
            check(atProtoClient.gatewayStrategy === strategy && atProtoClient.getDid() == owner && atProtoClient.getAuthMode() == AuthMode.Gateway)
            CanonicalGatewaySession(strategy, session)
        },
        fetchDevices = { device, cursor ->
            val response = atProtoClient.blue.catbird.chat.getOwnDevices(BlueCatbirdChatGetOwnDevicesParameters(device, cursor, 100))
            check(response.responseCode == 200) { "Device authority refresh failed (${response.responseCode})" }
            requireNotNull(response.data)
        },
    )
    private val mutex = Mutex()

    suspend fun bind(owner: String): DeviceAuthBindingStatus = mutex.withLock {
        val operation = capture(owner)
        operation.run {
            val session = sessionSnapshot(owner)
            check()
            // Native enrollment owns keys, signed intent and exact server acknowledgement.
            val identity = orchestrator.ensureDeviceRegistered()
            check()
            check(session.isSame(sessionSnapshot(owner))) { "Gateway session changed during enrollment" }
            check()
            val deviceId = requireNotNull(credentials.getDeviceUuid(owner))
            check(identity == "$owner#$deviceId" && credentials.getMlsDid(owner) == identity)
            val publicKey = context.identityPublicKey(identity)
            var cursor: String? = null
            var expiry: String? = null
            val seenCursors = mutableSetOf<String>()
            val records = mutableListOf<BlueCatbirdChatDefsDeviceView>()
            do {
                check(session.isSame(sessionSnapshot(owner))) { "Gateway session changed before device lookup" }
                check()
                val page = fetchDevices(deviceId, cursor)
                check()
                check(session.isSame(sessionSnapshot(owner))) { "Gateway session changed during device lookup" }
                check()
                val pageExpiry = page.snapshotExpiresAt.toString()
                check(expiry == null || expiry == pageExpiry) { "Device inventory fence changed" }
                expiry = pageExpiry
                check(page.hasMore == (page.nextPageCursor != null)) { "Device inventory continuation mismatch" }
                records += page.items.map { it.device }
                check(records.size <= 10_000) { "Device inventory exceeds bounded lookup" }
                cursor = page.nextPageCursor
                if (cursor != null) check(seenCursors.add(cursor) && seenCursors.size <= 100) { "Device inventory cursor repeated" }
            } while (cursor != null)
            val record = records.single { it.deviceId.toString() == deviceId }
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

/** Fresh enrollment has no stored UUID; route using only its native signed actor/device body. */
internal fun preparedRequestDeviceId(endpoint: String, owner: String?, storedDevice: String?, body: ByteArray?): String? {
    if (endpoint != "blue.catbird.chat.enrollDevice") return storedDevice
    require(owner != null && body != null)
    val root = kotlinx.serialization.json.Json.parseToJsonElement(body.toString(Charsets.UTF_8)) as kotlinx.serialization.json.JsonObject
    val wrapper = root["signedRequest"] as kotlinx.serialization.json.JsonObject
    val payload = wrapper["body"] as kotlinx.serialization.json.JsonObject
    fun field(name: String) = (payload[name] as kotlinx.serialization.json.JsonPrimitive).content
    require(field("actorDid") == owner)
    val device = field("deviceId")
    require(java.util.UUID.fromString(device).toString() == device && java.util.UUID.fromString(device).version() == 4 && java.util.UUID.fromString(device).variant() == 2)
    require(storedDevice == null || storedDevice == device)
    return device
}

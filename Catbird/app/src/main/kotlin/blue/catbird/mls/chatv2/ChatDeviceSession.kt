package blue.catbird.mls.chatv2

import blue.catbird.mls.CanonicalChatBindingUnavailableException
import blue.catbird.mls.CleanChatSigningContextFfi
import blue.catbird.mls.DeviceAuthBindingStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The client's half of the ordinary clean-chat call path.
 *
 * This is deliberately *not* a token cache. Nest mints the access token and the DPoP
 * proof itself and never hands either to the client, so there is no credential here
 * with a lifetime to manage. What the client owns is a stable device identity, the
 * header contract that carries it, and the thumbprint nest reports back — and that is
 * the whole of it.
 */
class ChatDeviceSession(
    private val identityStore: ChatDeviceIdentityStore,
    private val gateway: ChatGatewayClient,
    private val gate: CleanChatGate,
    private val serverEnrollmentEvidence: (String) -> DeviceAuthBindingStatus? = { null },
    private val authGenerationFor: (String) -> Long? = { null },
    private val sessionRevisionFor: (String) -> String? = { it },
) {

    private val json = Json { ignoreUnknownKeys = true }
    private val requestIds = AtomicLong(0L)
    private val requests = ConcurrentHashMap<Long, ChatRequestContext>()
    private val observedJkts = ConcurrentHashMap<String, String>()

    /** The thumbprint observed for this DID, never from another request/account. */
    fun lastObservedJkt(did: String): String? = observedJktFor(did)

    /**
     * This DID's device identity, minting and persisting one on first use.
     *
     * A stored value that is not canonical is replaced rather than repaired: nest and
     * the delivery service would both reject it, and carrying it forward would turn a
     * one-time storage fault into a permanently unusable install.
     */
    fun deviceId(did: String): String {
        CanonicalUuid.canonicalOrNull(identityStore.deviceIdFor(did))?.let { return it }
        return CanonicalUuid.generate().also { identityStore.saveDeviceId(did, it) }
    }

    /**
     * Headers every proxied chat request must carry, on top of the nest session.
     *
     * Reads and bootstrap calls may use the locally persisted identity while the
     * server authority is being established. A mutation must carry the exact
     * server-issued device id from the enrollment snapshot; the local UUID is
     * never an authorization claim.
     */
    internal fun beginRequest(did: String, forMutation: Boolean = false): ChatRequestContext {
        val sessionRevision = sessionRevisionFor(did)
            ?: throw CanonicalChatBindingUnavailableException("sessionRevision")
        val id = if (forMutation) {
            serverEnrollmentEvidence(did)
                ?.deviceId
                ?.takeIf { it.isNotBlank() }
                ?: throw CanonicalChatBindingUnavailableException("deviceId")
        } else {
            deviceId(did)
        }
        return ChatRequestContext(
            did = did,
            sessionRevision = sessionRevision,
            requestId = requestIds.incrementAndGet(),
            headers = mapOf(ChatWireContract.DEVICE_ID_HEADER to id),
        ).also { requests[it.requestId] = it }
    }

    /** Compatibility view for callers that only need headers; response paths use the context. */
    fun requestHeaders(did: String, forMutation: Boolean = false): Map<String, String> =
        beginRequest(did, forMutation).headers

    /** Execute a request after a caller has validated its canonical route. */
    internal suspend fun callGateway(request: ChatGatewayRequest): ChatGatewayResponse =
        gateway.call(request)
    internal fun isSendAllowed(did: String): Boolean {
        val current = gate.capability()
        if (current is CleanChatCapability.Blocked && current.reason.isTerminal) {
            return false
        }
        val evidence = serverEnrollmentEvidence(did)
        if (evidence == null) {
            // No server-enrollment evidence: the locally minted/persisted UUID
            // is not authority. Keep the gate closed for mutations.
            gate.block(BlockReason.DEVICE_NOT_ENROLLED)
            return false
        }
        if (!gate.authorizeFromDeviceBinding(evidence.deviceId)) {
            return false
        }
        return gate.isSendAllowed()
    }

    /** Return the authenticated server binding used by the signed FFI call. */
    internal fun signingContext(did: String): CleanChatSigningContextFfi {
        val evidence = serverEnrollmentEvidence(did)
            ?: throw CanonicalChatBindingUnavailableException("deviceBinding")
        val generation = authGenerationFor(did)?.takeIf { it > 0L }
            ?: throw CanonicalChatBindingUnavailableException("authGeneration")
        return CleanChatSigningContextFfi(
            actorDid = did,
            deviceId = evidence.deviceId,
            authGeneration = generation,
        )
    }

    internal fun capability(): CleanChatCapability = gate.capability()

    /**
     * How a call to [nsid] must be dispatched. A GET against either bootstrap endpoint
     * is a device-key preflight; `subscribeEvents` is not proxied at all.
     */
    fun route(nsid: String, method: String): ChatRoute? {
        val endpoint = ChatWireContract.endpoint(nsid) ?: return null
        if (endpoint.authClass == ChatWireContract.AuthClass.TICKET_ONLY) {
            return ChatRoute.DirectToDeliveryService
        }
        if (method.equals("GET", ignoreCase = true) && endpoint.method == "POST") {
            return when (endpoint.authClass) {
                ChatWireContract.AuthClass.ENROLLMENT ->
                    ChatRoute.DeviceKeyPreflight(ChatRoute.KeySlot.ACTIVE)
                ChatWireContract.AuthClass.REBIND ->
                    ChatRoute.DeviceKeyPreflight(ChatRoute.KeySlot.ROTATION)
                else -> ChatRoute.Proxied(endpoint)
            }
        }
        return ChatRoute.Proxied(endpoint)
    }

    /**
     * Ask nest for the thumbprint of the key it will sign with, so the device can bind
     * it into a signed enrollment or rebind body. Answered by nest locally; nothing
     * reaches the delivery service.
     */
    suspend fun preflight(did: String, slot: ChatRoute.KeySlot): DeviceKeyPreflightResult {
        val nsid = when (slot) {
            ChatRoute.KeySlot.ACTIVE -> "${ChatWireContract.NSID_PREFIX}.enrollDevice"
            ChatRoute.KeySlot.ROTATION -> throw UnsupportedOperationException("rebindDeviceAuthentication was retired in ADR-001")
        }
        val request = beginRequest(did)
        val response = gateway.call(
            ChatGatewayRequest(
                nsid = nsid,
                method = "GET",
                headers = request.headers,
                body = null,
            )
        )
        observe(response, request)
        if (response.status != 200) {
            throw ChatGatewayException(
                response.protocolError() ?: ChatProtocolError.Other("HTTP${response.status}", null)
            )
        }
        return parsePreflight(response.body, slot)
    }

    /**
     * Fold a response into local state: capture the echoed thumbprint, and let a
     * capability-relevant failure close the gate.
     */
    internal fun observe(response: ChatGatewayResponse, request: ChatRequestContext) {
        val issued = requests.remove(request.requestId)
        if (issued != request) {
            throw CanonicalChatBindingUnavailableException("requestIdentity")
        }
        if (sessionRevisionFor(request.did) != request.sessionRevision) {
            throw CanonicalChatBindingUnavailableException("sessionRevision")
        }
        response.headers[ChatWireContract.DPOP_JKT_HEADER]?.let {
            observedJkts[request.did] = it
            identityStore.saveObservedJkt(request.did, it)
        }
        response.protocolError()?.let(gate::observe)
    }

    /** Error-only compatibility hook; JKT-bearing responses require request identity. */
    fun observe(response: ChatGatewayResponse) {
        response.protocolError()?.let(gate::observe)
    }

    private fun observedJktFor(did: String): String? =
        observedJkts[did] ?: identityStore.observedJktFor(did)?.also { observedJkts[did] = it }

    private fun parsePreflight(body: String, slot: ChatRoute.KeySlot): DeviceKeyPreflightResult {
        val field = when (slot) {
            ChatRoute.KeySlot.ACTIVE -> "dpopJkt"
            ChatRoute.KeySlot.ROTATION -> "newDpopJkt"
        }
        val obj = json.parseToJsonElement(body) as? JsonObject
            ?: throw ChatGatewayException(ChatProtocolError.Other("MalformedPreflight", "not an object"))
        fun str(name: String): String = obj[name]?.jsonPrimitive?.content
            ?: throw ChatGatewayException(
                ChatProtocolError.Other("MalformedPreflight", "missing $name")
            )
        return DeviceKeyPreflightResult(
            actorDid = str("actorDid"),
            deviceId = str("deviceId"),
            jkt = str(field),
            slot = slot,
        )
    }
}

internal data class ChatRequestContext(
    val did: String,
    val sessionRevision: String,
    val requestId: Long,
    val headers: Map<String, String>,
)

/** The thumbprint a signed enrollment or rebind body must name. */
data class DeviceKeyPreflightResult(
    val actorDid: String,
    val deviceId: String,
    val jkt: String,
    val slot: ChatRoute.KeySlot,
)

/** Persistent per-DID device identity. Backed by encrypted storage in the app layer. */
interface ChatDeviceIdentityStore {
    fun deviceIdFor(did: String): String?
    fun saveDeviceId(did: String, deviceId: String)

    /** Persisted only as non-secret binding metadata; implementations may omit it. */
    fun observedJktFor(did: String): String? = null

    /** Persisted only as non-secret binding metadata; implementations may omit it. */
    fun saveObservedJkt(did: String, jkt: String) = Unit
}

data class ChatGatewayRequest(
    val nsid: String,
    val method: String,
    val headers: Map<String, String>,
    val body: ByteArray?,
    val queryItems: List<Pair<String, String>>? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ChatGatewayRequest &&
            nsid == other.nsid && method == other.method && headers == other.headers &&
            body.contentEquals(other.body) && queryItems == other.queryItems)

    override fun hashCode(): Int =
        ((((nsid.hashCode() * 31) + method.hashCode()) * 31 + headers.hashCode()) * 31 +
            (body?.contentHashCode() ?: 0)) * 31 + (queryItems?.hashCode() ?: 0)
}

data class ChatGatewayResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
) {
    /**
     * The declared XRPC error carried by a non-2xx body, if any. A success status never
     * yields one, so a malformed success body cannot be read as an error.
     */
    fun protocolError(): ChatProtocolError? {
        if (status in 200..299) return null
        val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return null
        val name = obj["error"]?.jsonPrimitive?.content ?: return null
        return ChatProtocolError.from(name, obj["message"]?.jsonPrimitive?.content)
    }
}

/** Transport for proxied chat calls through nest, using the app's existing session auth. */
interface ChatGatewayClient {
    suspend fun call(request: ChatGatewayRequest): ChatGatewayResponse
}

class ChatGatewayException(val error: ChatProtocolError) :
    Exception("${error.errorName}: ${error.message ?: "no message"}")

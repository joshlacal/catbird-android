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
 * This is deliberately not a token cache. The gateway owns the opaque account
 * session; Rust owns the stable device identity and signed request body.
 */
class ChatDeviceSession(
    private val identityStore: ChatDeviceIdentityStore,
    private val gateway: ChatGatewayClient,
    private val gate: CleanChatGate,
    private val serverEnrollmentEvidence: (String) -> DeviceAuthBindingStatus? = { null },
    private val authGenerationFor: (String) -> Long? = { null },
    private val sessionRevisionFor: (String) -> String? = { it },
) {

    private val requestIds = AtomicLong(0L)
    private val requests = ConcurrentHashMap<Long, ChatRequestContext>()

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
            headers = emptyMap(),
        ).also { requests[it.requestId] = it }
    }

    /** Compatibility view for callers that only need headers; response paths use the context. */
    fun requestHeaders(did: String, forMutation: Boolean = false): Map<String, String> =
        beginRequest(did, forMutation).headers

    /** Execute a request after a caller has validated its canonical route. */
    internal suspend fun callGateway(request: ChatGatewayRequest): ChatGatewayResponse =
        gateway.call(request)
    internal fun isSendAllowed(did: String): Boolean {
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
        return ChatRoute.Proxied(endpoint)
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
        response.protocolError()?.let(gate::observe)
    }

    /** Error-only compatibility hook for callers without a request context. */
    fun observe(response: ChatGatewayResponse) {
        response.protocolError()?.let(gate::observe)
    }

}

internal data class ChatRequestContext(
    val did: String,
    val sessionRevision: String,
    val requestId: Long,
    val headers: Map<String, String>,
)

/** The thumbprint a signed enrollment or rebind body must name. */
/** Persistent per-DID device identity. Backed by encrypted storage in the app layer. */
interface ChatDeviceIdentityStore {
    fun deviceIdFor(did: String): String?
    fun saveDeviceId(did: String, deviceId: String)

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

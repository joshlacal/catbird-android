package blue.catbird.mls.chatv2

import blue.catbird.mls.CanonicalChatBindingUnavailableException

/**
 * The Android transport boundary for generated `blue.catbird.chat.*` procedures.
 *
 * This class owns routing and capability policy; callers own canonical request
 * serialization (normally through the generated Petrel types). Keeping the
 * boundary in front of [ChatGatewayClient] means a legacy `mlsChat` NSID cannot
 * be reintroduced by a callback or recovery path while the Rust/UniFFI adapter is
 * being propagated.
 *
 * The current Rust `OrchestratorApiCallback` still supplies v1-shaped values
 * (`convoId`, ciphertext/epoch, and legacy cursor responses). Those values cannot
 * be encoded as the generated v2 signed-request types without an upstream
 * catbird-mls FFI change. This seam is therefore deliberately raw at the body
 * boundary: once that FFI change lands, the Android adapter can pass the canonical
 * generated JSON here without changing routing or user-visible error handling.
 */
class CanonicalChatClient(
    private val session: ChatDeviceSession,
) {

    /**
     * Send one canonical procedure through nest.
     *
     * Reads remain available while capability evidence is being established. A
     * mutating procedure is refused until the gate has positive device evidence,
     * except for the two enrollment/rebind procedures that establish that evidence.
     * All protocol errors are observed before being thrown so UI and recovery see
     * the same fail-closed state as the transport boundary.
     */
    suspend fun call(
        did: String,
        nsid: String,
        method: String,
        body: ByteArray? = null,
        queryItems: List<Pair<String, String>>? = null,
    ): ChatGatewayResponse {
        val endpoint = ChatWireContract.endpoint(nsid)
            ?: throw CanonicalChatRequestException("Unknown canonical chat endpoint: $nsid")
        val normalizedMethod = method.uppercase()
        val route = session.route(nsid, normalizedMethod)
        when (route) {
            null -> throw CanonicalChatRequestException("No route for canonical chat endpoint: $nsid")
            ChatRoute.DirectToDeliveryService -> throw CanonicalChatRequestException(
                "$nsid is a direct delivery-service socket and cannot use the nest transport",
            )
            is ChatRoute.DeviceKeyPreflight -> throw CanonicalChatRequestException(
                "$nsid GET is a key preflight, not a procedure call",
            )
            is ChatRoute.Proxied -> Unit
        }
        if (endpoint.method != normalizedMethod) {
            throw CanonicalChatRequestException(
                "$nsid requires ${endpoint.method}, received $normalizedMethod",
            )
        }

        val establishesCapability = endpoint.authClass == ChatWireContract.AuthClass.ENROLLMENT ||
            endpoint.authClass == ChatWireContract.AuthClass.REBIND ||
            endpoint.authClass == ChatWireContract.AuthClass.SUBSCRIPTION_TICKET
        if (normalizedMethod == "POST" && !establishesCapability && !session.isSendAllowed(did)) {
            // Fail closed for mutations: the gate only opens on server-enrollment
            // evidence plus an observed signer thumbprint. Without both, a write
            // must not reach the transport.
            throw CanonicalChatBindingUnavailableException(nsid)
        }

        val response = session.callGateway(
            ChatGatewayRequest(
                nsid = nsid,
                method = normalizedMethod,
                headers = session.requestHeaders(did),
                body = body,
                queryItems = queryItems,
            ),
        )
        session.observe(response)
        if (response.status !in 200..299) {
            throw ChatGatewayException(
                response.protocolError()
                    ?: ChatProtocolError.Other("HTTP${response.status}", null),
            )
        }
        return response
    }
}

/**
 * Canonical requests that cannot be represented by the closed endpoint table or
 * require direct delivery-service handling.
 */
class CanonicalChatRequestException(message: String) : IllegalArgumentException(message)

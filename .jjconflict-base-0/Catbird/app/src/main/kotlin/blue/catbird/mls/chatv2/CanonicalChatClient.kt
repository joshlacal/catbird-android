package blue.catbird.mls.chatv2

import blue.catbird.mls.CanonicalChatBindingUnavailableException
import blue.catbird.mls.CleanChatOperationFfi
import blue.catbird.mls.CleanChatPreparedRequestFfi

/** The only Android seam allowed to call the generated signed-request FFI. */
fun interface CanonicalSignedRequestPreparer {
    fun prepare(
        binding: blue.catbird.mls.CleanChatSigningContextFfi,
        operation: CleanChatOperationFfi,
        bodyJson: ByteArray,
    ): CleanChatPreparedRequestFfi
}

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
    private val signedRequestPreparer: CanonicalSignedRequestPreparer? = null,
) {
    fun actorDeviceId(did: String): String = session.deviceId(did)


    /**
     * Prepare and send one supported mutation through the generated Rust FFI.
     * The FFI signs the exact generated body and returns no transport token or
     * DPoP proof; Android only adds the ordinary gateway session at execution.
     */
    suspend fun callSigned(
        did: String,
        nsid: String,
        operation: CleanChatOperationFfi,
        bodyJson: ByteArray,
        queryItems: List<Pair<String, String>>? = null,
    ): ChatGatewayResponse {
        val endpoint = ChatWireContract.endpoint(nsid)
            ?: throw CanonicalChatRequestException("Unknown canonical chat endpoint: $nsid")
        if (endpoint.method != "POST") {
            throw CanonicalChatRequestException("$nsid is not a signed mutation")
        }
        val expectedOperation = operationFor(nsid)
            ?: throw CanonicalChatRequestException("$nsid is not a supported signed mutation")
        if (expectedOperation != operation) {
            throw CanonicalChatRequestException(
                "$nsid requires $expectedOperation, received $operation",
            )
        }
        if (!session.isSendAllowed(did)) {
            throw CanonicalChatBindingUnavailableException(nsid)
        }
        val preparer = signedRequestPreparer
            ?: throw CanonicalChatBindingUnavailableException("signedFfi")
        val prepared = preparer.prepare(session.signingContext(did), operation, bodyJson)
        if (prepared.operation != operation || prepared.method != "POST" ||
            prepared.path != "/xrpc/$nsid" || prepared.body == null
        ) {
            throw CanonicalChatRequestException("signed FFI returned an invalid $nsid request")
        }
        val request = session.beginRequest(did, forMutation = true)
        val response = session.callGateway(
            ChatGatewayRequest(
                nsid = nsid,
                method = "POST",
                headers = request.headers,
                body = prepared.body,
                queryItems = queryItems,
            ),
        )
        session.observe(response, request)
        if (response.status !in 200..299) {
            throw ChatGatewayException(
                response.protocolError() ?: ChatProtocolError.Other("HTTP${response.status}", null),
            )
        }
        return response
    }

    private fun operationFor(nsid: String): CleanChatOperationFfi? = when (nsid) {
        "blue.catbird.chat.publishDirectRequestKeys" -> CleanChatOperationFfi.PUBLISH_DIRECT_REQUEST_KEYS
        "blue.catbird.chat.prepareDirectRequest" -> CleanChatOperationFfi.PREPARE_DIRECT_REQUEST
        "blue.catbird.chat.publishDirectRequest" -> CleanChatOperationFfi.PUBLISH_DIRECT_REQUEST
        "blue.catbird.chat.cancelDirectRequestPreparation" -> CleanChatOperationFfi.CANCEL_DIRECT_REQUEST_PREPARATION
        "blue.catbird.chat.acceptConversation" -> CleanChatOperationFfi.ACCEPT_CONVERSATION
        "blue.catbird.chat.acknowledgeWelcome" -> CleanChatOperationFfi.ACKNOWLEDGE_WELCOME
        "blue.catbird.chat.activateReset" -> CleanChatOperationFfi.ACTIVATE_RESET
        "blue.catbird.chat.cancelLeafRecovery" -> CleanChatOperationFfi.CANCEL_LEAF_RECOVERY
        "blue.catbird.chat.cancelLeave" -> CleanChatOperationFfi.CANCEL_LEAVE
        "blue.catbird.chat.closeConversation" -> CleanChatOperationFfi.CLOSE_CONVERSATION
        "blue.catbird.chat.createConversation" -> CleanChatOperationFfi.CREATE_CONVERSATION
        "blue.catbird.chat.deleteBlob" -> CleanChatOperationFfi.DELETE_BLOB
        "blue.catbird.chat.sendMessage" -> CleanChatOperationFfi.SEND_MESSAGE
        "blue.catbird.chat.prepareBlobUpload" -> CleanChatOperationFfi.PREPARE_BLOB_UPLOAD
        "blue.catbird.chat.publishTyping" -> CleanChatOperationFfi.PUBLISH_TYPING

        "blue.catbird.chat.rejectWelcome" -> CleanChatOperationFfi.REJECT_WELCOME
        "blue.catbird.chat.replenishKeyPackages" -> CleanChatOperationFfi.REPLENISH_KEY_PACKAGES
        "blue.catbird.chat.requestLeafRecovery" -> CleanChatOperationFfi.REQUEST_LEAF_RECOVERY
        "blue.catbird.chat.enrollDevice" -> CleanChatOperationFfi.ENROLL_DEVICE
        "blue.catbird.chat.requestLeave" -> CleanChatOperationFfi.REQUEST_LEAVE
        "blue.catbird.chat.requestReset" -> CleanChatOperationFfi.REQUEST_RESET
        "blue.catbird.chat.revokeDevice" -> CleanChatOperationFfi.REVOKE_DEVICE
        "blue.catbird.chat.submitTransition" -> CleanChatOperationFfi.SUBMIT_TRANSITION
        else -> null
    }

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
        val isRawBlobUpload = nsid == "blue.catbird.chat.uploadBlob"
        if (normalizedMethod == "POST" && !establishesCapability && !isRawBlobUpload && signedRequestPreparer != null) {
            // Once the generated FFI adapter is installed, a raw body is never
            // an acceptable mutation path. Callers must provide the generated
            // inner DTO to [callSigned], which owns transcript preparation.
            throw CanonicalChatBindingUnavailableException("signedFfi:$nsid")
        }
        if (normalizedMethod == "POST" && !establishesCapability && !session.isSendAllowed(did)) {
            // Fail closed for mutations: the gate only opens on server-enrollment
            // evidence plus an observed signer thumbprint. Without both, a write
            // must not reach the transport.
            throw CanonicalChatBindingUnavailableException(nsid)
        }

        val request = session.beginRequest(
            did,
            forMutation = normalizedMethod == "POST" && !establishesCapability,
        )
        val response = session.callGateway(
            ChatGatewayRequest(
                nsid = nsid,
                method = normalizedMethod,
                headers = request.headers,
                body = body,
                queryItems = queryItems,
            ),
        )
        session.observe(response, request)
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

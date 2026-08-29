package blue.catbird.mls.chatv2

/**
 * The clean-chat failures this client must react to structurally, as opposed to
 * merely surface.
 *
 * The 32 endpoints declare 91 distinct XRPC error names between them. Most are
 * ordinary operation failures that belong to a call site, not to the capability
 * gate, so they arrive as [Other] and keep their exact name. Only the handful that
 * change what the client is *allowed to attempt next* get their own arm here —
 * classifying more than that would spread gate logic across the codebase, which is
 * the thing [CleanChatGate] exists to prevent.
 */
sealed class ChatProtocolError(val errorName: String, val message: String?) {

    /**
     * The delivery service has not been cut over. Declared by all 32 endpoints and
     * returned before authentication is even examined, so it is the signal that the
     * whole protocol is unavailable rather than that this call was bad.
     */
    class CutoverRequired(message: String?) : ChatProtocolError("CutoverRequired", message)

    /**
     * Nest rejected the device-id header against the session's authorized binding
     * (HTTP 403). Nest-originated, not a delivery-service error: the call never left
     * the gateway.
     */
    class DeviceNotAuthorized(message: String?) :
        ChatProtocolError("ChatDeviceNotAuthorized", message)

    /** This device has no delivery-service registration; enrollment must run first. */
    class DeviceNotRegistered(message: String?) :
        ChatProtocolError("DeviceNotRegistered", message)

    /** Terminal for this device. Revocation is immutable; a new device is the only path. */
    class DeviceRevoked(message: String?) : ChatProtocolError("DeviceRevoked", message)

    /**
     * The stored authentication generation moved on, which is what a rebind resolves.
     * Recoverable, unlike [DeviceRevoked].
     */
    class AuthenticationGenerationConflict(message: String?) :
        ChatProtocolError("AuthenticationGenerationConflict", message)

    /** Any other declared error, carried through with its exact name. */
    class Other(errorName: String, message: String?) : ChatProtocolError(errorName, message)

    companion object {
        /**
         * Classify an XRPC error body. [name] is the wire `error` field; unknown names
         * are preserved rather than collapsed, because an unrecognized error must never
         * read as a recognized one.
         */
        fun from(name: String, message: String? = null): ChatProtocolError = when (name) {
            "CutoverRequired" -> CutoverRequired(message)
            "ChatDeviceNotAuthorized" -> DeviceNotAuthorized(message)
            "DeviceNotRegistered" -> DeviceNotRegistered(message)
            "DeviceRevoked" -> DeviceRevoked(message)
            "AuthenticationGenerationConflict" -> AuthenticationGenerationConflict(message)
            else -> Other(name, message)
        }
    }
}

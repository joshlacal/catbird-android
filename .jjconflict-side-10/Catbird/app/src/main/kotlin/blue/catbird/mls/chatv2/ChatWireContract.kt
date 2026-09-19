package blue.catbird.mls.chatv2

/**
 * The client half of the clean-chat wire contract with nest.
 *
 * Nest is a *minting proxy*, not a token vendor: the client calls
 * `<nest>/xrpc/blue.catbird.chat.*` with its ordinary nest session, and nest mints
 * the sender-constrained access token and the DPoP proof itself, under a per-device
 * key only nest holds. No chat token ever reaches this process, so there is nothing
 * here to cache, expire, or refresh — the <=120s token lifetime is entirely internal
 * to nest.
 *
 * What the client does owe, and what this file describes, is four things: a device
 * identifier on every request, the thumbprint nest echoes back, the endpoint's
 * canonical method, and the knowledge that two endpoints are not ordinary calls.
 */
object ChatWireContract {

    const val NSID_PREFIX: String = "blue.catbird.chat"

    /**
     * Client-supplied device identity, required on every chat request. Nest checks it
     * against the session's authorized device binding and answers a mismatch with
     * HTTP 403 [ChatProtocolError.DeviceNotAuthorized].
     */
    const val DEVICE_ID_HEADER: String = "x-catbird-chat-device-id"

    /**
     * Echoed by nest on every intercepted response, carrying the thumbprint it signed
     * with. This is the only way the client learns that nest rotated its key.
     */
    const val DPOP_JKT_HEADER: String = "x-catbird-chat-dpop-jkt"

    /**
     * The single accepted value of the additive `chat_purpose` parameter on nest's
     * existing `/auth/login`. First enrollment requires a fresh purpose-bound
     * `authorization_code` flow; session restore, token refresh, cookie exchange, and
     * an already-open session are all explicitly incapable of creating the evidence.
     */
    const val ENROLLMENT_PURPOSE: String = "blue.catbird.chat.enrollDevice"

    /**
     * Which credential shape an endpoint admits. The client never builds these, but it
     * must know which endpoints are not ordinary: two need a signed body bound to a
     * thumbprint from [ChatRoute.DeviceKeyPreflight], and one is not proxied at all.
     */
    enum class AuthClass {
        /** Reads, signed procedures, replenishment. */
        ORDINARY,

        /** The one-use ticket mint authorizes the realtime direct upgrade. */
        SUBSCRIPTION_TICKET,

        /** `enrollDevice`: needs a completed purpose-bound OAuth flow plus a signed body. */
        ENROLLMENT,

        /** `rebindDeviceAuthentication`: signed body naming nest's newly staged key. */
        REBIND,

        /** `subscribeEvents`: nest refuses it; the client dials the delivery service directly. */
        TICKET_ONLY,
    }

    /**
     * An endpoint's canonical method, which the endpoint owns rather than the caller.
     * Nest binds the DPoP proof's `htm` to this value and enforces the profile at its
     * own edge, so a wrong verb is a 400 from the gateway that the delivery service
     * never sees. Exactly 11 endpoints are GET; every other non-socket endpoint is POST,
     * including `getSubscriptionTicket` despite its name.
     *
     * That strictness is also what makes a GET against the two POST-profile bootstrap
     * endpoints a safe, route-free preflight channel: it could never be mistaken for a
     * real call.
     */
    data class Endpoint(
        val nsid: String,
        val method: String?,
        val authClass: AuthClass,
    )

    private fun get(nsid: String) = Endpoint(nsid, "GET", AuthClass.ORDINARY)

    private fun post(nsid: String) = Endpoint(nsid, "POST", AuthClass.ORDINARY)

    /** Canonical chat endpoints, including encrypted request wire version 2. */
    val ENDPOINTS: Map<String, Endpoint> = listOf(
        Endpoint("$NSID_PREFIX.enrollDevice", "POST", AuthClass.ENROLLMENT),
        Endpoint("$NSID_PREFIX.rebindDeviceAuthentication", "POST", AuthClass.REBIND),
        Endpoint("$NSID_PREFIX.subscribeEvents", null, AuthClass.TICKET_ONLY),
        post("$NSID_PREFIX.acceptConversation"),
        post("$NSID_PREFIX.publishDirectRequestKeys"),
        post("$NSID_PREFIX.prepareDirectRequest"),
        post("$NSID_PREFIX.publishDirectRequest"),
        get("$NSID_PREFIX.getDirectRequestOutcome"),
        post("$NSID_PREFIX.cancelDirectRequestPreparation"),
        post("$NSID_PREFIX.acknowledgeWelcome"),
        post("$NSID_PREFIX.activateReset"),
        post("$NSID_PREFIX.cancelLeafRecovery"),
        post("$NSID_PREFIX.cancelLeave"),
        post("$NSID_PREFIX.closeConversation"),
        Endpoint("$NSID_PREFIX.getSubscriptionTicket", "POST", AuthClass.SUBSCRIPTION_TICKET),
        post("$NSID_PREFIX.createConversation"),
        post("$NSID_PREFIX.deleteBlob"),
        post("$NSID_PREFIX.prepareBlobUpload"),
        post("$NSID_PREFIX.publishTyping"),
        post("$NSID_PREFIX.rejectWelcome"),
        post("$NSID_PREFIX.replenishKeyPackages"),
        post("$NSID_PREFIX.requestLeafRecovery"),
        post("$NSID_PREFIX.requestLeave"),
        post("$NSID_PREFIX.requestReset"),
        post("$NSID_PREFIX.revokeDevice"),
        post("$NSID_PREFIX.sendMessage"),
        post("$NSID_PREFIX.submitTransition"),
        post("$NSID_PREFIX.uploadBlob"),
        post("$NSID_PREFIX.updatePushToken"),
        get("$NSID_PREFIX.getBlob"),
        get("$NSID_PREFIX.getBlobUsage"),
        get("$NSID_PREFIX.getConversationState"),
        get("$NSID_PREFIX.getConversations"),
        get("$NSID_PREFIX.getDevices"),
        get("$NSID_PREFIX.getDeviceKey"),
        get("$NSID_PREFIX.getEntries"),
        get("$NSID_PREFIX.getLeafRecoveryInbox"),
        get("$NSID_PREFIX.getOwnDevices"),
        get("$NSID_PREFIX.getPendingWelcomes"),
    ).associateBy(Endpoint::nsid)

    /**
     * True for any NSID in the chat namespace, known or not — deliberately broader
     * than [endpoint], and matching nest's `is_chat_lexicon` byte for byte.
     *
     * The breadth is the point on nest's side: once the exchanger is enabled, an
     * unrecognized `blue.catbird.chat.*` method is refused rather than forwarded to the
     * user's PDS as an ordinary ATProto call. Keeping the same shape here means a
     * client-side namespace check can never disagree with the gateway's about whether
     * something is a chat call, only about whether it is a *known* one.
     */
    fun isChatLexicon(nsid: String): Boolean =
        nsid.length > NSID_PREFIX.length &&
            nsid.startsWith(NSID_PREFIX) &&
            nsid[NSID_PREFIX.length] == '.'

    /** True only for a declared endpoint in the closed set. */
    fun isKnownEndpoint(nsid: String): Boolean = ENDPOINTS.containsKey(nsid)

    fun endpoint(nsid: String): Endpoint? = ENDPOINTS[nsid]
}

/** How a client call to a given NSID must be dispatched. */
sealed interface ChatRoute {

    /** An ordinary proxied call: session auth plus the device-id header. */
    data class Proxied(val endpoint: ChatWireContract.Endpoint) : ChatRoute

    /**
     * A GET against `enrollDevice` or `rebindDeviceAuthentication`, which nest answers
     * itself with the thumbprint of the key it will sign with. A client cannot
     * construct either signed body without this, because nest is the sole holder of
     * that key.
     */
    data class DeviceKeyPreflight(val slot: KeySlot) : ChatRoute

    /**
     * `subscribeEvents`, which nest refuses by design (locked decision D6b: nest never
     * proxies the upgrade). Authorize it with a one-use ticket from
     * `getSubscriptionTicket`, which *is* DPoP'd through nest, then open the socket
     * against the delivery service directly.
     *
     * Take the delivery-service origin from the refusal body or the ticket response —
     * nest's refusal spells out the exact `wss://` URL it derives from its configured
     * external base. Hardcoding an origin here would pin a second host into the client
     * that only nest's configuration actually knows.
     */
    data object DirectToDeliveryService : ChatRoute

    enum class KeySlot {
        /** The key ordinary calls use, created on first ask. Field name `dpopJkt`. */
        ACTIVE,

        /** A freshly staged replacement for a rebind body. Field name `newDpopJkt`. */
        ROTATION,
    }
}

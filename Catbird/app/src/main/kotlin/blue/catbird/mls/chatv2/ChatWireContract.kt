package blue.catbird.mls.chatv2

/**
 * The client half of the clean-chat wire contract with nest.
 *
 * The client calls `<nest>/xrpc/blue.catbird.chat.*` with its ordinary opaque
 * gateway session. Nest forwards the request to the user's PDS with the exact
 * MLS AppView service reference; the PDS creates short-lived service auth.
 *
 * Rust owns canonical device-scoped query/body fields and mutation signatures.
 * This file only closes the route/method set and identifies ticket-only transport.
 */
object ChatWireContract {

    const val NSID_PREFIX: String = "blue.catbird.chat"

    /**
     * Which transport shape an endpoint admits. Account authorization always belongs
     * to the gateway/PDS; signed procedure bodies belong to Rust.
     */
    enum class AuthClass {
        /** Reads, signed procedures, replenishment. */
        ORDINARY,

        /** The one-use ticket mint authorizes the realtime direct upgrade. */
        SUBSCRIPTION_TICKET,

        /** `enrollDevice`: standard service auth plus a Rust-signed generation-zero body. */
        ENROLLMENT,

        /** `subscribeEvents`: nest refuses it; the client dials the delivery service directly. */
        TICKET_ONLY,
    }

    /**
     * An endpoint's canonical method, which the endpoint owns rather than the caller.
     * Exactly 9 endpoints are GET; every other non-socket endpoint is POST, including
     * `getSubscriptionTicket` despite its name.
     */
    data class Endpoint(
        val nsid: String,
        val method: String?,
        val authClass: AuthClass,
    )

    private fun get(nsid: String) = Endpoint(nsid, "GET", AuthClass.ORDINARY)

    private fun post(nsid: String) = Endpoint(nsid, "POST", AuthClass.ORDINARY)

    /** All 32 clean-chat endpoints, keyed by NSID. */
    val ENDPOINTS: Map<String, Endpoint> = listOf(
        Endpoint("$NSID_PREFIX.enrollDevice", "POST", AuthClass.ENROLLMENT),
        Endpoint("$NSID_PREFIX.subscribeEvents", null, AuthClass.TICKET_ONLY),
        post("$NSID_PREFIX.acceptConversation"),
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
        get("$NSID_PREFIX.getBlob"),
        get("$NSID_PREFIX.getBlobUsage"),
        get("$NSID_PREFIX.getConversationState"),
        get("$NSID_PREFIX.getConversations"),
        get("$NSID_PREFIX.getDevices"),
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

    /** True only for one of the 32 endpoints in the closed set. */
    fun isKnownEndpoint(nsid: String): Boolean = ENDPOINTS.containsKey(nsid)

    fun endpoint(nsid: String): Endpoint? = ENDPOINTS[nsid]
}

/** How a client call to a given NSID must be dispatched. */
sealed interface ChatRoute {

    /** An ordinary proxied call through the existing authenticated gateway. */
    data class Proxied(val endpoint: ChatWireContract.Endpoint) : ChatRoute

    /**
     * `subscribeEvents`, which nest refuses by design (locked decision D6b: nest never
     * proxies the upgrade). Authorize it with a one-use ticket from
     * `getSubscriptionTicket`, which uses the ordinary proxied path, then open the socket
     * against the delivery service directly.
     *
     * Take the delivery-service origin from the refusal body or the ticket response —
     * nest's refusal spells out the exact `wss://` URL it derives from its configured
     * external base. Hardcoding an origin here would pin a second host into the client
     * that only nest's configuration actually knows.
     */
    data object DirectToDeliveryService : ChatRoute

}

package blue.catbird.data.auth

import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayAs

/**
 * Runs [send] so that the requests it makes go out as [did], whichever account this client
 * happens to be authorised as.
 *
 * The app keeps several accounts signed in at the gateway and one shared client, so "whoever
 * the client is right now" is not a safe choice of account for a request that changes an
 * account. An account signed in through the gateway is sent with its own stored session. An
 * account with no gateway session (direct sign-in) can only be reached through the shared
 * client, and only while that client is authorised as this very account; otherwise nothing is
 * sent and this throws.
 */
internal suspend fun <R> ATProtoClient.sendAs(did: String, send: suspend () -> R): R {
    var entered = false
    return try {
        gatewayAs(did) {
            entered = true
            send()
        }
    } catch (e: GatewayException.MissingSession) {
        if (entered) throw e
        if (networkService.getDid() != did) {
            throw IllegalStateException("No session to send as $did; nothing sent")
        }
        send()
    }
}

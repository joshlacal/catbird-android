package blue.catbird.mls

import blue.catbird.data.auth.AndroidGatewaySessionStore

/** Captures cached confidential-session lifecycle; no bearer material or refresh JWT crosses this seam. */
internal fun captureGatewayRuntimeAuthority(
    owner: String,
    sessions: AndroidGatewaySessionStore,
    strategy: () -> Any?,
    requireOwner: () -> Unit,
): () -> Unit {
    require(owner.isNotBlank())
    requireOwner()
    val capturedRevision = sessions.authorityRevision()
    val capturedStrategy = strategy()
    return {
        requireOwner()
        check(sessions.authorityRevision() == capturedRevision && strategy() === capturedStrategy) {
            "Gateway authority changed for MLS runtime"
        }
    }
}

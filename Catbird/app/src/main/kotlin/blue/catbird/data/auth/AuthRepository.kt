package blue.catbird.data.auth

import android.content.Context
import blue.catbird.mls.AccountPurgeIncompleteException
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.MlsSessionEvidence
import blue.catbird.mls.PartridgeAppHandoff
import blue.catbird.mls.RendezvousHandoffBundle
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.auth.gateway.GatewayScopeGrantMatching
import blue.catbird.petrel.auth.oauth.AuthorizationServerMetadata
import blue.catbird.petrel.auth.oauth.ClientAuthenticationMethod
import blue.catbird.petrel.auth.oauth.DeviceDelegationRequest
import blue.catbird.petrel.auth.oauth.DeviceDelegationResponse
import blue.catbird.petrel.auth.oauth.EphemeralDpopKey
import blue.catbird.petrel.auth.oauth.OAuthClient
import blue.catbird.petrel.auth.oauth.OAuthDeviceDelegation
import blue.catbird.petrel.auth.oauth.OAuthException
import blue.catbird.petrel.auth.oauth.ProtectedResourceMetadata
import blue.catbird.petrel.auth.oauth.RedeemDeviceDelegationOptions
import blue.catbird.petrel.auth.token.TokenRefreshResult
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.gatewayAttemptUpgradeRecovery
import blue.catbird.petrel.client.gatewayCancelScopeUpgrade
import blue.catbird.petrel.client.gatewayCheckSession
import blue.catbird.petrel.client.gatewayCompleteScopeUpgrade
import blue.catbird.petrel.client.gatewayFetchGrantedScopes
import blue.catbird.petrel.client.gatewayHandleCallback
import blue.catbird.petrel.client.gatewayIsPermissionCallbackUrl
import blue.catbird.petrel.client.gatewayLogoutViaStrategy
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.client.gatewayStartOAuthFlow
import blue.catbird.petrel.client.gatewayStartOAuthFlowForSignUp
import blue.catbird.petrel.client.gatewayStartScopeUpgrade
import blue.catbird.petrel.client.onSessionInvalidated
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveDidParameters
import blue.catbird.petrel.generated.ComAtprotoSpaceListSpacesParameters
import blue.catbird.petrel.generated.listSpaces
import blue.catbird.petrel.generated.resolveDid
import blue.catbird.services.notifications.BskyPushRegistrar
import blue.catbird.services.notifications.FirebaseMessagingSupport
import blue.catbird.workers.BskyPushTokenSyncWorker
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.net.URI
import java.util.concurrent.atomic.AtomicLong

/**
 * Repository for handling Authentication and initializing the MLS Core stack.
 *
 * Supports both gateway-based authentication (current production flow) and
 * full OAuth 2.0 with PKCE via Petrel's [blue.catbird.petrel.auth.oauth.AuthenticationService].
 */
class AuthRepository(
    private val context: Context,
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
    private val databaseProvider: blue.catbird.di.DatabaseProvider,
    private val gatewaySessionStore: AndroidGatewaySessionStore,
    private val accountManager: AccountManager,
    private val mlsImageCache: MLSImageCache? = null,
) {
    companion object {
        private const val TAG = "AuthRepository"
        private const val GATEWAY_LOOKUP_TIMEOUT_MS = 5_000L
        private const val TEARDOWN_NETWORK_TIMEOUT_MS = 5_000L
        private const val BSKY_APPVIEW_DID = "did:web:api.bsky.app#bsky_appview"
        private const val BSKY_CHAT_DID = "did:web:api.bsky.chat#bsky_chat"
        private const val MLS_CHAT_DID = "did:web:chat.catbird.blue#atproto_mls"

        const val LOCAL_WIPE_INCOMPLETE_MESSAGE =
            "Your account was closed and you are signed out, but some encrypted chat files could not be removed from " +
                "this device. Their keys were destroyed, so they cannot be read. Clearing the app's storage in system " +
                "settings removes them."

        /**
         * Base ATProto scopes bundled alongside Partridge/Spaces scopes on fresh OAuth logins
         * so new sign-ins never require a secondary scope-upgrade roundtrip.
         */
        val DEFAULT_BASE_OAUTH_SCOPES: List<String> =
            listOf(
                "atproto",
                "transition:generic",
                "transition:chat.bsky",
            )

        /**
         * Partridge/Spaces scopes bundled upfront on fresh logins and requested via
         * progressive `/auth/upgrade` on existing sessions.
         */
        val UPFRONT_PARTRIDGE_OAUTH_SCOPES: List<String> = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES

        /**
         * Builds the canonical space-delimited OAuth `scope` string for fresh logins and
         * device-delegation requests, bundling Partridge/Spaces scopes upfront.
         */
        fun buildUpfrontOAuthScopeString(additionalScopes: Collection<String> = emptyList()): String {
            val ordered = LinkedHashSet<String>()
            DEFAULT_BASE_OAUTH_SCOPES.forEach { ordered.add(it) }
            UPFRONT_PARTRIDGE_OAUTH_SCOPES.forEach { ordered.add(it) }
            additionalScopes.map(String::trim).filter(String::isNotEmpty).forEach { ordered.add(it) }
            return ordered.joinToString(" ")
        }

        private val WELL_KNOWN_JSON =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            }
    }

    internal fun pdsEndpointFromDidDocument(
        accountDid: String,
        didDocument: JsonElement,
    ): String? {
        val canonicalDid = MlsSdkManager.stripDidFragment(accountDid)
        val document = runCatching { didDocument.jsonObject }.getOrNull() ?: return null
        val documentDid = document["id"]?.jsonPrimitive?.contentOrNull
        if (!MlsSdkManager.canonicalDidEquals(documentDid, canonicalDid)) return null
        val services = runCatching { document["service"]?.jsonArray }.getOrNull() ?: return null
        return services.firstNotNullOfOrNull { element ->
            val service = runCatching { element.jsonObject }.getOrNull() ?: return@firstNotNullOfOrNull null
            val id = service["id"]?.jsonPrimitive?.contentOrNull
            val type = service["type"]?.jsonPrimitive?.contentOrNull
            val endpoint = service["serviceEndpoint"]?.jsonPrimitive?.contentOrNull
            if (
                (id == "#atproto_pds" || id == "$canonicalDid#atproto_pds") &&
                type == "AtprotoPersonalDataServer" &&
                isSafePdsEndpoint(endpoint)
            ) {
                endpoint!!.trim().trimEnd('/')
            } else {
                null
            }
        }
    }

    private fun isSafePdsEndpoint(raw: String?): Boolean {
        val uri = runCatching { URI(raw?.trim().orEmpty()) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null &&
            uri.query == null &&
            uri.fragment == null
    }

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val authState: StateFlow<AuthState> = _authState

    private val _incompleteWipeNotice = MutableStateFlow<LocalWipeOutcome.Incomplete?>(null)

    /**
     * Non-null after any sign-out, removal or purge left encrypted chat files on disk.
     * Kept until the user dismisses it through [acknowledgeIncompleteWipe], so callers that
     * navigate to the sign-in screen do not lose the warning when their own screen closes.
     */
    val incompleteWipeNotice: StateFlow<LocalWipeOutcome.Incomplete?> = _incompleteWipeNotice.asStateFlow()

    private val _scopeUpgradeVersion = MutableStateFlow(0L)
    val scopeUpgradeVersion: StateFlow<Long> = _scopeUpgradeVersion.asStateFlow()

    private val _lastScopeUpgradeError = MutableStateFlow<String?>(null)
    val lastScopeUpgradeError: StateFlow<String?> = _lastScopeUpgradeError.asStateFlow()

    private val circleAppViewAuthorizedDids = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    /**
     * Deferred Partridge E2EE handoff received over P2 QR rendezvous when the user's PDS/AS
     * did not advertise `atproto_device_delegation_endpoint` and the client fell back to
     * standard OAuth. Applied automatically as soon as MLS initializes for the same DID.
     */
    @Volatile
    private var pendingQrAppHandoff: Pair<String, PartridgeAppHandoff>? = null

    private val unauthenticatedDiscoveryHttp: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    fun currentAuthenticatedDidOrNull(): String? = (_authState.value as? AuthState.Authenticated)?.did

    fun clearScopeUpgradeError() {
        _lastScopeUpgradeError.value = null
    }

    fun acknowledgeIncompleteWipe() {
        _incompleteWipeNotice.value = null
    }

    private val stateLock = Any()

    /**
     * Serialises every step that decides, or depends on, which account the gateway client,
     * the session stores and the MLS manager point at.
     *
     * Held for the whole of a sign-out, removal or purge ([exclusiveAccountTeardown]), and
     * briefly by restore, switch and login while they pick an account and bind to it
     * ([claimAccount]). So a restore, switch or login either sees a teardown finished, or is
     * fenced by it.
     *
     * A teardown's network calls (device retirement, push unregistration, OAuth and gateway
     * logout) stay under the lock. The gateway logout and the push unregistration both name
     * their account ([signOutOfGateway], [unregisterPushFor]) and go out with that account's
     * own session, so neither depends on which account the session store has selected or the
     * gateway client is authorised as.
     * Each is bounded: device retirement by [MlsSdkManager.DEFAULT_RETIRE_DEVICE_TIMEOUT_MS],
     * the rest by [teardownNetworkTimeoutMs] each. Nothing unbounded runs under the lock; the
     * FCM token lookup (up to 20 s, and independent of the selection) happens before it is taken.
     */
    private val selectionMutex = Mutex()

    /** Upper bound for each network call a teardown makes while it holds [selectionMutex]. */
    internal var teardownNetworkTimeoutMs: Long = TEARDOWN_NETWORK_TIMEOUT_MS

    private val stateGeneration = AtomicLong(0L)

    @Volatile
    private var inFlightOwner: Long = 0L

    @Volatile
    private var inFlightDid: String? = null

    init {
        atProtoClient.onSessionInvalidated = { did ->
            synchronized(stateLock) {
                val currentActiveDid = (_authState.value as? AuthState.Authenticated)?.did
                val isTarget =
                    (currentActiveDid != null && currentActiveDid == did) ||
                        (inFlightDid != null && inFlightDid == did)
                if (isTarget) {
                    Timber.w("Gateway session for $did was invalidated — transitioning to Unauthenticated")
                    stateGeneration.incrementAndGet()
                    inFlightOwner = 0L
                    inFlightDid = null
                    mlsImageCache?.evictAccount(did)
                    sessionManager.clearSession()
                    resetGatewayClient()
                    _authState.value = AuthState.Unauthenticated
                } else {
                    Timber.i("Ignored session invalidation for non-active DID: $did (active=$currentActiveDid, inFlight=$inFlightDid)")
                }
            }
        }
    }

    private fun clearInFlightIfOwned(generation: Long) {
        synchronized(stateLock) {
            if (inFlightOwner == generation) {
                inFlightOwner = 0L
                inFlightDid = null
            }
        }
    }

    private fun sameAccount(
        a: String?,
        b: String?,
    ): Boolean = a != null && b != null && (a == b || MlsSdkManager.canonicalDidEquals(a, b))

    /**
     * Caller holds [selectionMutex]. Binds the operation that owns [generation] to [did] and
     * returns the account's MLS wipe revision, which the operation later presents at the MLS
     * hand-off. Returns null when the operation was superseded.
     *
     * From here on a teardown of [did] finds the operation through [inFlightDid] and supersedes
     * it, and the stale revision makes the MLS manager refuse its hand-off even when it has
     * already passed its last [stateGeneration] check.
     */
    private fun claimAccount(
        generation: Long,
        did: String,
    ): Long? {
        val revision = mlsSdkManager.accountRevision(did)
        synchronized(stateLock) {
            if (generation != stateGeneration.get()) return null
            if (inFlightOwner == generation) inFlightDid = did
        }
        return revision
    }

    /**
     * Caller holds [selectionMutex]. First step of a removal or purge of [did]: fences the
     * account in the MLS manager (stale hand-offs are refused, its storage cannot be reopened)
     * and supersedes the operation that published it or is bringing it up.
     *
     * It also places the MLS manager's teardown hold on [did], before anything is published.
     * The caller releases it with `mlsSdkManager.endAccountTeardown(did)` in a `finally`.
     *
     * @return true when [did] was the published or in-flight account and is now signed out.
     */
    private fun fenceAccount(did: String): Boolean {
        mlsSdkManager.beginAccountTeardown(did)
        mlsSdkManager.invalidateAccount(did)
        val signedOut =
            synchronized(stateLock) {
                val active = (_authState.value as? AuthState.Authenticated)?.did
                if (sameAccount(active, did) || sameAccount(inFlightDid, did)) {
                    stateGeneration.incrementAndGet()
                    inFlightOwner = 0L
                    inFlightDid = null
                    _authState.value = AuthState.Unauthenticated
                    true
                } else {
                    false
                }
            }
        if (signedOut) {
            runCatching { cancelMLSWork() }
                .onFailure { Timber.w("MLS WorkManager cancellation failed: ${it.message}") }
        }
        return signedOut
    }

    /**
     * Caller holds [selectionMutex]. First step of a sign-out: supersedes every in-flight
     * operation, publishes [AuthState.Unauthenticated] and fences the signed-out account in the
     * MLS manager. Returns the account being signed out, if one is known.
     *
     * The account is, in order: the published signed-in account; the account an in-flight
     * restore, sign-in or switch is bringing up; the account of the cached session. The session
     * store's selection is deliberately not consulted. It can name a saved account that is not
     * signed in (left selected behind the sign-in screen, or selected a moment ago by removing
     * the account before it), and a sign-out must never tear that one down.
     */
    private fun beginSignOut(): String? {
        val did =
            synchronized(stateLock) {
                val inFlight = inFlightDid
                stateGeneration.incrementAndGet()
                inFlightOwner = 0L
                inFlightDid = null
                val did =
                    (_authState.value as? AuthState.Authenticated)?.did
                        ?: inFlight
                        ?: sessionManager.getGatewaySession()?.did?.takeIf { it.isNotBlank() }
                // Before "signed out" is published: the app closes the MLS client when it sees
                // that, and the teardown still needs the client to retire the device. Takes no
                // lock. The caller releases the hold with endAccountTeardown in a `finally`.
                did?.let { mlsSdkManager.beginAccountTeardown(it) }
                _authState.value = AuthState.Unauthenticated
                did
            }
        did?.let { mlsSdkManager.invalidateAccount(it) }
        runCatching { cancelMLSWork() }
            .onFailure { Timber.w("MLS WorkManager cancellation failed: ${it.message}") }
        return did
    }

    /**
     * Runs a sign-out, removal or purge as one unit under [selectionMutex].
     *
     * Not cancellable: these are usually launched from a screen that the sign-out itself tears
     * down, and a teardown abandoned halfway would leave an account fenced but not wiped. It
     * still ends, because every network call inside is bounded.
     */
    private suspend fun <T> exclusiveAccountTeardown(block: suspend () -> T): T =
        withContext(Dispatchers.IO + NonCancellable) {
            selectionMutex.withLock { block() }
        }

    /** Runs one best-effort teardown network call for at most [teardownNetworkTimeoutMs]. */
    private suspend fun boundedTeardownCall(
        label: String,
        block: suspend () -> Unit,
    ): Boolean {
        val finished =
            try {
                withTimeoutOrNull(teardownNetworkTimeoutMs) {
                    block()
                    true
                }
            } catch (e: Exception) {
                Timber.w("$label failed: ${e.message}")
                return false
            }
        if (finished == null) {
            Timber.w("$label did not finish within ${teardownNetworkTimeoutMs}ms; continuing the teardown")
        }
        return finished == true
    }

    /**
     * The spelling under which the session store holds [did]. The store and Petrel's gateway
     * strategy key sessions by the exact string, while the app treats two spellings of one
     * account as the same ([sameAccount]). A named gateway call made with the wrong spelling
     * would find no session and silently do nothing.
     */
    private suspend fun storedDidFor(did: String): String =
        try {
            val stored = gatewaySessionStore.getAllDids()
            if (did in stored) did else stored.firstOrNull { sameAccount(it, did) } ?: did
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w("Could not read the stored accounts while looking up $did: ${e.message}")
            did
        }

    /**
     * Caller holds [selectionMutex] and has just signed [did] out. Revokes [did]'s gateway
     * session and deletes its stored copy, and never another account's.
     *
     * The strategy is told which account to log out. It reads that account's session and
     * revokes it in one step under its own lock, so nothing can redirect the logout: not a
     * superseded switch that is still restoring its target, and not a selection that
     * [AccountManager.removeAccount] moved to the next saved account. The selection and the
     * client's authorisation are cleared only when they are [did]'s. When [did] has no stored
     * session, no request is made.
     *
     * There is no form of this without an account. The strategy's plain logout revokes
     * whichever account the session store has selected, which with nobody signed in is some
     * saved account that nobody asked to sign out; see [clearClientAuthorization] for that case.
     */
    private suspend fun signOutOfGateway(did: String) {
        boundedTeardownCall("Gateway logout") {
            atProtoClient.gatewayLogoutViaStrategy(storedDidFor(did))
        }
    }

    /**
     * Caller holds [selectionMutex] and has just published [AuthState.Unauthenticated] with no
     * account known to sign out. Leaves the shared client holding nobody's credentials, without
     * a gateway request and without touching any stored session. ([resetGatewayClient] alone
     * does not do this: it switches the client's mode and leaves its bearer in place.)
     */
    private fun clearClientAuthorization() {
        atProtoClient.networkService.authorizationHeader = null
        atProtoClient.networkService.authenticatedDID = null
    }

    /**
     * Caller holds [selectionMutex] and has just signed [did] out. Unregisters this device's
     * Bluesky push token for [did]. The registrar sends the request as [did], with that
     * account's own gateway session, whichever account the gateway client is authorised as.
     */
    private suspend fun unregisterPushFor(
        pushToken: String,
        did: String,
    ) {
        val registrar = BskyPushRegistrar(context, atProtoClient, gatewaySessionStore)
        boundedTeardownCall("Push unregistration") { registrar.unregister(pushToken, storedDidFor(did)) }
    }

    private fun commitGatewaySession(
        generation: Long,
        did: String,
        sessionId: String,
        handle: String? = null,
    ): Boolean =
        synchronized(stateLock) {
            if (generation != stateGeneration.get()) {
                return false
            }
            sessionManager.saveGatewaySession(
                did = did,
                gatewaySessionId = sessionId,
                handle = handle ?: sessionManager.getGatewaySession()?.handle,
            )
            true
        }

    private fun commitOAuthSession(
        generation: Long,
        did: String,
        handle: String?,
    ): Boolean =
        synchronized(stateLock) {
            if (generation != stateGeneration.get()) {
                return false
            }
            sessionManager.saveOAuthSession(did = did, handle = handle)
            true
        }

    private fun publishAuthenticated(
        generation: Long,
        did: String,
    ): Boolean =
        synchronized(stateLock) {
            if (generation != stateGeneration.get()) {
                return false
            }
            _authState.value = AuthState.Authenticated(did)
            true
        }

    private fun publishUnauthenticated(generation: Long) =
        synchronized(stateLock) {
            if (generation == stateGeneration.get()) {
                sessionManager.clearSession()
                resetGatewayClient()
                _authState.value = AuthState.Unauthenticated
            }
        }

    private fun publishAuthFailed(
        generation: Long,
        message: String,
    ) = synchronized(stateLock) {
        if (generation == stateGeneration.get()) {
            resetGatewayClient()
            _authState.value = AuthState.AuthenticationFailed(message)
        }
    }

    /**
     * Undoes a switch that failed or was cancelled, unless another operation has superseded it
     * (that operation then owns the selection and the client).
     *
     * A switch moves three things to its target before it publishes: the session store's
     * selection, the account list's current account, and the shared client's authorisation.
     * All three go back. The selection returns to [prevDid], or to nothing when nothing was
     * selected. The client is authorised again as the account that is still signed in; if
     * nobody is, or that account has no stored gateway session to restore, the client is left
     * holding nobody's credentials. It is never left authorised as the switch's target, whose
     * requests would then go out under the signed-in account's name on screen.
     *
     * Not cancellable: a switch cancelled by its caller must be undone like a failed one.
     */
    private suspend fun performRollbackIfOwned(
        generation: Long,
        prevDid: String?,
        prevSession: GatewaySessionData? = null,
    ) = withContext(NonCancellable) {
        selectionMutex.withLock {
            val signedInDid =
                synchronized(stateLock) {
                    if (generation != stateGeneration.get()) return@withLock
                    stateGeneration.incrementAndGet()
                    (_authState.value as? AuthState.Authenticated)?.did
                }
            runCatching { gatewaySessionStore.setCurrentDid(prevDid) }
            runCatching { accountManager.setCurrent(prevDid) }
            runCatching { accountManager.refresh() }

            val restored =
                if (prevDid != null && sameAccount(signedInDid, prevDid)) {
                    runCatching {
                        withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
                            atProtoClient.gatewayRestoreSession(storedDidFor(prevDid))
                        }
                    }.onFailure { Timber.w("Could not re-authorise the client as $prevDid after a failed switch: ${it.message}") }
                        .getOrNull()
                } else {
                    null
                }
            if (restored == null) {
                synchronized(stateLock) {
                    resetGatewayClient()
                    clearClientAuthorization()
                }
            }
            restoreSessionRecord(prevDid, prevSession, restored)
        }
    }

    /**
     * Rollback half for the signed-in session record. A switch that failed after committing
     * its target's gateway session would otherwise leave [SessionManager] (which most screens
     * read for the active DID) naming the target while the app is still on [prevDid].
     */
    private fun restoreSessionRecord(
        prevDid: String?,
        prevSession: GatewaySessionData?,
        restoredSessionId: String?,
    ) {
        runCatching {
            val current = sessionManager.getGatewaySession()
            when {
                prevDid != null && restoredSessionId != null ->
                    sessionManager.saveGatewaySession(
                        did = prevSession?.did?.takeIf { sameAccount(it, prevDid) } ?: prevDid,
                        gatewaySessionId = restoredSessionId,
                        handle = prevSession?.handle,
                    )
                current == prevSession -> Unit
                prevSession != null ->
                    sessionManager.saveGatewaySession(prevSession.did, prevSession.gatewaySessionId, prevSession.handle)
                // No prior gateway record to put back: only drop a record the switch wrote.
                current != null && !sameAccount(current.did, prevDid) -> sessionManager.clearSession()
                else -> Unit
            }
        }.onFailure { Timber.w("Could not restore the session record after a failed switch: ${it.message}") }
    }

    private val mlsSdkManager by lazy {
        EntryPointAccessors
            .fromApplication(
                context.applicationContext,
                MlsSdkManagerEntryPoint::class.java,
            ).mlsSdkManager()
    }

    private fun resetGatewayClient() {
        atProtoClient.setAuthMode(AuthMode.Gateway)
    }

    private fun configureDefaultServiceDIDs() {
        atProtoClient.setServiceDID(BSKY_APPVIEW_DID, "app.bsky")
        atProtoClient.setServiceDID(BSKY_CHAT_DID, "chat.bsky")
    }

    /**
     * Hands [userDid]'s session to the MLS manager. [revision] comes from [claimAccount]; the
     * manager refuses the hand-off when the account was fenced or wiped after that claim.
     */
    private suspend fun initializeMLSCore(
        userDid: String,
        revision: Long,
    ) {
        try {
            handOffMlsSession(userDid, revision)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w("MLS session notification skipped for $userDid: ${e.message} — proceeding with Bluesky session")
        }
    }

    /**
     * Re-resolves MLS session evidence for the signed-in account [userDid]. Does nothing when
     * [userDid] is not the published account: only a sign-in, restore or switch may bring an
     * account's MLS state up, and a wiped account must not be revived from a settings screen.
     */
    suspend fun refreshMLSEligibility(userDid: String) {
        val revision = mlsSdkManager.accountRevision(userDid)
        val isSignedIn =
            synchronized(stateLock) {
                sameAccount((_authState.value as? AuthState.Authenticated)?.did, userDid)
            }
        if (!isSignedIn) {
            Timber.w("Ignored MLS eligibility refresh for an account that is not signed in")
            return
        }
        handOffMlsSession(userDid, revision)
    }

    private suspend fun handOffMlsSession(
        userDid: String,
        revision: Long,
    ) {
        if (!mlsSdkManager.isMlsChatEnabled()) {
            val accepted =
                mlsSdkManager.onAccountSessionAvailable(
                    did = userDid,
                    evidence =
                        MlsSessionEvidence(
                            accountPdsEndpoint = null,
                            authenticatedApiEndpoint = "",
                            pdsSupportsSpaces = null,
                            grantedOauthScopes = null,
                        ),
                    expectedRevision = revision,
                )
            if (!accepted) logRefusedHandOff()
            return
        }
        val authenticatedApiEndpoint =
            atProtoClient.networkService
                .getBaseUrl()
                .trim()
                .trimEnd('/')

        val evidence =
            try {
                resolveMlsSessionEvidence(userDid, authenticatedApiEndpoint)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("Could not refresh MLS eligibility for $userDid: ${e.message}")
                MlsSessionEvidence(
                    accountPdsEndpoint = null,
                    authenticatedApiEndpoint = authenticatedApiEndpoint,
                    pdsSupportsSpaces = null,
                    grantedOauthScopes = null,
                )
            }
        val accepted =
            mlsSdkManager.onAccountSessionAvailable(
                did = userDid,
                evidence = evidence,
                expectedRevision = revision,
            )
        if (accepted) {
            mlsSdkManager.enrollChatDeviceIfEligible(userDid)
            applyPendingQrAppHandoffIfMatched(userDid)
        } else {
            logRefusedHandOff()
        }
    }

    private suspend fun applyPendingQrAppHandoffIfMatched(userDid: String) {
        val pending = pendingQrAppHandoff ?: return
        if (!sameAccount(pending.first, userDid)) return
        val certJson = pending.second.siblingLeafCertJson.trim()
        if (certJson.isNotEmpty()) {
            runCatching { mlsSdkManager.storeOwnAdmissionProof(certJson) }
                .onSuccess {
                    pendingQrAppHandoff = null
                    Timber.i("Applied deferred QR sibling admission proof for $userDid")
                }.onFailure { err ->
                    Timber.w("Deferred QR sibling admission proof skipped: ${err.message}")
                }
        } else {
            pendingQrAppHandoff = null
        }
    }

    private fun logRefusedHandOff() {
        Timber.w("MLS manager refused the session hand-off: the account was signed out, removed or purged meanwhile")
    }

    private suspend fun resolveMlsSessionEvidence(
        userDid: String,
        authenticatedApiEndpoint: String,
    ): MlsSessionEvidence {
        val canonicalDid = MlsSdkManager.stripDidFragment(userDid)
        val sessionResponse =
            atProtoClient.networkService.performRequest<MlsGatewaySessionInfo>(
                method = "GET",
                endpoint = "$authenticatedApiEndpoint/auth/session",
                headers = mapOf("Accept" to "application/json"),
            )
        val session =
            sessionResponse.data?.takeIf {
                sessionResponse.responseCode in 200..299 &&
                    MlsSdkManager.canonicalDidEquals(it.did, canonicalDid)
            }
        val grantedScopes =
            session
                ?.grantedScopes
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.distinct()
                ?.takeIf { it.isNotEmpty() }

        val didDocument =
            if (session != null) {
                atProtoClient.com.atproto.identity
                    .resolveDid(
                        ComAtprotoIdentityResolveDidParameters(did = DID.parse(canonicalDid)),
                    ).data
                    ?.didDoc
            } else {
                null
            }
        val pdsEndpoint = didDocument?.let { pdsEndpointFromDidDocument(canonicalDid, it) }
        val hasRequiredScopes =
            grantedScopes?.let { granted ->
                MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.all { required ->
                    MlsSdkManager.scopeGranted(granted, required, canonicalDid)
                }
            } == true
        val pdsSupportsSpaces =
            if (pdsEndpoint != null && hasRequiredScopes) {
                val probe =
                    atProtoClient.com.atproto.space.listSpaces(
                        ComAtprotoSpaceListSpacesParameters(limit = 1),
                    )
                when (probe.responseCode) {
                    in 200..299 -> probe.data?.let { true }
                    404 -> false
                    else -> null
                }
            } else {
                null
            }

        return MlsSessionEvidence(
            accountPdsEndpoint = pdsEndpoint,
            authenticatedApiEndpoint = authenticatedApiEndpoint,
            pdsSupportsSpaces = pdsSupportsSpaces,
            grantedOauthScopes = grantedScopes,
        )
    }

    private fun scheduleAuthenticatedMLSWork() {
        MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(context)
    }

    private fun cancelMLSWork() {
        MLSAuthenticatedWorkScheduler.cancel(context)
    }

    /**
     * Wipes [userDid]'s local MLS state and reports what, if anything, is still on the device.
     * Both steps always run; a failure in one never skips the other.
     */
    private fun clearMLSData(userDid: String): LocalWipeOutcome {
        val leftovers = LinkedHashSet<String>()

        fun attempt(
            what: String,
            wipe: () -> Unit,
        ) {
            try {
                wipe()
            } catch (e: AccountPurgeIncompleteException) {
                leftovers += e.leftovers
            } catch (e: Exception) {
                leftovers += "$what (${e.message})"
            }
        }
        attempt("MLS image cache") { mlsImageCache?.evictAccount(userDid) }
        attempt("MLS account state") { mlsSdkManager.purgeAccountState(userDid) }
        attempt("MLS database files") { databaseProvider.deleteDatabase(userDid) }
        if (leftovers.isEmpty()) return LocalWipeOutcome.Complete
        Timber.e("Local encrypted chat wipe incomplete: ${leftovers.joinToString(", ")}")
        val outcome = LocalWipeOutcome.Incomplete(leftovers.toList())
        _incompleteWipeNotice.update { existing ->
            if (existing == null) {
                outcome
            } else {
                LocalWipeOutcome.Incomplete((existing.leftovers + outcome.leftovers).distinct())
            }
        }
        return outcome
    }

    /**
     * Activate a persisted gateway session for [did]: restore the session via
     * the gateway strategy, configure service DIDs, init MLS, and publish
     * [AuthState.Authenticated]. Only publishes state when [did] is still the
     * requested current account (guards against a stale switch completing
     * after another account was selected).
     */
    private suspend fun activateSession(
        did: String,
        generation: Long,
        revision: Long,
    ) {
        val sessionId =
            withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
                atProtoClient.gatewayRestoreSession(did)
            }
        if (generation != stateGeneration.get()) {
            throw CancellationException("Account switch superseded")
        }

        if (sessionId == null) {
            // No session (timeout, network failure, or no stored session) means the switch did
            // not happen. Fail so switchAccount rolls back to the previous account and the
            // switcher can tell the user, instead of leaving the selection on an account that
            // was never authorised.
            Timber.w("Session restore for $did returned no session; failing the switch")
            throw AccountSwitchException("Could not restore the session for the selected account")
        }
        val committed =
            commitGatewaySession(
                generation = generation,
                did = did,
                sessionId = sessionId,
                handle = sessionManager.getGatewaySession()?.handle,
            )
        if (!committed) {
            throw CancellationException("Account switch superseded")
        }
        configureDefaultServiceDIDs()

        if (generation != stateGeneration.get()) {
            throw CancellationException("Account switch superseded")
        }
        initializeMLSCore(did, revision)

        if (generation != stateGeneration.get()) {
            throw CancellationException("Account switch superseded")
        }
        scheduleAuthenticatedMLSWork()
        val published = publishAuthenticated(generation, did)
        if (!published) {
            throw CancellationException("Account switch superseded")
        }
        Timber.i("Activated gateway session for $did")
    }

    /**
     * Switch to a different persisted account without logging out the current
     * one. Resume the target DID's gateway session, re-init MLS, and repoint
     * the current-DID pointer. The source account row is retained.
     */
    suspend fun switchAccount(did: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val activeDid = (_authState.value as? AuthState.Authenticated)?.did
            val prevDid = activeDid ?: gatewaySessionStore.getCurrentDid()
            // The signed-in session record before the switch; rollback puts it back if the
            // switch committed the target session before failing.
            val prevSession = runCatching { sessionManager.getGatewaySession() }.getOrNull()
            val generation =
                synchronized(stateLock) {
                    val gen = stateGeneration.incrementAndGet()
                    inFlightOwner = gen
                    inFlightDid = did
                    gen
                }

            try {
                val revision =
                    selectionMutex.withLock {
                        val revision =
                            claimAccount(generation, did)
                                ?: throw CancellationException("Account switch superseded")
                        if (prevDid != null && !sameAccount(prevDid, did)) {
                            mlsImageCache?.evictAccount(prevDid)
                        } else if (prevDid == null) {
                            mlsImageCache?.clear()
                        }
                        gatewaySessionStore.setCurrentDid(did)
                        resetGatewayClient()
                        accountManager.setCurrent(did)
                        accountManager.refresh()
                        revision
                    }

                if (generation != stateGeneration.get()) {
                    throw CancellationException("Account switch superseded")
                }

                activateSession(did, generation, revision)
                BskyPushTokenSyncWorker.enqueueSync(context)
                Result.success(Unit)
            } catch (e: CancellationException) {
                performRollbackIfOwned(generation, prevDid, prevSession)
                throw e
            } catch (e: Throwable) {
                Timber.e(e, "Failed to switch account to $did: ${e.message}")
                performRollbackIfOwned(generation, prevDid, prevSession)
                Result.failure(e)
            } finally {
                clearInFlightIfOwned(generation)
            }
        }

    /**
     * Start adding a second account via the gateway OAuth flow. Existing login
     * flow reused; the new session is upserted on completion.
     */
    suspend fun beginAddAccount(identifier: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = atProtoClient.gatewayStartOAuthFlow(identifier)
                synchronized(stateLock) {
                    _authState.value = AuthState.OAuthLoginRequired(url)
                }
                url
            }
        }

    /**
     * Non-destructive sign-out of [did]: closes the active MLS SQLCipher handle without retiring
     * the device on the server or deleting local `<did_hash>.db` / Keystore keys (matching iOS
     * `closeMLSForSignOut()`), unregisters push, and revokes the OAuth/gateway session.
     */
    private suspend fun signOutSessionNonDestructive(
        did: String,
        pushToken: String?,
    ): LocalWipeOutcome {
        invalidateCircleAppViewAuth(did)
        runCatching { mlsImageCache?.evictAccount(did) }
            .onFailure { Timber.w("MLS image cache eviction failed: ${it.message}") }
        runCatching { mlsSdkManager.closeForSignOut(did) }
            .onFailure { Timber.w("MLS closeForSignOut failed: ${it.message}") }
        if (pushToken != null) unregisterPushFor(pushToken, did)
        atProtoClient.authService?.let { authService ->
            boundedTeardownCall("OAuth logout") { authService.logout(did) }
        }
        signOutOfGateway(did)
        return LocalWipeOutcome.Complete
    }

    /**
     * Caller holds [selectionMutex] and has signed [did] out or fenced it ([beginSignOut],
     * [fenceAccount]). The one ordered destructive teardown of an account's sessions:
     *
     * 1. retire [did]'s encrypted chat device, while its session is still stored. First, so
     *    that the chat client, held open for this step, is held no longer than it needs;
     * 2. unregister this device's Bluesky push token for [did] (when a token is known);
     * 3. revoke [did]'s direct OAuth session, when the app has one configured;
     * 4. revoke and delete [did]'s gateway session;
     * 5. wipe [did]'s local encrypted chat data.
     *
     * Every network step names [did] and goes out with that account's own session, so the
     * teardown is the same whether or not [did] is the signed-in account, and is unaffected by
     * which account the session store has selected. Each network step is bounded.
     *
     * @return whether the local encrypted chat wipe removed everything.
     */
    private suspend fun tearDownSession(
        did: String,
        pushToken: String?,
    ): LocalWipeOutcome {
        invalidateCircleAppViewAuth(did)
        runCatching { mlsSdkManager.retireCurrentDeviceBounded(did) }
            .onFailure { Timber.w("MLS device retirement failed: ${it.message}") }
        if (pushToken != null) unregisterPushFor(pushToken, did)
        atProtoClient.authService?.let { authService ->
            boundedTeardownCall("OAuth logout") { authService.logout(did) }
        }
        signOutOfGateway(did)
        return clearMLSData(did)
    }

    /**
     * Log out only the current session (retains the account row and local encrypted SQLCipher
     * storage so it can be re-logged-in later without losing history or minting a new MLS leaf).
     * For full removal use [removeAccount].
     */
    suspend fun logoutCurrentAccount(): LocalWipeOutcome {
        // Looked up before the selection lock is taken: it can take up to 20 s and does not
        // depend on which account is selected.
        val pushToken = withContext(Dispatchers.IO) { FirebaseMessagingSupport.currentTokenOrNull(context) }
        return exclusiveAccountTeardown {
            val currentDid = beginSignOut()
            try {
                Timber.i("Logging out current account: $currentDid")
                val wipe =
                    if (currentDid != null) {
                        signOutSessionNonDestructive(currentDid, pushToken)
                    } else {
                        clearClientAuthorization()
                        LocalWipeOutcome.Complete
                    }
                synchronized(stateLock) {
                    sessionManager.clearSession()
                    resetGatewayClient()
                }
                accountManager.refresh()
                wipe
            } finally {
                currentDid?.let { mlsSdkManager.endAccountTeardown(it) }
            }
        }
    }

    /**
     * Sign out the saved account [did], whether or not it is the signed-in one, preserving its
     * account row and local encrypted SQLCipher database so it can sign in again later.
     * For full removal use [removeAccount].
     */
    suspend fun logoutAccount(did: String): LocalWipeOutcome {
        Timber.i("Logging out account: $did")
        val pushToken = withContext(Dispatchers.IO) { FirebaseMessagingSupport.currentTokenOrNull(context) }
        return exclusiveAccountTeardown {
            try {
                val wasSignedIn = fenceAccount(did)
                val wipe = signOutSessionNonDestructive(did, pushToken)
                if (wasSignedIn) {
                    synchronized(stateLock) {
                        sessionManager.clearSession()
                        resetGatewayClient()
                    }
                }
                accountManager.refresh()
                wipe
            } finally {
                mlsSdkManager.endAccountTeardown(did)
            }
        }
    }

    /**
     * Remove an account entirely: unregister its push token, revoke its sessions, clear its
     * MLS data, and drop it from the account list. The same for the signed-in account and for
     * a saved account that is not signed in; in the second case the signed-in account is left
     * exactly as it is.
     *
     * @return whether the local encrypted chat wipe removed everything.
     */
    suspend fun removeAccount(did: String): LocalWipeOutcome {
        Timber.i("Removing account: $did")
        val pushToken = withContext(Dispatchers.IO) { FirebaseMessagingSupport.currentTokenOrNull(context) }
        return exclusiveAccountTeardown {
            try {
                val wasSignedIn = fenceAccount(did)
                // Before the removal below, which deletes the stored session id the teardown's
                // requests are sent with.
                val wipe = tearDownSession(did, pushToken)
                accountManager.removeAccount(did)
                synchronized(stateLock) {
                    if (sameAccount(sessionManager.getGatewaySession()?.did, did)) {
                        sessionManager.clearSession()
                    }
                    if (wasSignedIn) resetGatewayClient()
                }
                wipe
            } finally {
                mlsSdkManager.endAccountTeardown(did)
            }
        }
    }

    /**
     * Permanently erase server-side and Space-backed encrypted MLS chat data
     * (`deleteAccountData`) BEFORE deleting the AT Protocol PDS account.
     * Throws if active MLS account wipe fails so PDS deletion does not strand
     * orphaned encrypted server/Space state without user awareness.
     */
    suspend fun deleteEncryptedChatDataBeforeAccountDeletion(did: String) =
        withContext(Dispatchers.IO) {
            Timber.i("Deleting server & local encrypted MLS account data prior to PDS deletion: $did")
            val generation = stateGeneration.get()

            fun requireCurrentAccount() {
                val authenticated = (_authState.value as? AuthState.Authenticated)?.did
                check(generation == stateGeneration.get() && MlsSdkManager.canonicalDidEquals(authenticated, did)) {
                    "The account changed. Reopen Account Settings for the account you want to delete."
                }
            }
            requireCurrentAccount()
            val gateway =
                atProtoClient.networkService
                    .getBaseUrl()
                    .trim()
                    .trimEnd('/')
            val evidence = resolveMlsSessionEvidence(did, gateway)
            // The erasure itself runs under the selection lock, like every teardown. A sign-out,
            // switch or removal either finishes first (and the check below refuses) or waits; none
            // can change which account the chat client belongs to while its data is being erased.
            selectionMutex.withLock {
                requireCurrentAccount()
                mlsSdkManager.confirmHostedAccountErasure(did, evidence)
                // Re-checked before the lock is released, not after: a sign-out that queued up
                // behind this erasure runs the moment the lock is free, and must not turn an
                // erasure that already completed into a reported failure.
                requireCurrentAccount()
            }
        }

    /**
     * Purge local encrypted MLS data and session state for the given DID after its account was
     * deleted or deactivated, revoke its gateway session and drop it from the account list.
     *
     * This finishes the sign-out of [did] by itself: when [did] was the signed-in account, the
     * app is signed out and no cached session is left behind. Do not follow it with [logout].
     * The removal selects the next saved account in the session store, and that account is not
     * signed in and must not be torn down.
     *
     * @return whether the local encrypted chat wipe removed everything. The account is signed
     *   out and dropped from the account list either way.
     */
    suspend fun purgeLocalAccountData(did: String): LocalWipeOutcome =
        exclusiveAccountTeardown {
            Timber.i("Purging local data for account: $did")
            try {
                invalidateCircleAppViewAuth(did)
                val wasSignedIn = fenceAccount(did)
                // Revoked here, while the session id is still stored: the removal below deletes it.
                signOutOfGateway(did)
                val wipe = clearMLSData(did)
                accountManager.removeAccount(did)
                synchronized(stateLock) {
                    if (sameAccount(sessionManager.getGatewaySession()?.did, did)) {
                        sessionManager.clearSession()
                    }
                    if (wasSignedIn) resetGatewayClient()
                }
                wipe
            } finally {
                mlsSdkManager.endAccountTeardown(did)
            }
        }

    /**
     * Attempt to restore session from secure storage on app launch.
     *
     * First tries to restore a gateway session. If OAuth is configured and
     * the gateway session is not available, falls back to OAuth token
     * restoration via Petrel's AuthenticationService.
     */
    suspend fun restoreSession() =
        withContext(Dispatchers.IO) {
            val generation =
                synchronized(stateLock) {
                    val gen = stateGeneration.incrementAndGet()
                    inFlightOwner = gen
                    inFlightDid = null
                    _authState.value = AuthState.Loading
                    gen
                }

            // Canonical source: ConfidentialGatewayStrategy's persistent storage.
            // Fallback: legacy SessionManager entry (migration from older builds).
            // Read and claimed under the selection lock: a removal, purge, sign-out or switch has
            // either finished (and is visible here) or will fence this restore by DID.
            var revision = 0L
            val currentDid =
                try {
                    selectionMutex.withLock {
                        accountManager.refresh()
                        val did =
                            gatewaySessionStore.getCurrentDid()
                                ?: sessionManager.getGatewaySession()?.did?.takeIf { it.isNotEmpty() }
                        if (did != null) {
                            revision = claimAccount(generation, did) ?: return@withContext
                        }
                        did
                    }
                } catch (e: CancellationException) {
                    clearInFlightIfOwned(generation)
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Encrypted session store unavailable during restoreSession; transitioning to sign-in")
                    publishUnauthenticated(generation)
                    clearInFlightIfOwned(generation)
                    return@withContext
                }

            if (generation != stateGeneration.get()) return@withContext

            if (currentDid == null) {
                try {
                    val hasLegacyTokens =
                        try {
                            sessionManager.hasLegacyTokenSession()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.e(e, "Encrypted SessionManager unavailable while checking legacy tokens")
                            publishUnauthenticated(generation)
                            return@withContext
                        }
                    if (hasLegacyTokens) {
                        Timber.w("Clearing legacy token session; Android now restores through the gateway session only")
                        synchronized(stateLock) {
                            if (generation == stateGeneration.get()) {
                                sessionManager.clearSession()
                            }
                        }
                    }

                    // Try OAuth session restoration if configured
                    val authService = atProtoClient.authService
                    if (authService != null) {
                        Timber.i("No gateway session; attempting OAuth session restore")
                        // A failed restore (unreadable token store, network error) must end at the
                        // sign-in screen. Letting it escape leaves the app on Loading at launch.
                        val restored =
                            try {
                                authService.restoreSession()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Timber.w("OAuth restore failed: ${e.message}")
                                publishUnauthenticated(generation)
                                return@withContext
                            }
                        if (generation != stateGeneration.get()) return@withContext
                        if (restored) {
                            val did = authService.getActiveDid()
                            if (did != null) {
                                val oauthRevision =
                                    selectionMutex.withLock { claimAccount(generation, did) }
                                        ?: return@withContext
                                configureDefaultServiceDIDs()
                                initializeMLSCore(did, oauthRevision)
                                val published = publishAuthenticated(generation, did)
                                if (published) {
                                    scheduleAuthenticatedMLSWork()
                                }
                                return@withContext
                            }
                        }
                    }

                    publishUnauthenticated(generation)
                    Timber.i("No active session found")
                    return@withContext
                } finally {
                    clearInFlightIfOwned(generation)
                }
            }

            Timber.i("Restoring gateway session for user: $currentDid")

            try {
                // Migrate legacy SessionManager session into the strategy store if
                // the strategy doesn't have it yet (first launch after the upgrade).
                // Under the selection lock and behind a supersession check: it writes the session
                // store, and must not put back a session that a removal or purge just deleted.
                selectionMutex.withLock {
                    if (generation != stateGeneration.get()) return@withContext
                    if (gatewaySessionStore.getSession(currentDid) == null) {
                        val legacy = sessionManager.getGatewaySession()
                        if (legacy != null && legacy.did == currentDid) {
                            gatewaySessionStore.saveSession(currentDid, legacy.gatewaySessionId)
                            gatewaySessionStore.setCurrentDid(currentDid)
                            Timber.i("Migrated legacy gateway session for $currentDid into encrypted store")
                        }
                    }
                }

                if (generation != stateGeneration.get()) return@withContext

                val sessionId =
                    withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
                        atProtoClient.gatewayRestoreSession(currentDid)
                    }
                if (generation != stateGeneration.get()) return@withContext

                if (sessionId == null) {
                    Timber.w("No persisted session for $currentDid — treating as unauthenticated")
                    publishUnauthenticated(generation)
                    return@withContext
                }

                // Verify with the gateway whether the session is still active
                try {
                    withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
                        atProtoClient.gatewayCheckSession()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GatewayException.SessionExpired) {
                    Timber.w("Gateway session for $currentDid is expired — treating as unauthenticated")
                    publishUnauthenticated(generation)
                    return@withContext
                } catch (e: Exception) {
                    // If offline or network error, keep cached session for offline use
                    Timber.i("Gateway session check skipped or network unavailable (${e.message}) — proceeding with cached session")
                }

                val committed =
                    commitGatewaySession(
                        generation = generation,
                        did = currentDid,
                        sessionId = sessionId,
                        handle = sessionManager.getGatewaySession()?.handle,
                    )
                if (!committed) return@withContext

                configureDefaultServiceDIDs()

                if (generation != stateGeneration.get()) return@withContext
                initializeMLSCore(currentDid, revision)

                val published = publishAuthenticated(generation, currentDid)
                if (!published) return@withContext

                scheduleAuthenticatedMLSWork()
                Timber.i("Gateway session restored for $currentDid")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(stateLock) {
                    if (generation != stateGeneration.get()) return@withContext
                    Timber.e(e, "Failed to restore gateway session: ${e.message}")
                    val message = e.message ?: ""
                    if (message.contains("SessionExpired", ignoreCase = true) ||
                        message.contains("session_expired", ignoreCase = true) ||
                        message.contains("MissingSession", ignoreCase = true) ||
                        e is GatewayException.SessionExpired
                    ) {
                        sessionManager.clearSession()
                        _authState.value = AuthState.Unauthenticated
                        resetGatewayClient()
                    } else {
                        _authState.value = AuthState.AuthenticationFailed("Session restore failed")
                    }
                }
            } finally {
                clearInFlightIfOwned(generation)
            }
        }

    suspend fun beginGatewayLogin(identifier: String? = null): String =
        withContext(Dispatchers.IO) {
            val generation =
                synchronized(stateLock) {
                    val gen = stateGeneration.incrementAndGet()
                    inFlightOwner = gen
                    inFlightDid = null
                    _authState.value = AuthState.Unauthenticated // Reset so re-login works after cancel
                    resetGatewayClient()
                    gen
                }
            // ConfidentialGatewayStrategy adds the exact registered callback URL
            // and a process-memory browser nonce. Nest binds both to the OAuth
            // initiation and returns only a short-lived, single-use exchange code.
            val authUrl = atProtoClient.gatewayStartOAuthFlow(identifier)
            synchronized(stateLock) {
                if (generation == stateGeneration.get()) {
                    _authState.value = AuthState.OAuthLoginRequired(authUrl)
                }
            }
            authUrl
        }

    /**
     * Initiates a gateway OAuth sign-in for adding an additional account WITHOUT clearing
     * the currently active session or resetting the gateway client, so cancelling the modal
     * or browser tab leaves the user signed in to their existing account.
     */
    suspend fun beginAddAccountGatewayLogin(identifier: String? = null): String =
        withContext(Dispatchers.IO) {
            atProtoClient.gatewayStartOAuthFlow(identifier)
        }

    /**
     * Initiates a gateway OAuth sign-up (`prompt=create`) against a featured or custom HTTPS PDS.
     * When [preserveActiveSession] is true (modal add-account flow), the active session and
     * [_authState] remain intact if the user cancels.
     */
    suspend fun beginGatewaySignUp(
        pdsUrl: String? = null,
        preserveActiveSession: Boolean = false,
    ): String =
        withContext(Dispatchers.IO) {
            val normalizedPds =
                pdsUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { candidate ->
                    require(isSafePdsEndpoint(candidate)) { "Enter a valid HTTPS server address." }
                    candidate.trimEnd('/')
                }

            if (preserveActiveSession) {
                return@withContext atProtoClient.gatewayStartOAuthFlowForSignUp(normalizedPds)
            }

            val generation =
                synchronized(stateLock) {
                    val gen = stateGeneration.incrementAndGet()
                    inFlightOwner = gen
                    inFlightDid = null
                    _authState.value = AuthState.Unauthenticated
                    resetGatewayClient()
                    gen
                }
            val authUrl = atProtoClient.gatewayStartOAuthFlowForSignUp(normalizedPds)
            synchronized(stateLock) {
                if (generation == stateGeneration.get()) {
                    _authState.value = AuthState.OAuthLoginRequired(authUrl)
                }
            }
            authUrl
        }

    /**
     * Restores [AuthState.Authenticated] for [expectedDid] when a modal add-account flow
     * is dismissed after a failed or in-flight OAuth callback, provided the persisted
     * active session still belongs to [expectedDid].
     */
    fun restoreActiveSessionAfterCancelledAddAccount(expectedDid: String): Boolean {
        return synchronized(stateLock) {
            val currentState = _authState.value
            if (currentState is AuthState.Authenticated) {
                return@synchronized sameAccount(currentState.did, expectedDid)
            }
            if (currentState !is AuthState.AuthenticationFailed && currentState !is AuthState.Loading) {
                return@synchronized false
            }
            val persistedDid = sessionManager.getSession()?.did
            if (!sameAccount(persistedDid, expectedDid)) {
                return@synchronized false
            }
            stateGeneration.incrementAndGet()
            inFlightOwner = 0L
            inFlightDid = null
            _authState.value = AuthState.Authenticated(expectedDid)
            true
        }
    }

    /**
     * Start a full OAuth 2.0 flow (if configured), falling back to gateway login.
     *
     * @param identifier User handle, email, or DID.
     * @param pdsUrl Optional PDS URL for direct OAuth.
     * @return The authorization URL to open in a browser.
     */
    suspend fun beginOAuthLogin(
        identifier: String,
        pdsUrl: String? = null,
    ): String =
        withContext(Dispatchers.IO) {
            val authService = atProtoClient.authService
            if (authService != null) {
                val generation =
                    synchronized(stateLock) {
                        val gen = stateGeneration.incrementAndGet()
                        inFlightOwner = gen
                        inFlightDid = null
                        _authState.value = AuthState.Loading
                        gen
                    }
                try {
                    val url = atProtoClient.startOAuthFlow(identifier, pdsUrl)
                    synchronized(stateLock) {
                        if (generation == stateGeneration.get()) {
                            _authState.value = AuthState.OAuthLoginRequired(url)
                        }
                    }
                    return@withContext url
                } catch (e: Exception) {
                    Timber.w("OAuth flow start failed, falling back to gateway: ${e.message}")
                }
            }
            beginGatewayLogin(identifier)
        }

    /**
     * Complete an OAuth callback. Handles both gateway and full OAuth callbacks.
     */
    suspend fun completeOAuthLogin(callbackUrl: String) =
        withContext(Dispatchers.IO) {
            val generation =
                synchronized(stateLock) {
                    val gen = stateGeneration.incrementAndGet()
                    inFlightOwner = gen
                    inFlightDid = null
                    _authState.value = AuthState.Loading
                    gen
                }
            val authService = atProtoClient.authService

            // If this looks like a direct OAuth callback (has 'code' param), use OAuth flow
            if (authService != null && callbackUrl.contains("code=")) {
                try {
                    val (did, handle, _) = atProtoClient.handleOAuthCallback(callbackUrl)
                    val revision =
                        selectionMutex.withLock {
                            val revision = claimAccount(generation, did) ?: return@withContext
                            val committed =
                                commitOAuthSession(
                                    generation = generation,
                                    did = did,
                                    handle = handle,
                                )
                            if (!committed) return@withContext

                            accountManager.setCurrent(did)
                            accountManager.refresh()
                            revision
                        }
                    configureDefaultServiceDIDs()

                    if (generation != stateGeneration.get()) return@withContext
                    initializeMLSCore(did, revision)

                    val published = publishAuthenticated(generation, did)
                    if (!published) return@withContext

                    scheduleAuthenticatedMLSWork()
                    Timber.i("OAuth login successful for $did")
                    return@withContext
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "OAuth callback failed: ${e.message}")
                    publishAuthFailed(generation, e.message ?: "OAuth login failed")
                    return@withContext
                } finally {
                    clearInFlightIfOwned(generation)
                }
            }

            // Fall back to gateway callback
            completeGatewayLogin(callbackUrl)
        }

    suspend fun completeGatewayLogin(callbackUrl: String) =
        withContext(Dispatchers.IO) {
            val generation =
                synchronized(stateLock) {
                    val gen = stateGeneration.incrementAndGet()
                    inFlightOwner = gen
                    inFlightDid = null
                    _authState.value = AuthState.Loading
                    gen
                }
            try {
                // gatewayHandleCallback delegates to ConfidentialGatewayStrategy,
                // which validates the exact callback, atomically consumes the
                // process-memory browser nonce, redeems the one-time code through
                // POST /auth/exchange, and only then hydrates GET /auth/session.
                // The callback URL never carries the live gateway credential.
                val result = atProtoClient.gatewayHandleCallback(callbackUrl)
                if (generation != stateGeneration.get()) return@withContext

                // Mirror to the legacy SessionManager so existing consumers that
                // read sessionManager.getSession()?.did keep working. The strategy's
                // AndroidGatewaySessionStore (direct Android Keystore AES-256-GCM) is the
                // canonical store for the session UUID; SessionManager.did is
                // kept in sync as a cache.
                // Read under the selection lock: a removal that ran while the callback was being
                // redeemed has deleted the session, and this login must then fail, not publish.
                val revision =
                    selectionMutex.withLock {
                        val revision = claimAccount(generation, result.did) ?: return@withContext
                        val sessionId =
                            gatewaySessionStore.getSession(result.did)
                                ?: throw IllegalStateException(
                                    "Gateway strategy did not persist session for ${result.did}",
                                )
                        val committed =
                            commitGatewaySession(
                                generation = generation,
                                did = result.did,
                                sessionId = sessionId,
                                handle = result.handle,
                            )
                        if (!committed) return@withContext

                        accountManager.setCurrent(result.did)
                        accountManager.refresh()
                        revision
                    }
                configureDefaultServiceDIDs()

                if (generation != stateGeneration.get()) return@withContext
                initializeMLSCore(result.did, revision)

                val published = publishAuthenticated(generation, result.did)
                if (!published) return@withContext

                scheduleAuthenticatedMLSWork()
                Timber.i("Gateway login successful for ${result.did}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Gateway login callback failed: ${e::class.simpleName}: ${e.message}")
                publishAuthFailed(generation, e.message ?: "Gateway login failed")
            } finally {
                clearInFlightIfOwned(generation)
            }
        }

    /**
     * Refresh the OAuth access token proactively or on 401.
     *
     * @return The refresh result, or null if OAuth is not configured.
     */
    suspend fun refreshTokenIfNeeded(forceRefresh: Boolean = false): TokenRefreshResult? {
        return withContext(Dispatchers.IO) {
            try {
                atProtoClient.refreshOAuthToken(forceRefresh)
            } catch (e: Exception) {
                Timber.w("Token refresh failed: ${e.message}")
                null
            }
        }
    }

    /**
     * Log in with identifier (handle/email) and password.
     */
    suspend fun login(
        identifier: String,
        password: String,
    ) = withContext(Dispatchers.IO) {
        _authState.value = AuthState.Loading
        val authUrl = beginGatewayLogin(identifier)
        _authState.value = AuthState.OAuthLoginRequired(authUrl)
        Timber.i("Password login disabled; gateway auth URL generated for $identifier")
    }

    /**
     * Progressive gateway scope upgrade (`/auth/upgrade`) & standalone Circle AppView consent.
     */
    fun isPermissionCallbackUrl(rawUrl: String): Boolean = atProtoClient.gatewayIsPermissionCallbackUrl(rawUrl)

    suspend fun fetchGrantedGatewayScopes(): Set<String>? =
        withContext(Dispatchers.IO) {
            runCatching { atProtoClient.gatewayFetchGrantedScopes() }.getOrNull()
        }

    suspend fun hasGatewayScopes(
        requiredScopes: Collection<String>,
        did: String? = null,
    ): Boolean {
        val targetDid = did ?: (_authState.value as? AuthState.Authenticated)?.did
        val granted = if (targetDid != null) fetchGrantedGatewayScopes() else null
        return if (targetDid == null || granted == null) {
            false
        } else {
            GatewayScopeGrantMatching.grants(
                granted = granted,
                coverAll = requiredScopes.toSet(),
                accountDid = MlsSdkManager.stripDidFragment(targetDid),
            )
        }
    }

    suspend fun beginGatewayScopeUpgrade(additionalScopes: List<String>): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                _lastScopeUpgradeError.value = null
                val activeDid =
                    (_authState.value as? AuthState.Authenticated)?.did
                        ?: throw GatewayException.MissingSession()
                val storedDid = storedDidFor(activeDid)
                runCatching { atProtoClient.gatewayAttemptUpgradeRecovery(storedDid) }
                atProtoClient.gatewayStartScopeUpgrade(
                    requesting = additionalScopes.toSet(),
                    expectedDid = storedDid,
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _lastScopeUpgradeError.value = err.message ?: "Could not start permission request."
            }
        }

    suspend fun completeGatewayScopeUpgrade(callbackUrl: String): Result<Set<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                _lastScopeUpgradeError.value = null
                val activeDid =
                    (_authState.value as? AuthState.Authenticated)?.did
                        ?: throw GatewayException.MissingSession()
                val storedDid = storedDidFor(activeDid)
                val granted =
                    atProtoClient.gatewayCompleteScopeUpgrade(
                        callbackUrl = callbackUrl,
                        expectedDid = storedDid,
                    )
                selectionMutex.withLock {
                    val promotedSession = gatewaySessionStore.getSession(storedDid)
                    if (!promotedSession.isNullOrBlank() && sameAccount((_authState.value as? AuthState.Authenticated)?.did, activeDid)) {
                        sessionManager.saveGatewaySession(
                            did = activeDid,
                            gatewaySessionId = promotedSession,
                            handle = sessionManager.getGatewaySession()?.handle,
                        )
                    }
                }
                runCatching { refreshMLSEligibility(activeDid) }
                _scopeUpgradeVersion.update { it + 1 }
                granted
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (err !is GatewayException.UpgradeCancelled) {
                    _lastScopeUpgradeError.value = err.message ?: "Could not grant requested permissions."
                }
                _scopeUpgradeVersion.update { it + 1 }
            }
        }

    suspend fun cancelGatewayScopeUpgrade() {
        val activeDid = (_authState.value as? AuthState.Authenticated)?.did ?: return
        withContext(Dispatchers.IO) {
            runCatching { atProtoClient.gatewayCancelScopeUpgrade(storedDidFor(activeDid)) }
        }
    }

    /**
     * Progressive `/auth/upgrade` helper specifically for missing Partridge/Spaces OAuth scopes.
     * Avoids requiring the user to sign out and sign back in.
     */
    suspend fun requestPartridgeSpacesScopeUpgrade(missingScopes: List<String>? = null): Result<String> {
        val requested = missingScopes?.takeIf { it.isNotEmpty() } ?: UPFRONT_PARTRIDGE_OAUTH_SCOPES
        return beginGatewayScopeUpgrade(requested)
    }

    /**
     * Probes `.well-known/oauth-protected-resource` and `.well-known/oauth-authorization-server`
     * via Petrel's strict metadata validators to determine whether the account's Authorization
     * Server advertises `atproto_device_delegation_endpoint` and the
     * `urn:atproto:params:oauth:grant-type:device-delegation` grant type (`P2`).
     *
     * Sends ZERO auth headers or cookies to discovery endpoints.
     */
    suspend fun probeDeviceDelegationSupport(
        pdsUrlOrDid: String,
        allowLoopback: Boolean = false,
        fetchJson: (suspend (String) -> String?)? = null,
    ): DeviceDelegationDiscoveryResult =
        withContext(Dispatchers.IO) {
            val trimmed = pdsUrlOrDid.trim()
            val pdsOrigin =
                if (trimmed.startsWith("did:", ignoreCase = true)) {
                    val canonicalDid = MlsSdkManager.stripDidFragment(trimmed)
                    val didDoc =
                        runCatching {
                            atProtoClient.com.atproto.identity
                                .resolveDid(
                                    ComAtprotoIdentityResolveDidParameters(did = DID.parse(canonicalDid)),
                                ).data
                                ?.didDoc
                        }.getOrNull()
                    didDoc?.let { pdsEndpointFromDidDocument(canonicalDid, it) }
                        ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(pdsOrigin = "")
                } else {
                    canonicalizeDiscoveryOrigin(trimmed, allowLoopback)
                        ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(pdsOrigin = trimmed)
                }

            val fetcher: suspend (String) -> String? =
                fetchJson ?: { url -> fetchUnauthenticatedWellKnownJson(url) }

            val prBody =
                fetcher("$pdsOrigin/.well-known/oauth-protected-resource")
                    ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(pdsOrigin = pdsOrigin)
            val prMeta =
                runCatching { WELL_KNOWN_JSON.decodeFromString(ProtectedResourceMetadata.serializer(), prBody) }
                    .getOrNull()
                    ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(pdsOrigin = pdsOrigin)
            val issuer =
                runCatching { prMeta.validate(pdsOrigin) }
                    .getOrNull()
                    ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(pdsOrigin = pdsOrigin)

            val asBody =
                fetcher("$issuer/.well-known/oauth-authorization-server")
                    ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(
                        pdsOrigin = pdsOrigin,
                        issuer = issuer,
                    )
            val asMeta =
                runCatching { WELL_KNOWN_JSON.decodeFromString(AuthorizationServerMetadata.serializer(), asBody) }
                    .getOrNull()
                    ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(
                        pdsOrigin = pdsOrigin,
                        issuer = issuer,
                    )
            val validated =
                runCatching { asMeta.validate(issuer, ClientAuthenticationMethod.PrivateKeyJwt) }.getOrNull()
                    ?: runCatching { asMeta.validate(issuer, ClientAuthenticationMethod.Public) }.getOrNull()
                    ?: return@withContext DeviceDelegationDiscoveryResult.unsupported(
                        pdsOrigin = pdsOrigin,
                        issuer = issuer,
                    )
            val resourceOk = runCatching { validated.validatesResource(pdsOrigin) }.isSuccess
            val endpoint = if (resourceOk) validated.validatedDeviceDelegationEndpoint else null
            DeviceDelegationDiscoveryResult(
                pdsOrigin = pdsOrigin,
                issuer = issuer,
                authorizationServer = asMeta,
                deviceDelegationEndpoint = endpoint,
                supportsDeviceDelegation = endpoint != null,
            )
        }

    /**
     * Existing Device P2 helper: probes whether the signed-in account's AS advertises
     * `atproto_device_delegation_endpoint` and, if supported, requests a single-use
     * 60-second delegated authorization code bound to [jktNew].
     *
     * Returns `Result.success(null)` cleanly when the AS does not advertise device delegation
     * so callers fall back seamlessly to standard OAuth + 1-scan `OwnerMailbox` QR pairing.
     */
    suspend fun requestDeviceDelegationForQr(
        jktNew: String,
        deviceLabel: String?,
        clientId: String? = null,
        requestedScopes: String? = null,
        oauthClientOverride: OAuthClient? = null,
        allowLoopback: Boolean = false,
        fetchJson: (suspend (String) -> String?)? = null,
    ): Result<DeviceDelegationResponse?> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(OAuthDeviceDelegation.isValidJkt(jktNew)) {
                    "Invalid new-device DPoP thumbprint"
                }
                val activeDid =
                    currentAuthenticatedDidOrNull()
                        ?: throw GatewayException.MissingSession()

                val directOAuthClient = oauthClientOverride ?: atProtoClient.authService?.oauthClient
                if (directOAuthClient != null) {
                    val supported =
                        runCatching { directOAuthClient.supportsDeviceDelegation(activeDid) }.getOrDefault(false)
                    if (!supported) {
                        return@runCatching null
                    }
                    return@runCatching try {
                        directOAuthClient.requestDeviceDelegation(
                            did = activeDid,
                            request =
                                DeviceDelegationRequest(
                                    jkt = jktNew,
                                    scope = requestedScopes ?: buildUpfrontOAuthScopeString(),
                                    clientId = clientId,
                                    deviceLabel = deviceLabel?.take(OAuthDeviceDelegation.MAX_DEVICE_LABEL_BYTES),
                                ),
                        )
                    } catch (_: OAuthException.DeviceDelegationUnsupported) {
                        null
                    }
                }

                // Confidential gateway mode: probe the account's PDS `.well-known/oauth-authorization-server`
                // first; only call the gateway delegation bridge if the AS advertises delegation.
                val discovery =
                    probeDeviceDelegationSupport(
                        pdsUrlOrDid = activeDid,
                        allowLoopback = allowLoopback,
                        fetchJson = fetchJson,
                    )
                if (!discovery.supportsDeviceDelegation) {
                    return@runCatching null
                }

                val gatewayBase = atProtoClient.networkService.getBaseUrl().trim().trimEnd('/')
                val payload =
                    GatewayDeviceDelegationRequest(
                        jkt = jktNew,
                        scope = requestedScopes ?: buildUpfrontOAuthScopeString(),
                        clientId = clientId,
                        deviceLabel = deviceLabel?.take(OAuthDeviceDelegation.MAX_DEVICE_LABEL_BYTES),
                    )
                val response =
                    atProtoClient.networkService.performRequest<DeviceDelegationResponse>(
                        method = "POST",
                        endpoint = "$gatewayBase/auth/device-delegation",
                        headers = mapOf("Accept" to "application/json", "Content-Type" to "application/json"),
                        body = payload,
                    )
                if (response.responseCode in 200..299 && response.data != null) {
                    response.data
                } else {
                    Timber.i("Gateway device delegation unavailable (HTTP %d); falling back to standard OAuth", response.responseCode)
                    null
                }
            }
        }

    /**
     * New Device P2 helper: redeems a received [RendezvousHandoffBundle].
     *
     * - When `delegatedAuthCode` and `issuer` are present and Petrel's `OAuthClient` is available,
     *   redeems via `OAuthClient.redeemDeviceDelegation`, commits the session, initializes MLS,
     *   and applies `appHandoff.siblingLeafCertJson` (if present).
     * - When the AS did not advertise delegation (`delegatedAuthCode == null`), caches any
     *   `appHandoff` in memory and returns [DelegatedQrLoginOutcome.RequiresStandardOAuthFallback]
     *   so `LoginScreen` proceeds straight into standard OAuth prefilled with `bundle.did`.
     */
    suspend fun completeDelegatedQrLogin(
        bundle: RendezvousHandoffBundle,
        ephemeralKey: EphemeralDpopKey,
        oauthClientOverride: OAuthClient? = null,
    ): Result<DelegatedQrLoginOutcome> =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetDid = MlsSdkManager.stripDidFragment(bundle.did)
                require(targetDid.startsWith("did:")) { "Invalid account DID in QR handoff bundle" }

                val code = bundle.delegatedAuthCode?.trim()?.takeIf { it.isNotEmpty() }
                val issuer = bundle.issuer?.trim()?.takeIf { it.isNotEmpty() }
                val directOAuthClient = oauthClientOverride ?: atProtoClient.authService?.oauthClient

                if (code == null || issuer == null || directOAuthClient == null) {
                    bundle.appHandoff?.let { handoff ->
                        pendingQrAppHandoff = targetDid to handoff
                    }
                    return@runCatching DelegatedQrLoginOutcome.RequiresStandardOAuthFallback(
                        did = targetDid,
                        pendingAppHandoff = bundle.appHandoff,
                    )
                }

                val generation =
                    synchronized(stateLock) {
                        val gen = stateGeneration.incrementAndGet()
                        inFlightOwner = gen
                        inFlightDid = targetDid
                        _authState.value = AuthState.Loading
                        gen
                    }

                try {
                    val outcome =
                        directOAuthClient.redeemDeviceDelegation(
                            code = code,
                            issuer = issuer,
                            key = ephemeralKey,
                            options =
                                RedeemDeviceDelegationOptions(
                                    tokenEndpoint = bundle.tokenEndpoint,
                                    expectedDid = targetDid,
                                ),
                        )
                    val verifiedDid = outcome.account.did
                    val revision =
                        selectionMutex.withLock {
                            val rev =
                                claimAccount(generation, verifiedDid)
                                    ?: throw CancellationException("QR delegated login superseded")
                            val committed =
                                commitOAuthSession(
                                    generation = generation,
                                    did = verifiedDid,
                                    handle = outcome.account.handle,
                                )
                            if (!committed) throw CancellationException("QR delegated login superseded")
                            accountManager.setCurrent(verifiedDid)
                            accountManager.refresh()
                            rev
                        }
                    bundle.appHandoff?.let { handoff ->
                        pendingQrAppHandoff = verifiedDid to handoff
                    }
                    configureDefaultServiceDIDs()
                    initializeMLSCore(verifiedDid, revision)
                    val appliedHandoff =
                        bundle.appHandoff != null && pendingQrAppHandoff == null
                    val published = publishAuthenticated(generation, verifiedDid)
                    if (!published) throw CancellationException("QR delegated login superseded")
                    scheduleAuthenticatedMLSWork()
                    Timber.i("Delegated QR login succeeded for $verifiedDid")
                    DelegatedQrLoginOutcome.Authenticated(
                        did = verifiedDid,
                        appliedPartridgeHandoff = appliedHandoff,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    publishAuthFailed(generation, e.message ?: "Delegated QR login failed")
                    throw e
                } finally {
                    clearInFlightIfOwned(generation)
                }
            }
        }

    private fun canonicalizeDiscoveryOrigin(
        raw: String,
        allowLoopback: Boolean,
    ): String? {
        val trimmed = raw.trim().trimEnd('/')
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        val isLoopback = host == "localhost" || host == "127.0.0.1" || host == "[::1]" || host == "::1"
        val schemeOk = scheme == "https" || (allowLoopback && scheme == "http" && isLoopback)
        if (!schemeOk) return null
        val portSuffix =
            when {
                uri.port <= 0 -> ""
                scheme == "https" && uri.port == 443 -> ""
                scheme == "http" && uri.port == 80 -> ""
                else -> ":${uri.port}"
            }
        return "$scheme://$host$portSuffix"
    }

    private fun fetchUnauthenticatedWellKnownJson(url: String): String? {
        val request =
            Request
                .Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .build()
        return runCatching {
            unauthenticatedDiscoveryHttp.newCall(request).execute().use { resp ->
                if (resp.code == 200) resp.body?.string() else null
            }
        }.getOrNull()
    }

    fun buildCircleAppViewAuthUrl(did: String): String {
        val canonical = MlsSdkManager.stripDidFragment(did)
        val encoded = java.net.URLEncoder.encode(canonical, "UTF-8")
        return "https://circles.catbird.blue/oauth/start?did=$encoded"
    }

    fun isCircleAppViewAuthorized(did: String): Boolean = MlsSdkManager.stripDidFragment(did) in circleAppViewAuthorizedDids

    fun markCircleAppViewAuthorized(did: String) {
        val canonical = MlsSdkManager.stripDidFragment(did)
        if (canonical.isNotBlank()) {
            circleAppViewAuthorizedDids += canonical
        }
    }

    fun invalidateCircleAppViewAuth(did: String) {
        circleAppViewAuthorizedDids -= MlsSdkManager.stripDidFragment(did)
    }

    fun completeCircleAppViewCallback(uri: android.net.Uri): Boolean {
        val isMatch =
            uri.scheme.equals("blue.catbird", ignoreCase = true) &&
                uri.host.equals("oauth", ignoreCase = true) &&
                uri.path == "/circle-appview"
        val activeDid = (_authState.value as? AuthState.Authenticated)?.did
        val callbackDid = uri.getQueryParameter("did")
        val validTarget =
            isMatch &&
                activeDid != null &&
                (callbackDid.isNullOrBlank() || sameAccount(callbackDid, activeDid))
        if (validTarget && activeDid != null) {
            val failure = uri.getQueryParameter("error")
            if (!failure.isNullOrBlank()) {
                invalidateCircleAppViewAuth(activeDid)
                _lastScopeUpgradeError.value = "Circles authorization declined: $failure"
            } else {
                markCircleAppViewAuthorized(activeDid)
                _lastScopeUpgradeError.value = null
            }
            _scopeUpgradeVersion.update { it + 1 }
        }
        return validTarget
    }

    /**
     * Log out the current user (non-destructive to local MLS SQLCipher storage & device leaf).
     */
    suspend fun logout(): LocalWipeOutcome {
        // Looked up before the selection lock is taken: it can take up to 20 s.
        val pushToken = withContext(Dispatchers.IO) { FirebaseMessagingSupport.currentTokenOrNull(context) }
        return exclusiveAccountTeardown {
            val currentDid = beginSignOut()
            var wipe: LocalWipeOutcome = LocalWipeOutcome.Complete

            try {
                if (currentDid != null) {
                    wipe = signOutSessionNonDestructive(currentDid, pushToken)
                } else {
                    // Nobody is signed in, so there is nobody to name and no session to revoke.
                    // No saved account is touched; the client is left with no credentials.
                    clearClientAuthorization()
                }
            } catch (e: Exception) {
                // Class name only: teardown failures can carry request details in their message.
                Timber.tag(TAG).e("Logout error: %s", e.javaClass.simpleName)
            } finally {
                synchronized(stateLock) {
                    mlsImageCache?.clear()
                    sessionManager.clearSession()
                    resetGatewayClient()
                    _authState.value = AuthState.Unauthenticated
                }
                currentDid?.let { mlsSdkManager.endAccountTeardown(it) }
            }
            wipe
        }
    }
}

/**
 * What a sign-out, removal or purge left of the account's local encrypted chat data.
 *
 * [Incomplete] means the account's keys were destroyed but something could not be deleted;
 * [Incomplete.leftovers] names it. Callers that tell the user their data is gone must check.
 */
sealed interface LocalWipeOutcome {
    data object Complete : LocalWipeOutcome

    data class Incomplete(
        val leftovers: List<String>,
    ) : LocalWipeOutcome
}

@Serializable
private data class MlsGatewaySessionInfo(
    val did: String,
    @SerialName("granted_scopes")
    val grantedScopes: List<String>? = null,
)

@Serializable
private data class GatewayDeviceDelegationRequest(
    val jkt: String,
    val scope: String? = null,
    @SerialName("client_id")
    val clientId: String? = null,
    @SerialName("device_label")
    val deviceLabel: String? = null,
)

/**
 * Discovery result from probing `.well-known/oauth-protected-resource` and
 * `.well-known/oauth-authorization-server` via Petrel's metadata validators.
 */
data class DeviceDelegationDiscoveryResult(
    val pdsOrigin: String,
    val issuer: String?,
    val authorizationServer: AuthorizationServerMetadata?,
    val deviceDelegationEndpoint: String?,
    val supportsDeviceDelegation: Boolean,
) {
    companion object {
        fun unsupported(
            pdsOrigin: String,
            issuer: String? = null,
        ): DeviceDelegationDiscoveryResult =
            DeviceDelegationDiscoveryResult(
                pdsOrigin = pdsOrigin,
                issuer = issuer,
                authorizationServer = null,
                deviceDelegationEndpoint = null,
                supportsDeviceDelegation = false,
            )
    }
}

/**
 * Outcome of redeeming a P2 QR rendezvous handoff bundle on a New Device.
 */
sealed interface DelegatedQrLoginOutcome {
    data class Authenticated(
        val did: String,
        val appliedPartridgeHandoff: Boolean,
    ) : DelegatedQrLoginOutcome

    data class RequiresStandardOAuthFallback(
        val did: String,
        val pendingAppHandoff: PartridgeAppHandoff?,
    ) : DelegatedQrLoginOutcome
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MlsSdkManagerEntryPoint {
    fun mlsSdkManager(): MlsSdkManager
}

sealed class AuthState {
    object Unauthenticated : AuthState()

    object Loading : AuthState()

    data class Authenticated(
        val did: String,
    ) : AuthState()

    data class OAuthLoginRequired(
        val authUrl: String,
    ) : AuthState()

    data class AuthenticationFailed(
        val error: String,
    ) : AuthState()
}

/** An account switch could not activate the selected account; the previous account stays active. */
class AccountSwitchException(
    message: String,
) : IllegalStateException(message)

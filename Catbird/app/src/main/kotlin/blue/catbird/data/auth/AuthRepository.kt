package blue.catbird.data.auth

import android.content.Context
import android.net.Uri
import android.util.Log
import blue.catbird.BuildConfig
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.MlsSessionEvidence
import blue.catbird.petrel.auth.OAuthConfig
import blue.catbird.petrel.auth.oauth.SessionState
import blue.catbird.petrel.auth.token.TokenRefreshResult
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveDidParameters
import blue.catbird.petrel.generated.ComAtprotoSpaceListSpacesParameters
import blue.catbird.petrel.generated.listSpaces
import blue.catbird.petrel.generated.resolveDid
import blue.catbird.petrel.client.gatewayHandleCallback
import blue.catbird.petrel.client.gatewayLogoutViaStrategy
import blue.catbird.services.notifications.BskyPushRegistrar
import blue.catbird.services.notifications.FirebaseMessagingSupport
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.client.gatewayCheckSession
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.client.gatewayStartOAuthFlow
import blue.catbird.petrel.client.gatewayStrategy
import blue.catbird.petrel.client.onSessionInvalidated
import kotlinx.coroutines.withTimeout
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI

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
) {
    companion object {
        private const val TAG = "AuthRepository"
        private const val GATEWAY_LOOKUP_TIMEOUT_MS = 5_000L
        private const val BSKY_APPVIEW_DID = "did:web:api.bsky.app#bsky_appview"
        private const val BSKY_CHAT_DID = "did:web:api.bsky.chat#bsky_chat"
        private const val MLS_CHAT_DID = "did:web:chat.catbird.blue#atproto_mls"
    }

    internal fun pdsEndpointFromDidDocument(accountDid: String, didDocument: JsonElement): String? {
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

    private val stateLock = Any()
    private val selectionMutex = Mutex()
    private val stateGeneration = AtomicLong(0L)
    @Volatile
    private var inFlightOwner: Long = 0L
    @Volatile
    private var inFlightDid: String? = null

    init {
        atProtoClient.onSessionInvalidated = { did ->
            synchronized(stateLock) {
                val currentActiveDid = (_authState.value as? AuthState.Authenticated)?.did
                val isTarget = (currentActiveDid != null && currentActiveDid == did) ||
                    (inFlightDid != null && inFlightDid == did)
                if (isTarget) {
                    Log.w(TAG, "Gateway session for $did was invalidated — transitioning to Unauthenticated")
                    stateGeneration.incrementAndGet()
                    inFlightOwner = 0L
                    inFlightDid = null
                    sessionManager.clearSession()
                    resetGatewayClient()
                    _authState.value = AuthState.Unauthenticated
                } else {
                    Log.i(TAG, "Ignored session invalidation for non-active DID: $did (active=$currentActiveDid, inFlight=$inFlightDid)")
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

    private fun commitGatewaySession(
        generation: Long,
        did: String,
        sessionId: String,
        handle: String? = null
    ): Boolean = synchronized(stateLock) {
        if (generation != stateGeneration.get()) {
            return false
        }
        sessionManager.saveGatewaySession(
            did = did,
            gatewaySessionId = sessionId,
            handle = handle ?: sessionManager.getGatewaySession()?.handle
        )
        true
    }

    private fun commitOAuthSession(
        generation: Long,
        did: String,
        handle: String?
    ): Boolean = synchronized(stateLock) {
        if (generation != stateGeneration.get()) {
            return false
        }
        sessionManager.saveOAuthSession(did = did, handle = handle)
        true
    }

    private fun publishAuthenticated(generation: Long, did: String): Boolean = synchronized(stateLock) {
        if (generation != stateGeneration.get()) {
            return false
        }
        _authState.value = AuthState.Authenticated(did)
        true
    }

    private fun publishUnauthenticated(generation: Long) = synchronized(stateLock) {
        if (generation == stateGeneration.get()) {
            sessionManager.clearSession()
            resetGatewayClient()
            _authState.value = AuthState.Unauthenticated
        }
    }

    private fun publishAuthFailed(generation: Long, message: String) = synchronized(stateLock) {
        if (generation == stateGeneration.get()) {
            resetGatewayClient()
            _authState.value = AuthState.AuthenticationFailed(message)
        }
    }

    private suspend fun performRollbackIfOwned(generation: Long, prevDid: String?) {
        selectionMutex.withLock {
            val shouldRollback = synchronized(stateLock) {
                if (generation == stateGeneration.get()) {
                    stateGeneration.incrementAndGet()
                    true
                } else {
                    false
                }
            }
            if (shouldRollback && prevDid != null) {
                runCatching { gatewaySessionStore.setCurrentDid(prevDid) }
                runCatching { accountManager.setCurrent(prevDid) }
                runCatching { accountManager.refresh() }
            }
        }
    }

    private val mlsSdkManager by lazy {
        EntryPointAccessors.fromApplication(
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

    private suspend fun initializeMLSCore(userDid: String) {
        try {
            refreshMLSEligibility(userDid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "MLS session notification skipped for $userDid: ${e.message} — proceeding with Bluesky session")
        }
    }

    suspend fun refreshMLSEligibility(userDid: String) {
        if (!mlsSdkManager.isMlsChatEnabled()) {
            mlsSdkManager.onAccountSessionAvailable(
                did = userDid,
                evidence = MlsSessionEvidence(
                    accountPdsEndpoint = null,
                    authenticatedApiEndpoint = "",
                    pdsSupportsSpaces = null,
                    grantedOauthScopes = null,
                ),
            )
            return
        }
        val authenticatedApiEndpoint = atProtoClient.networkService.getBaseUrl().trim().trimEnd('/')

        val evidence = try {
            resolveMlsSessionEvidence(userDid, authenticatedApiEndpoint)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not refresh MLS eligibility for $userDid: ${e.message}")
            MlsSessionEvidence(
                accountPdsEndpoint = null,
                authenticatedApiEndpoint = authenticatedApiEndpoint,
                pdsSupportsSpaces = null,
                grantedOauthScopes = null,
            )
        }
        mlsSdkManager.onAccountSessionAvailable(did = userDid, evidence = evidence)
    }

    private suspend fun resolveMlsSessionEvidence(
        userDid: String,
        authenticatedApiEndpoint: String,
    ): MlsSessionEvidence {
        val canonicalDid = MlsSdkManager.stripDidFragment(userDid)
        val sessionResponse = atProtoClient.networkService.performRequest<MlsGatewaySessionInfo>(
            method = "GET",
            endpoint = "$authenticatedApiEndpoint/auth/session",
            headers = mapOf("Accept" to "application/json"),
        )
        val session = sessionResponse.data?.takeIf {
            sessionResponse.responseCode in 200..299 &&
                MlsSdkManager.canonicalDidEquals(it.did, canonicalDid)
        }
        val grantedScopes = session?.grantedScopes
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }

        val didDocument = if (session != null) {
            atProtoClient.com.atproto.identity.resolveDid(
                ComAtprotoIdentityResolveDidParameters(did = DID.parse(canonicalDid)),
            ).data?.didDoc
        } else {
            null
        }
        val pdsEndpoint = didDocument?.let { pdsEndpointFromDidDocument(canonicalDid, it) }
        val hasRequiredScopes = grantedScopes?.let { granted ->
            MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.all { required ->
                MlsSdkManager.scopeGranted(granted, required, canonicalDid)
            }
        } == true
        val pdsSupportsSpaces = if (pdsEndpoint != null && hasRequiredScopes) {
            val probe = atProtoClient.com.atproto.space.listSpaces(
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

    private fun clearMLSData(userDid: String) {
        runCatching { mlsSdkManager.purgeAccountState(userDid) }
            .onFailure { Log.w(TAG, "MLS account purge failed: ${it.message}") }
        runCatching { databaseProvider.deleteDatabase(userDid) }
            .onFailure { Log.w(TAG, "MLS database cleanup failed: ${it.message}") }
    }

    /**
     * Activate a persisted gateway session for [did]: restore the session via
     * the gateway strategy, configure service DIDs, init MLS, and publish
     * [AuthState.Authenticated]. Only publishes state when [did] is still the
     * requested current account (guards against a stale switch completing
     * after another account was selected).
     */
    private suspend fun activateSession(did: String, generation: Long) {
        val sessionId = withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
            atProtoClient.gatewayRestoreSession(did)
        }
        if (generation != stateGeneration.get()) {
            throw CancellationException("Account switch superseded")
        }

        if (sessionId == null) {
            // Transient network failure: keep the account, surface cached state.
            Log.w(TAG, "Session restore for $did returned no session — keeping cached state")
            return
        }
        val committed = commitGatewaySession(
            generation = generation,
            did = did,
            sessionId = sessionId,
            handle = sessionManager.getGatewaySession()?.handle
        )
        if (!committed) {
            throw CancellationException("Account switch superseded")
        }
        configureDefaultServiceDIDs()

        if (generation != stateGeneration.get()) {
            throw CancellationException("Account switch superseded")
        }
        initializeMLSCore(did)

        if (generation != stateGeneration.get()) {
            throw CancellationException("Account switch superseded")
        }
        scheduleAuthenticatedMLSWork()
        val published = publishAuthenticated(generation, did)
        if (!published) {
            throw CancellationException("Account switch superseded")
        }
        Log.i(TAG, "Activated gateway session for $did")
    }

    /**
     * Switch to a different persisted account without logging out the current
     * one. Resume the target DID's gateway session, re-init MLS, and repoint
     * the current-DID pointer. The source account row is retained.
     */
    suspend fun switchAccount(did: String): Result<Unit> = withContext(Dispatchers.IO) {
        val activeDid = (_authState.value as? AuthState.Authenticated)?.did
        val prevDid = activeDid ?: gatewaySessionStore.getCurrentDid()
        val generation = synchronized(stateLock) {
            val gen = stateGeneration.incrementAndGet()
            inFlightOwner = gen
            inFlightDid = did
            gen
        }

        try {
            selectionMutex.withLock {
                if (generation != stateGeneration.get()) {
                    throw CancellationException("Account switch superseded")
                }
                gatewaySessionStore.setCurrentDid(did)
                resetGatewayClient()
                accountManager.setCurrent(did)
                accountManager.refresh()
            }

            if (generation != stateGeneration.get()) {
                throw CancellationException("Account switch superseded")
            }

            activateSession(did, generation)
            BskyPushTokenSyncWorker.enqueueSync(context)
            Result.success(Unit)
        } catch (e: CancellationException) {
            performRollbackIfOwned(generation, prevDid)
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to switch account to $did: ${e.message}", e)
            performRollbackIfOwned(generation, prevDid)
            Result.failure(e)
        } finally {
            clearInFlightIfOwned(generation)
        }
    }

    /**
     * Start adding a second account via the gateway OAuth flow. Existing login
     * flow reused; the new session is upserted on completion.
     */
    suspend fun beginAddAccount(identifier: String? = null): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = atProtoClient.gatewayStartOAuthFlow(identifier)
            synchronized(stateLock) {
                _authState.value = AuthState.OAuthLoginRequired(url)
            }
            url
        }
    }

    /**
     * Log out only the current session (retains the account row so it can be
     * re-logged-in later). For full removal use [removeAccount].
     */
    suspend fun logoutCurrentAccount() = withContext(Dispatchers.IO) {
        val currentDid = synchronized(stateLock) {
            stateGeneration.incrementAndGet()
            inFlightOwner = 0L
            inFlightDid = null
            val did = (_authState.value as? AuthState.Authenticated)?.did
                ?: sessionManager.getGatewaySession()?.did
            _authState.value = AuthState.Unauthenticated
            did
        } ?: gatewaySessionStore.getCurrentDid()
        Log.i(TAG, "Logging out current account: $currentDid")
        runCatching { cancelMLSWork() }
            .onFailure { Log.w(TAG, "MLS WorkManager cancellation failed: ${it.message}") }
        // Retire the current MLS device while auth session/gateway tokens are still live,
        // then purge local MLS state (including stored device_id so re-sign-in rotates it).
        currentDid?.let { did ->
            runCatching { mlsSdkManager.retireCurrentDeviceBounded(did) }
                .onFailure { Log.w(TAG, "MLS device retirement failed: ${it.message}") }
            val token = FirebaseMessagingSupport.currentTokenOrNull(context)
            if (token != null) {
                val registrar = BskyPushRegistrar(context, atProtoClient, accountManager)
                runCatching { registrar.unregister(token, did) }
            }
            clearMLSData(did)
        }
        synchronized(stateLock) {
            sessionManager.clearSession()
            resetGatewayClient()
        }
        runCatching { atProtoClient.gatewayLogoutViaStrategy() }
            .onFailure { Log.w(TAG, "Gateway logout request failed: ${it.message}") }
        accountManager.refresh()
    }

    /**
     * Remove an account entirely: clear its MLS data and gateway session, and
     * drop it from the account list.
     */
    suspend fun removeAccount(did: String) = withContext(Dispatchers.IO) {
        Log.i(TAG, "Removing account: $did")
        val token = FirebaseMessagingSupport.currentTokenOrNull(context)
        if (token != null) {
            val registrar = BskyPushRegistrar(context, atProtoClient, accountManager)
            runCatching { registrar.unregister(token, did) }
        }
        var shouldCancelMLS = false
        synchronized(stateLock) {
            if ((_authState.value as? AuthState.Authenticated)?.did == did || inFlightDid == did) {
                stateGeneration.incrementAndGet()
                inFlightOwner = 0L
                inFlightDid = null
                _authState.value = AuthState.Unauthenticated
                shouldCancelMLS = true
            }
        }
        if (shouldCancelMLS) {
            cancelMLSWork()
        }
        runCatching { mlsSdkManager.retireCurrentDeviceBounded(did) }
            .onFailure { Log.w(TAG, "MLS device retirement failed during removeAccount: ${it.message}") }
        clearMLSData(did)
        accountManager.removeAccount(did)
        resetGatewayClient()
    }

    /**
     * Permanently erase server-side and Space-backed encrypted MLS chat data
     * (`deleteAccountData`) BEFORE deleting the AT Protocol PDS account.
     * Throws if active MLS account wipe fails so PDS deletion does not strand
     * orphaned encrypted server/Space state without user awareness.
     */
    suspend fun deleteEncryptedChatDataBeforeAccountDeletion(did: String) = withContext(Dispatchers.IO) {
        Log.i(TAG, "Deleting server & local encrypted MLS account data prior to PDS deletion: $did")
        val generation = stateGeneration.get()
        fun requireCurrentAccount() {
            val authenticated = (_authState.value as? AuthState.Authenticated)?.did
            check(generation == stateGeneration.get() && MlsSdkManager.canonicalDidEquals(authenticated, did)) {
                "The account changed. Reopen Account Settings for the account you want to delete."
            }
        }
        requireCurrentAccount()
        val gateway = atProtoClient.networkService.getBaseUrl().trim().trimEnd('/')
        val evidence = resolveMlsSessionEvidence(did, gateway)
        requireCurrentAccount()
        mlsSdkManager.confirmHostedAccountErasure(did, evidence)
        requireCurrentAccount()
    }
    /**
     * Purge local encrypted MLS data and session state for the given DID on account deletion.
     */
    suspend fun purgeLocalAccountData(did: String) = withContext(Dispatchers.IO) {
        Log.i(TAG, "Purging local data for account: $did")
        clearMLSData(did)
        accountManager.removeAccount(did)
        synchronized(stateLock) {
            if ((_authState.value as? AuthState.Authenticated)?.did == did || inFlightDid == did) {
                stateGeneration.incrementAndGet()
                inFlightOwner = 0L
                inFlightDid = null
                _authState.value = AuthState.Unauthenticated
                resetGatewayClient()
            }
        }
    }

    /**
     * Attempt to restore session from secure storage on app launch.
     *
     * First tries to restore a gateway session. If OAuth is configured and
     * the gateway session is not available, falls back to OAuth token
     * restoration via Petrel's AuthenticationService.
     */
    suspend fun restoreSession() = withContext(Dispatchers.IO) {
        val generation = synchronized(stateLock) {
            val gen = stateGeneration.incrementAndGet()
            inFlightOwner = gen
            inFlightDid = null
            _authState.value = AuthState.Loading
            gen
        }

        // Canonical source: ConfidentialGatewayStrategy's persistent storage.
        // Fallback: legacy SessionManager entry (migration from older builds).
        val currentDid = gatewaySessionStore.getCurrentDid()
            ?: sessionManager.getGatewaySession()?.did?.takeIf { it.isNotEmpty() }

        if (generation != stateGeneration.get()) return@withContext

        if (currentDid == null) {
            clearInFlightIfOwned(generation)
            if (sessionManager.hasLegacyTokenSession()) {
                Log.w(TAG, "Clearing legacy token session; Android now restores through the gateway session only")
                synchronized(stateLock) {
                    if (generation == stateGeneration.get()) {
                        sessionManager.clearSession()
                    }
                }
            }

            // Try OAuth session restoration if configured
            val authService = atProtoClient.authService
            if (authService != null) {
                Log.i(TAG, "No gateway session; attempting OAuth session restore")
                // A failed restore (unreadable token store, network error) must end at the
                // sign-in screen. Letting it escape leaves the app on Loading at launch.
                val restored = try {
                    authService.restoreSession()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "OAuth restore failed: ${e.message}")
                    publishUnauthenticated(generation)
                    return@withContext
                }
                if (generation != stateGeneration.get()) return@withContext
                if (restored) {
                    val did = authService.getActiveDid()
                    if (did != null) {
                        configureDefaultServiceDIDs()
                        initializeMLSCore(did)
                        val published = publishAuthenticated(generation, did)
                        if (published) {
                            scheduleAuthenticatedMLSWork()
                        }
                        return@withContext
                    }
                }
            }

            publishUnauthenticated(generation)
            Log.i(TAG, "No active session found")
            return@withContext
        }

        synchronized(stateLock) {
            if (inFlightOwner == generation) {
                inFlightDid = currentDid
            }
        }
        Log.i(TAG, "Restoring gateway session for user: $currentDid")

        try {
            // Migrate legacy SessionManager session into the strategy store if
            // the strategy doesn't have it yet (first launch after the upgrade).
            if (gatewaySessionStore.getSession(currentDid) == null) {
                val legacy = sessionManager.getGatewaySession()
                if (legacy != null && legacy.did == currentDid) {
                    gatewaySessionStore.saveSession(currentDid, legacy.gatewaySessionId)
                    gatewaySessionStore.setCurrentDid(currentDid)
                    Log.i(TAG, "Migrated legacy gateway session for $currentDid into encrypted store")
                }
            }

            if (generation != stateGeneration.get()) return@withContext

            val sessionId = withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
                atProtoClient.gatewayRestoreSession(currentDid)
            }
            if (generation != stateGeneration.get()) return@withContext

            if (sessionId == null) {
                Log.w(TAG, "No persisted session for $currentDid — treating as unauthenticated")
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
                Log.w(TAG, "Gateway session for $currentDid is expired — treating as unauthenticated")
                publishUnauthenticated(generation)
                return@withContext
            } catch (e: Exception) {
                // If offline or network error, keep cached session for offline use
                Log.i(TAG, "Gateway session check skipped or network unavailable (${e.message}) — proceeding with cached session")
            }

            val committed = commitGatewaySession(
                generation = generation,
                did = currentDid,
                sessionId = sessionId,
                handle = sessionManager.getGatewaySession()?.handle
            )
            if (!committed) return@withContext

            configureDefaultServiceDIDs()

            if (generation != stateGeneration.get()) return@withContext
            initializeMLSCore(currentDid)

            val published = publishAuthenticated(generation, currentDid)
            if (!published) return@withContext

            scheduleAuthenticatedMLSWork()
            Log.i(TAG, "Gateway session restored for $currentDid")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            synchronized(stateLock) {
                if (generation != stateGeneration.get()) return@withContext
                Log.e(TAG, "Failed to restore gateway session: ${e.message}", e)
                val message = e.message ?: ""
                if (message.contains("SessionExpired", ignoreCase = true)
                    || message.contains("session_expired", ignoreCase = true)
                    || message.contains("MissingSession", ignoreCase = true)
                    || e is GatewayException.SessionExpired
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

    suspend fun beginGatewayLogin(identifier: String? = null): String = withContext(Dispatchers.IO) {
        val generation = synchronized(stateLock) {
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
     * Start a full OAuth 2.0 flow (if configured), falling back to gateway login.
     *
     * @param identifier User handle, email, or DID.
     * @param pdsUrl Optional PDS URL for direct OAuth.
     * @return The authorization URL to open in a browser.
     */
    suspend fun beginOAuthLogin(
        identifier: String,
        pdsUrl: String? = null
    ): String = withContext(Dispatchers.IO) {
        val authService = atProtoClient.authService
        if (authService != null) {
            val generation = synchronized(stateLock) {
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
                Log.w(TAG, "OAuth flow start failed, falling back to gateway: ${e.message}")
            }
        }
        beginGatewayLogin(identifier)
    }

    /**
     * Complete an OAuth callback. Handles both gateway and full OAuth callbacks.
     */
    suspend fun completeOAuthLogin(callbackUrl: String) = withContext(Dispatchers.IO) {
        val generation = synchronized(stateLock) {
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
                val committed = commitOAuthSession(
                    generation = generation,
                    did = did,
                    handle = handle
                )
                if (!committed) return@withContext

                accountManager.setCurrent(did)
                accountManager.refresh()
                configureDefaultServiceDIDs()

                if (generation != stateGeneration.get()) return@withContext
                initializeMLSCore(did)

                val published = publishAuthenticated(generation, did)
                if (!published) return@withContext

                scheduleAuthenticatedMLSWork()
                Log.i(TAG, "OAuth login successful for $did")
                return@withContext
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "OAuth callback failed: ${e.message}", e)
                publishAuthFailed(generation, e.message ?: "OAuth login failed")
                return@withContext
            } finally {
                clearInFlightIfOwned(generation)
            }
        }

        // Fall back to gateway callback
        completeGatewayLogin(callbackUrl)
    }

    suspend fun completeGatewayLogin(callbackUrl: String) = withContext(Dispatchers.IO) {
        val generation = synchronized(stateLock) {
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
            // AndroidGatewaySessionStore (EncryptedSharedPreferences) is the
            // canonical store for the session UUID; SessionManager.did is
            // kept in sync as a cache.
            val sessionId = gatewaySessionStore.getSession(result.did)
                ?: throw IllegalStateException(
                    "Gateway strategy did not persist session for ${result.did}"
                )
            val committed = commitGatewaySession(
                generation = generation,
                did = result.did,
                sessionId = sessionId,
                handle = result.handle
            )
            if (!committed) return@withContext

            accountManager.setCurrent(result.did)
            accountManager.refresh()
            configureDefaultServiceDIDs()

            if (generation != stateGeneration.get()) return@withContext
            initializeMLSCore(result.did)

            val published = publishAuthenticated(generation, result.did)
            if (!published) return@withContext

            scheduleAuthenticatedMLSWork()
            Log.i(TAG, "Gateway login successful for ${result.did}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gateway login callback failed: ${e::class.simpleName}: ${e.message}", e)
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
                Log.w(TAG, "Token refresh failed: ${e.message}")
                null
            }
        }
    }

    /**
     * Log in with identifier (handle/email) and password.
     */
    suspend fun login(identifier: String, password: String) = withContext(Dispatchers.IO) {
        _authState.value = AuthState.Loading
        val authUrl = beginGatewayLogin(identifier)
        _authState.value = AuthState.OAuthLoginRequired(authUrl)
        Log.i(TAG, "Password login disabled; gateway auth URL generated for $identifier")
    }

    /**
     * Log out the current user.
     */
    suspend fun logout() = withContext(Dispatchers.IO) {
        val currentDid = synchronized(stateLock) {
            stateGeneration.incrementAndGet()
            inFlightOwner = 0L
            inFlightDid = null
            val did = (_authState.value as? AuthState.Authenticated)?.did
                ?: sessionManager.getGatewaySession()?.did
            _authState.value = AuthState.Unauthenticated
            did
        } ?: gatewaySessionStore.getCurrentDid()
        runCatching { cancelMLSWork() }
            .onFailure { Log.w(TAG, "MLS WorkManager cancellation failed: ${it.message}") }

        try {
            // Retire current MLS device while auth token is still live, before clearing session/gateway.
            currentDid?.let { did ->
                runCatching { mlsSdkManager.retireCurrentDeviceBounded(did) }
                    .onFailure { Log.w(TAG, "MLS device retirement failed during logout: ${it.message}") }
            }

            // Logout from OAuth service if configured
            atProtoClient.authService?.let { authService ->
                runCatching { authService.logout() }
                    .onFailure { Log.w(TAG, "OAuth logout failed: ${it.message}") }
            }

            // Strategy's logout() calls /auth/logout, deletes the per-DID
            // session from the encrypted store, and clears the current-DID
            // pointer — all in one place.
            runCatching { atProtoClient.gatewayLogoutViaStrategy() }
                .onFailure { error ->
                    Log.w(TAG, "Gateway logout request failed: ${error.message}")
                }

            // Clear local data (including stored device_id so re-sign-in mints a fresh UUIDv4)
            currentDid?.let {
                clearMLSData(it)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Logout error: ${e.message}")
        } finally {
            synchronized(stateLock) {
                sessionManager.clearSession()
                resetGatewayClient()
                _authState.value = AuthState.Unauthenticated
            }
        }
    }
}

@Serializable
private data class MlsGatewaySessionInfo(
    val did: String,
    @SerialName("granted_scopes")
    val grantedScopes: List<String>? = null,
)

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MlsSdkManagerEntryPoint {
    fun mlsSdkManager(): MlsSdkManager
}

sealed class AuthState {
    object Unauthenticated : AuthState()
    object Loading : AuthState()
    data class Authenticated(val did: String) : AuthState()
    data class OAuthLoginRequired(val authUrl: String) : AuthState()
    data class AuthenticationFailed(val error: String) : AuthState()
}

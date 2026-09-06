package blue.catbird.data.auth

import android.content.Context
import android.net.Uri
import android.util.Log
import blue.catbird.BuildConfig
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.mls.MLSCredentialStore
import blue.catbird.mls.MLSClientEntryPoint
import blue.catbird.mls.MLSSessionLifecycleEntryPoint
import blue.catbird.mls.MLSStorageCoordinator
import blue.catbird.petrel.auth.oauth.SessionState
import blue.catbird.petrel.auth.token.TokenRefreshResult
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayHandleCallback
import blue.catbird.petrel.client.gatewayLogoutViaStrategy
import blue.catbird.services.notifications.BskyPushRegistrar
import blue.catbird.services.notifications.FirebaseMessagingSupport
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.client.gatewayStartOAuthFlow
import blue.catbird.petrel.client.gatewayStrategy
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock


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

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val authState: StateFlow<AuthState> = _authState
    private val authStateMutex = Mutex()


    private val mlsSessionLifecycle by lazy {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            MLSSessionLifecycleEntryPoint::class.java,
        ).mlsSessionLifecycle()
    }

    private val mlsCredentialStore by lazy {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            MLSCredentialCleanupEntryPoint::class.java,
        ).mlsCredentialStore()
    }

    private fun resetGatewayClient() {
        atProtoClient.setAuthMode(AuthMode.Gateway)
    }

    private fun configureDefaultServiceDIDs() {
        atProtoClient.setServiceDID(BSKY_APPVIEW_DID, "app.bsky")
        atProtoClient.setServiceDID(BSKY_CHAT_DID, "chat.bsky")
        atProtoClient.setServiceDID(MLS_CHAT_DID, "blue.catbird.chat")
    }
    private suspend fun initializeMLSCore(userDid: String, sessionRevision: Long) {
        if (MLSStorageCoordinator.currentRevision(userDid) != sessionRevision) {
            throw IllegalStateException("Stale MLS initialization for $userDid: revision changed ($sessionRevision vs ${MLSStorageCoordinator.currentRevision(userDid)})")
        }
        try {
            val ready = mlsSessionLifecycle.initializeForAuthenticatedUser(userDid, sessionRevision)
            if (!ready) {
                Log.w(TAG, "MLS initialization did not publish key packages for $userDid — will retry via background sync")
            } else {
                Log.i(TAG, "MLS initialized for $userDid")
            }
        } catch (e: Throwable) {
            if (MLSStorageCoordinator.currentRevision(userDid) != sessionRevision) {
                throw IllegalStateException("Stale MLS initialization for $userDid: revision changed during initialization ($sessionRevision vs ${MLSStorageCoordinator.currentRevision(userDid)})", e)
            }
            Log.w(TAG, "MLS initialization failed for $userDid: ${e.message} — proceeding with Bluesky session")
        }
    }

    private fun scheduleAuthenticatedMLSWork() {
        MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(context)
    }

    private fun cancelMLSWork() {
        MLSAuthenticatedWorkScheduler.cancel(context)
    }


    private fun resetMLSAccount(userDid: String) {
        runCatching {
            val mlsClient = EntryPointAccessors.fromApplication(
                context.applicationContext,
                MLSClientEntryPoint::class.java,
            ).mlsClient()
            mlsClient.resetAccount(userDid)
        }.onFailure { e ->
            Log.w(TAG, "MLSClient resetAccount failed: ${e.message}, falling back to coordinateReset directly")
            databaseProvider.clearDatabase(userDid)
            val keyStoreManager = KeyStoreManager(context.applicationContext)
            MLSStorageCoordinator.coordinateReset(
                context = context.applicationContext,
                userDid = userDid,
                keyStoreManager = keyStoreManager,
                credentialStore = mlsCredentialStore,
            )
        }
    }

    /**
     * Activate a persisted gateway session for [did]: restore the session via
     * the gateway strategy, configure service DIDs, init MLS, and publish
     * [AuthState.Authenticated]. Only publishes state when [did] is still the
     * requested current account (guards against a stale switch completing
     * after another account was selected).
     */
    private suspend fun activateSession(did: String, sessionRevision: Long) {
        val sessionId = withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
            atProtoClient.gatewayRestoreSession(did)
        }
        if (sessionId == null) {
            // Transient network failure: keep the account, surface cached state.
            Log.w(TAG, "Session restore for $did returned no session — keeping cached state")
            return
        }
        if (MLSStorageCoordinator.currentRevision(did) != sessionRevision) {
            Log.w(TAG, "Account $did was reset during session restore await — aborting stale activation")
            return
        }
        if (gatewaySessionStore.getCurrentDid() != did) {
            Log.w(TAG, "Current account changed away from $did during session restore — aborting stale activation")
            return
        }
        sessionManager.saveGatewaySession(
            did = did,
            gatewaySessionId = sessionId,
            handle = sessionManager.getGatewaySession()?.handle
        )
        configureDefaultServiceDIDs()
        initializeMLSCore(did, sessionRevision)
        authStateMutex.withLock {
            if (MLSStorageCoordinator.currentRevision(did) == sessionRevision &&
                gatewaySessionStore.getCurrentDid() == did
            ) {
                scheduleAuthenticatedMLSWork()
                _authState.value = AuthState.Authenticated(did)
                Log.i(TAG, "Activated gateway session for $did")
            } else {
                Log.w(TAG, "Account $did was reset/cleared before state publication — aborting")
                if ((_authState.value as? AuthState.Authenticated)?.did == did || _authState.value is AuthState.Loading) {
                    _authState.value = AuthState.Unauthenticated
                }
            }
        }
    }
    /**
     * Switch to a different persisted account without logging out the current
     * one. Resume the target DID's gateway session, re-init MLS, and repoint
     * the current-DID pointer. The source account row is retained.
     */
    suspend fun switchAccount(did: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val sessionRevision = MLSStorageCoordinator.currentRevision(did)
            gatewaySessionStore.setCurrentDid(did)
            resetGatewayClient()
            accountManager.setCurrent(did)
            accountManager.refresh()
            activateSession(did, sessionRevision)
            BskyPushTokenSyncWorker.enqueueSync(context)
        }.onFailure { e ->
            Log.e(TAG, "Failed to switch account to $did: ${e.message}", e)
            // Restore previous current pointer on failure
            val prev = _authState.value
            if (prev is AuthState.Authenticated) {
                gatewaySessionStore.setCurrentDid(prev.did)
            }
        }
    }

    /**
     * Start adding a second account via the gateway OAuth flow. Existing login
     * flow reused; the new session is upserted on completion.
     */
    suspend fun beginAddAccount(identifier: String? = null): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = atProtoClient.gatewayStartOAuthFlow(identifier)
            _authState.value = AuthState.OAuthLoginRequired(url)
            url
        }
    }

    /**
     * Log out only the current session (retains the account row so it can be
     * re-logged-in later). For full removal use [removeAccount].
     */
    suspend fun logoutCurrentAccount() = withContext(Dispatchers.IO) {
        val currentDid = (_authState.value as? AuthState.Authenticated)?.did
            ?: gatewaySessionStore.getCurrentDid()
        Log.i(TAG, "Logging out current account: $currentDid")
        currentDid?.let { did ->
            MLSStorageCoordinator.nextRevision(did)
            if (gatewaySessionStore.getCurrentDid() == did) {
                gatewaySessionStore.setCurrentDid(null)
            }
        }
        authStateMutex.withLock {
            cancelMLSWork()
            _authState.value = AuthState.Unauthenticated
        }
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                MLSClientEntryPoint::class.java,
            ).mlsClient().shutdown()
        }
        runCatching { atProtoClient.gatewayLogoutViaStrategy() }
            .onFailure { Log.w(TAG, "Gateway logout request failed: ${it.message}") }
        currentDid?.let { did ->
            val token = FirebaseMessagingSupport.currentTokenOrNull(context)
            if (token != null) {
                val registrar = BskyPushRegistrar(context, atProtoClient, accountManager)
                runCatching { registrar.unregister(token, did) }
            }
            sessionManager.clearSession()
            resetGatewayClient()
        }
        accountManager.refresh()
    }

    /**
     * Remove an account entirely: clear its MLS data and gateway session, and
     * drop it from the account list.
     */
    suspend fun removeAccount(did: String) = withContext(Dispatchers.IO) {
        Log.i(TAG, "Removing account: $did")
        // Invalidate revision and clear pointer at removal start
        MLSStorageCoordinator.nextRevision(did)
        MLSStorageCoordinator.markTombstoned(did)
        if (gatewaySessionStore.getCurrentDid() == did) {
            gatewaySessionStore.setCurrentDid(null)
        }
        authStateMutex.withLock {
            cancelMLSWork()
            if ((_authState.value as? AuthState.Authenticated)?.did == did || _authState.value is AuthState.Loading) {
                _authState.value = AuthState.Unauthenticated
            }
        }
        val token = FirebaseMessagingSupport.currentTokenOrNull(context)
        if (token != null) {
            val registrar = BskyPushRegistrar(context, atProtoClient, accountManager)
            runCatching { registrar.unregister(token, did) }
        }
        resetMLSAccount(did)
        accountManager.removeAccount(did)
        resetGatewayClient()
        authStateMutex.withLock {
            if ((_authState.value as? AuthState.Authenticated)?.did == did) {
                _authState.value = AuthState.Unauthenticated
            }
        }
    }
    /**
     * Purge local encrypted MLS data and session state for the given DID on account deletion.
     */
    suspend fun purgeLocalAccountData(did: String) = withContext(Dispatchers.IO) {
        Log.i(TAG, "Purging local data for account: $did")
        MLSStorageCoordinator.nextRevision(did)
        MLSStorageCoordinator.markTombstoned(did)
        if (gatewaySessionStore.getCurrentDid() == did) {
            gatewaySessionStore.setCurrentDid(null)
        }
        authStateMutex.withLock {
            if ((_authState.value as? AuthState.Authenticated)?.did == did || _authState.value is AuthState.Loading) {
                _authState.value = AuthState.Unauthenticated
            }
        }
        resetMLSAccount(did)
        accountManager.removeAccount(did)
        resetGatewayClient()
        authStateMutex.withLock {
            if ((_authState.value as? AuthState.Authenticated)?.did == did) {
                _authState.value = AuthState.Unauthenticated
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
        _authState.value = AuthState.Loading

        // Canonical source: ConfidentialGatewayStrategy's persistent storage.
        // Fallback: legacy SessionManager entry (migration from older builds).
        val currentDid = gatewaySessionStore.getCurrentDid()
            ?: sessionManager.getGatewaySession()?.did?.takeIf { it.isNotEmpty() }

        if (currentDid == null) {
            if (sessionManager.hasLegacyTokenSession()) {
                Log.w(TAG, "Clearing legacy token session; Android now restores through the gateway session only")
                sessionManager.clearSession()
            }

            // Try OAuth session restoration if configured
            val authService = atProtoClient.authService
            if (authService != null) {
                Log.i(TAG, "No gateway session; attempting OAuth session restore")
                try {
                    val restored = authService.restoreSession()
                    if (restored) {
                        val did = authService.getActiveDid()!!
                        val sessionRevision = MLSStorageCoordinator.currentRevision(did)
                        configureDefaultServiceDIDs()
                        initializeMLSCore(did, sessionRevision)
                        authStateMutex.withLock {
                            if (MLSStorageCoordinator.currentRevision(did) == sessionRevision) {
                                _authState.value = AuthState.Authenticated(did)
                                scheduleAuthenticatedMLSWork()
                                return@withContext
                            } else {
                                Log.w(TAG, "Account $did was reset during OAuth initialization — aborting state/work publish")
                                _authState.value = AuthState.Unauthenticated
                                return@withContext
                            }
                        }
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "OAuth restore failed: ${e.message}")
                    _authState.value = AuthState.Unauthenticated
                    return@withContext
                }
            }

            resetGatewayClient()
            Log.i(TAG, "No active session found")
            _authState.value = AuthState.Unauthenticated
            return@withContext
        }

        Log.i(TAG, "Restoring gateway session for user: $currentDid")
        val sessionRevision = MLSStorageCoordinator.currentRevision(currentDid)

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

            val sessionId = withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
                atProtoClient.gatewayRestoreSession(currentDid)
            }
            if (sessionId == null) {
                Log.w(TAG, "No persisted session for $currentDid — treating as unauthenticated")
                sessionManager.clearSession()
                resetGatewayClient()
                _authState.value = AuthState.Unauthenticated
                return@withContext
            }

            if (MLSStorageCoordinator.currentRevision(currentDid) != sessionRevision) {
                Log.w(TAG, "Account $currentDid was reset during gateway session restore await — aborting stale activation")
                _authState.value = AuthState.Unauthenticated
                return@withContext
            }
            if (gatewaySessionStore.getCurrentDid() != currentDid) {
                Log.w(TAG, "Current account changed/cleared away from $currentDid during gateway session restore await — aborting stale activation")
                _authState.value = AuthState.Unauthenticated
                return@withContext
            }

            // Strategy already set NetworkService headers + refreshed
            // /auth/session. Sync SessionManager cache for legacy callers.
            sessionManager.saveGatewaySession(
                did = currentDid,
                gatewaySessionId = sessionId,
                handle = sessionManager.getGatewaySession()?.handle
            )
            configureDefaultServiceDIDs()
            initializeMLSCore(currentDid, sessionRevision)
            authStateMutex.withLock {
                if (MLSStorageCoordinator.currentRevision(currentDid) == sessionRevision &&
                    gatewaySessionStore.getCurrentDid() == currentDid
                ) {
                    _authState.value = AuthState.Authenticated(currentDid)
                    scheduleAuthenticatedMLSWork()
                    Log.i(TAG, "Gateway session restored for $currentDid")
                } else {
                    Log.w(TAG, "Account $currentDid was reset/cleared before state publication — aborting")
                    _authState.value = AuthState.Unauthenticated
                    return@withContext
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore gateway session: ${e.message}", e)
            // Strategy's handleUnauthorizedResponse already clears the session
            // on terminal 401s. For other errors, don't nuke the session — the
            // user may just be offline.
            val message = e.message ?: ""
            if (message.contains("SessionExpired", ignoreCase = true)
                || message.contains("session_expired", ignoreCase = true)
                || message.contains("MissingSession", ignoreCase = true)
            ) {
                sessionManager.clearSession()
                _authState.value = AuthState.Unauthenticated
                resetGatewayClient()
            } else {
                _authState.value = AuthState.AuthenticationFailed("Session restore failed")
            }
        }
    }

    suspend fun beginGatewayLogin(identifier: String? = null): String = withContext(Dispatchers.IO) {
        _authState.value = AuthState.Unauthenticated // Reset so re-login works after cancel
        resetGatewayClient()
        // ConfidentialGatewayStrategy adds the exact registered callback URL
        // and a process-memory browser nonce. Nest binds both to the OAuth
        // initiation and returns only a short-lived, single-use exchange code.
        val authUrl = atProtoClient.gatewayStartOAuthFlow(identifier)
        _authState.value = AuthState.OAuthLoginRequired(authUrl)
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
            _authState.value = AuthState.Loading
            try {
                val url = atProtoClient.startOAuthFlow(identifier, pdsUrl)
                _authState.value = AuthState.OAuthLoginRequired(url)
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
        _authState.value = AuthState.Loading
        val authService = atProtoClient.authService

        // If this looks like a direct OAuth callback (has 'code' param), use OAuth flow
        if (authService != null && callbackUrl.contains("code=")) {
            try {
                val (did, handle, _) = atProtoClient.handleOAuthCallback(callbackUrl)
                val sessionRevision = MLSStorageCoordinator.currentRevision(did)
                val activeDid = authService.getActiveDid() ?: gatewaySessionStore.getCurrentDid()
                if (activeDid != did) {
                    Log.w(TAG, "Account switched away from $did before OAuth session save — aborting")
                    _authState.value = AuthState.Unauthenticated
                    return@withContext
                }
                sessionManager.saveOAuthSession(did = did, handle = handle)
                accountManager.setCurrent(did)
                accountManager.refresh()
                configureDefaultServiceDIDs()
                initializeMLSCore(did, sessionRevision)
                authStateMutex.withLock {
                    val currentActive = authService.getActiveDid() ?: gatewaySessionStore.getCurrentDid()
                    if (MLSStorageCoordinator.currentRevision(did) == sessionRevision && currentActive == did) {
                        _authState.value = AuthState.Authenticated(did)
                        scheduleAuthenticatedMLSWork()
                        Log.i(TAG, "OAuth login successful for $did")
                        return@withContext
                    } else {
                        Log.w(TAG, "Account $did was reset/switched during OAuth login init — aborting state/work publish")
                        _authState.value = AuthState.Unauthenticated
                        return@withContext
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "OAuth callback failed: ${e.message}", e)
                _authState.value = AuthState.AuthenticationFailed(e.message ?: "OAuth login failed")
                return@withContext
            }
        }

        // Fall back to gateway callback
        completeGatewayLogin(callbackUrl)
    }

    suspend fun completeGatewayLogin(callbackUrl: String) = withContext(Dispatchers.IO) {
        _authState.value = AuthState.Loading
        try {
            // gatewayHandleCallback delegates to ConfidentialGatewayStrategy,
            // which validates the exact callback, atomically consumes the
            // process-memory browser nonce, redeems the one-time code through
            // POST /auth/exchange, and only then hydrates GET /auth/session.
            // The callback URL never carries the live gateway credential.
            val result = atProtoClient.gatewayHandleCallback(callbackUrl)
            val sessionRevision = MLSStorageCoordinator.currentRevision(result.did)

            // Mirror to the legacy SessionManager so existing consumers that
            // read sessionManager.getSession()?.did keep working. The strategy's
            // AndroidGatewaySessionStore (EncryptedSharedPreferences) is the
            // canonical store for the session UUID; SessionManager.did is
            // kept in sync as a cache.
            val sessionId = gatewaySessionStore.getSession(result.did)
                ?: throw IllegalStateException(
                    "Gateway strategy did not persist session for ${result.did}"
                )
            if (gatewaySessionStore.getCurrentDid() != result.did) {
                Log.w(TAG, "Current account changed away from ${result.did} before gateway session save — aborting")
                _authState.value = AuthState.Unauthenticated
                return@withContext
            }
            sessionManager.saveGatewaySession(
                did = result.did,
                gatewaySessionId = sessionId,
                handle = result.handle
            )
            accountManager.setCurrent(result.did)
            accountManager.refresh()
            configureDefaultServiceDIDs()
            initializeMLSCore(result.did, sessionRevision)
            authStateMutex.withLock {
                if (MLSStorageCoordinator.currentRevision(result.did) == sessionRevision &&
                    gatewaySessionStore.getCurrentDid() == result.did
                ) {
                    _authState.value = AuthState.Authenticated(result.did)
                    scheduleAuthenticatedMLSWork()
                    Log.i(TAG, "Gateway login successful for ${result.did}")
                } else {
                    Log.w(TAG, "Account ${result.did} was reset/switched during gateway login init — aborting state/work publish")
                    _authState.value = AuthState.Unauthenticated
                    return@withContext
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gateway login failed: ${e.message}", e)
            resetGatewayClient()
            _authState.value = AuthState.AuthenticationFailed(e.message ?: "Gateway login failed")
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
        val currentDid = (_authState.value as? AuthState.Authenticated)?.did
            ?: gatewaySessionStore.getCurrentDid()
            ?: sessionManager.getGatewaySession()?.did
        Log.i(TAG, "Logging out user: $currentDid")
        runCatching { cancelMLSWork() }
            .onFailure { Log.w(TAG, "MLS WorkManager cancellation failed: ${it.message}") }

        try {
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

            // Release cached database and active MLS client resources on routine logout without deleting clean DB/keys/credentials
            currentDid?.let { did ->
                runCatching { databaseProvider.clearDatabase(did) }
                runCatching {
                    EntryPointAccessors.fromApplication(
                        context.applicationContext,
                        MLSClientEntryPoint::class.java,
                    ).mlsClient().shutdown()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Logout error: ${e.message}")
        } finally {
            sessionManager.clearSession()
            resetGatewayClient()
            _authState.value = AuthState.Unauthenticated
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MLSCredentialCleanupEntryPoint {
    fun mlsCredentialStore(): MLSCredentialStore
}

sealed class AuthState {
    object Unauthenticated : AuthState()
    object Loading : AuthState()
    data class Authenticated(val did: String) : AuthState()
    data class OAuthLoginRequired(val authUrl: String) : AuthState()
    data class AuthenticationFailed(val error: String) : AuthState()
}

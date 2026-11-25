package blue.catbird.data.auth

import android.content.Context
import android.util.Log
import blue.catbird.crypto.KeyStoreManager
import blue.catbird.mls.MLSClientEntryPoint
import blue.catbird.mls.MLSStorageCoordinator
import blue.catbird.mls.MLSCredentialStore
import blue.catbird.mls.MLSSessionLifecycleEntryPoint
import blue.catbird.petrel.auth.token.TokenRefreshResult
import blue.catbird.petrel.client.AuthMode
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayHandleCallback
import blue.catbird.petrel.client.gatewayLogoutViaStrategy
import blue.catbird.services.notifications.BskyPushRegistrar
import blue.catbird.services.notifications.FirebaseMessagingSupport
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.client.gatewayCheckSession
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.client.gatewayStartOAuthFlow
import blue.catbird.petrel.client.onSessionInvalidated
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

    private fun matchesTarget(generation: Long, did: String, revision: Long, selectedDid: String?): Boolean {
        if (generation != stateGeneration.get()) return false
        if (selectedDid == did && MLSStorageCoordinator.currentRevision(did) == revision) {
            inFlightDid = did
            return true
        }
        // The selection or its storage was replaced outside this operation.
        // Its switch rollback must not restore the obsolete current-DID pointer.
        stateGeneration.incrementAndGet()
        inFlightOwner = 0L
        inFlightDid = null
        if (sessionManager.getSession()?.did == did) sessionManager.clearSession()
        resetGatewayClient()
        _authState.value = AuthState.Unauthenticated
        return false
    }

    private fun commitGatewaySession(
        generation: Long,
        did: String,
        sessionId: String,
        revision: Long,
        selectedDid: String?,
        handle: String? = null
    ): Boolean = synchronized(stateLock) {
        if (!matchesTarget(generation, did, revision, selectedDid)) {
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
        revision: Long,
        selectedDid: String?,
        handle: String?
    ): Boolean = synchronized(stateLock) {
        if (!matchesTarget(generation, did, revision, selectedDid)) {
            return false
        }
        sessionManager.saveOAuthSession(did = did, handle = handle)
        true
    }

    private fun publishAuthenticated(generation: Long, did: String, revision: Long, selectedDid: String?): Boolean = synchronized(stateLock) {
        if (!matchesTarget(generation, did, revision, selectedDid)) {
            return false
        }
        _authState.value = AuthState.Authenticated(did)
        scheduleAuthenticatedMLSWork()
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
    private suspend fun initializeMLSCore(userDid: String, revision: Long) {
        if (MLSStorageCoordinator.currentRevision(userDid) != revision) return
        try {
            val ready = mlsSessionLifecycle.initializeForAuthenticatedUser(userDid, revision)
            if (!ready) {
                Log.w(TAG, "MLS initialization did not publish key packages for $userDid — will retry via background sync")
            } else {
                Log.i(TAG, "MLS initialized for $userDid")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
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
    private suspend fun activateSession(did: String, generation: Long, revision: Long) {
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
            revision = revision,
            selectedDid = gatewaySessionStore.getCurrentDid(),
            handle = sessionManager.getGatewaySession()?.handle
        )
        if (!committed) {
            throw CancellationException("Account switch superseded")
        }
        configureDefaultServiceDIDs()

        if (generation != stateGeneration.get()) {
            throw CancellationException("Account switch superseded")
        }
        initializeMLSCore(did, revision)

        val published = publishAuthenticated(generation, did, revision, gatewaySessionStore.getCurrentDid())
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
        val revision = MLSStorageCoordinator.currentRevision(did)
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

            activateSession(did, generation, revision)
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
        selectionMutex.withLock {
            val did = signOutLocally(gatewaySessionStore.getCurrentDid())
            did?.let {
                val token = FirebaseMessagingSupport.currentTokenOrNull(context)
                if (token != null) {
                    val registrar = BskyPushRegistrar(context, atProtoClient, accountManager)
                    runCatching { registrar.unregister(token, it) }
                }
            }
            logoutGateway(did)
            accountManager.refresh()
        }
    }

    private fun signOutLocally(storedDid: String?): String? = synchronized(stateLock) {
        val did = (_authState.value as? AuthState.Authenticated)?.did
            ?: storedDid ?: sessionManager.getGatewaySession()?.did
        stateGeneration.incrementAndGet()
        inFlightOwner = 0L
        inFlightDid = null
        did?.let(MLSStorageCoordinator::nextRevision)
        sessionManager.clearSession()
        resetGatewayClient()
        _authState.value = AuthState.Unauthenticated
        runCatching { cancelMLSWork() }
        did?.let { runCatching { databaseProvider.clearDatabase(it) } }
        runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, MLSClientEntryPoint::class.java).mlsClient().shutdown()
        }
        did
    }

    private suspend fun logoutGateway(did: String?) {
        runCatching { atProtoClient.gatewayLogoutViaStrategy() }
            .onFailure { Log.w(TAG, "Gateway logout request failed: ${it.message}") }
        if (did != null && gatewaySessionStore.getCurrentDid() == did) {
            gatewaySessionStore.setCurrentDid(null)
        }
    }

    /**
     * Remove an account entirely: clear its MLS data and gateway session, and
     * drop it from the account list.
     */
    suspend fun removeAccount(did: String) = withContext(Dispatchers.IO) {
        Log.i(TAG, "Removing account: $did")
        selectionMutex.withLock {
            invalidateRemovedAccount(did)
            val token = FirebaseMessagingSupport.currentTokenOrNull(context)
            if (token != null) {
                val registrar = BskyPushRegistrar(context, atProtoClient, accountManager)
                runCatching { registrar.unregister(token, did) }
            }
            resetMLSAccount(did)
            accountManager.removeAccount(did)
        }
    }

    suspend fun purgeLocalAccountData(did: String) = withContext(Dispatchers.IO) {
        selectionMutex.withLock {
            invalidateRemovedAccount(did)
            resetMLSAccount(did)
            accountManager.removeAccount(did)
        }
    }

    private suspend fun invalidateRemovedAccount(did: String) {
        val wasCurrent = gatewaySessionStore.getCurrentDid() == did
        synchronized(stateLock) {
            MLSStorageCoordinator.nextRevision(did)
            MLSStorageCoordinator.markTombstoned(did)
            if (wasCurrent || (_authState.value as? AuthState.Authenticated)?.did == did ||
                inFlightDid == did || (_authState.value == AuthState.Loading && inFlightDid == null)
            ) {
                stateGeneration.incrementAndGet()
                inFlightOwner = 0L
                inFlightDid = null
                sessionManager.clearSession()
                resetGatewayClient()
                _authState.value = AuthState.Unauthenticated
                cancelMLSWork()
            }
        }
        if (wasCurrent) gatewaySessionStore.setCurrentDid(null)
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
            try {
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
                            val revision = MLSStorageCoordinator.currentRevision(did)
                            val current = synchronized(stateLock) {
                                matchesTarget(generation, did, revision, authService.getActiveDid())
                            }
                            if (!current) return@withContext
                            initializeMLSCore(did, revision)
                            publishAuthenticated(generation, did, revision, authService.getActiveDid())
                            return@withContext
                        }
                    }
                }

                publishUnauthenticated(generation)
                Log.i(TAG, "No active session found")
                return@withContext
            } finally {
                clearInFlightIfOwned(generation)
            }
        }

        synchronized(stateLock) {
            if (inFlightOwner == generation) {
                inFlightDid = currentDid
            }
        }
        val revision = MLSStorageCoordinator.currentRevision(currentDid)
        Log.i(TAG, "Restoring gateway session for user: $currentDid")

        try {
            // Migrate legacy SessionManager session into the strategy store if
            // the strategy doesn't have it yet (first launch after the upgrade).
            selectionMutex.withLock {
                if (generation != stateGeneration.get() || MLSStorageCoordinator.currentRevision(currentDid) != revision) {
                    return@withContext
                }
                if (gatewaySessionStore.getSession(currentDid) == null) {
                    val legacy = sessionManager.getGatewaySession()
                    if (legacy != null && legacy.did == currentDid) {
                        gatewaySessionStore.saveSession(currentDid, legacy.gatewaySessionId)
                        gatewaySessionStore.setCurrentDid(currentDid)
                        Log.i(TAG, "Migrated legacy gateway session for $currentDid into encrypted store")
                    }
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
                revision = revision,
                selectedDid = gatewaySessionStore.getCurrentDid(),
                sessionId = sessionId,
                handle = sessionManager.getGatewaySession()?.handle
            )
            if (!committed) return@withContext

            configureDefaultServiceDIDs()

            if (generation != stateGeneration.get()) return@withContext
            initializeMLSCore(currentDid, revision)

            val published = publishAuthenticated(generation, currentDid, revision, gatewaySessionStore.getCurrentDid())
            if (!published) return@withContext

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
                val revision = MLSStorageCoordinator.currentRevision(did)
                selectionMutex.withLock {
                    val committed = commitOAuthSession(
                        generation = generation,
                        did = did,
                        revision = revision,
                        selectedDid = authService.getActiveDid() ?: gatewaySessionStore.getCurrentDid(),
                        handle = handle
                    )
                    if (!committed) return@withContext

                    accountManager.setCurrent(did)
                    accountManager.refresh()
                }
                configureDefaultServiceDIDs()

                if (generation != stateGeneration.get()) return@withContext
                initializeMLSCore(did, revision)

                val published = publishAuthenticated(generation, did, revision, authService.getActiveDid() ?: gatewaySessionStore.getCurrentDid())
                if (!published) return@withContext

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
            val revision = MLSStorageCoordinator.currentRevision(result.did)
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
            selectionMutex.withLock {
                val committed = commitGatewaySession(
                    generation = generation,
                    did = result.did,
                    revision = revision,
                    selectedDid = gatewaySessionStore.getCurrentDid(),
                    sessionId = sessionId,
                    handle = result.handle
                )
                if (!committed) return@withContext

                accountManager.setCurrent(result.did)
                accountManager.refresh()
            }
            configureDefaultServiceDIDs()

            if (generation != stateGeneration.get()) return@withContext
            initializeMLSCore(result.did, revision)

            val published = publishAuthenticated(generation, result.did, revision, gatewaySessionStore.getCurrentDid())
            if (!published) return@withContext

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
        selectionMutex.withLock {
            val did = signOutLocally(gatewaySessionStore.getCurrentDid())
            atProtoClient.authService?.let { authService ->
                runCatching { authService.logout() }
                    .onFailure { Log.w(TAG, "OAuth logout failed: ${it.message}") }
            }
            logoutGateway(did)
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

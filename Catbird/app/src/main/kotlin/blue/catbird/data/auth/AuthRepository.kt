package blue.catbird.data.auth

import android.content.Context
import android.net.Uri
import android.util.Log
import blue.catbird.BuildConfig
import blue.catbird.services.mls.MLSAPIClient
import blue.catbird.services.mls.MLSClient
import blue.catbird.services.mls.MLSCoreManager
import blue.catbird.services.mls.MLSRecoveryManager
import blue.catbird.workers.MLSPushTokenSyncWorker
import com.atproto.auth.OAuthConfig
import com.atproto.auth.oauth.SessionState
import com.atproto.auth.token.TokenRefreshResult
import com.atproto.client.AuthMode
import com.atproto.client.ATProtoClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
private data class GatewaySessionLookupPayload(
    val did: String,
    val handle: String? = null,
    val active: Boolean? = null
)

private class GatewaySessionLookupFailed(
    val statusCode: Int
) : IllegalStateException("Gateway session lookup failed (status=$statusCode)")

/**
 * Repository for handling Authentication and initializing the MLS Core stack.
 *
 * Supports both gateway-based authentication (current production flow) and
 * full OAuth 2.0 with PKCE via Petrel's [com.atproto.auth.oauth.AuthenticationService].
 */
class AuthRepository(
    private val context: Context,
    private val atProtoClient: ATProtoClient,
    private val mlsApiClient: MLSAPIClient,
    private val mlsClient: MLSClient,
    private val recoveryManager: MLSRecoveryManager,
    private val sessionManager: SessionManager,
    private val databaseProvider: blue.catbird.di.DatabaseProvider
) {
    companion object {
        private const val TAG = "AuthRepository"
        private const val GATEWAY_LOOKUP_TIMEOUT_MS = 5_000L
        private const val BSKY_APPVIEW_DID = "did:web:api.bsky.app#bsky_appview"
        private const val BSKY_CHAT_DID = "did:web:api.bsky.chat#bsky_chat"
    }

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val authState: StateFlow<AuthState> = _authState

    private fun resetGatewayClient() {
        atProtoClient.clearGatewaySession()
        atProtoClient.setAuthMode(AuthMode.Gateway)
    }

    private fun configureDefaultServiceDIDs() {
        atProtoClient.setServiceDID(BSKY_APPVIEW_DID, "app.bsky")
        atProtoClient.setServiceDID(BSKY_CHAT_DID, "chat.bsky")
    }

    private suspend fun initializeMLSCore(userDid: String) {
        MLSCoreManager.initialize(
            context = context,
            atProtoClient = atProtoClient,
            mlsApiClient = mlsApiClient,
            userDID = userDid,
            databaseProvider = databaseProvider,
            authRepository = this@AuthRepository,
            recoveryManager = recoveryManager
        )
    }

    private fun schedulePushTokenSync() {
        MLSPushTokenSyncWorker.enqueueSync(context)
    }

    private suspend fun lookupGatewaySession(storedSession: GatewaySessionData): com.atproto.client.GatewaySessionInfo {
        val response = atProtoClient.networkService.performRequest<GatewaySessionLookupPayload>(
            method = "GET",
            endpoint = "/auth/session",
            headers = mapOf("Authorization" to "Bearer ${storedSession.gatewaySessionId}")
        )

        val payload = response.data ?: throw GatewaySessionLookupFailed(response.responseCode)

        return atProtoClient.restoreGatewaySession(
            sessionId = storedSession.gatewaySessionId,
            did = payload.did,
            handle = payload.handle ?: storedSession.handle,
            active = payload.active
        )
    }

    private fun shouldDiscardStoredSession(statusCode: Int): Boolean {
        return statusCode == 401 || statusCode == 403 || statusCode == 404
    }

    private fun restoreStoredGatewaySession(
        storedSession: GatewaySessionData
    ): com.atproto.client.GatewaySessionInfo {
        return atProtoClient.restoreGatewaySession(
            sessionId = storedSession.gatewaySessionId,
            did = storedSession.did,
            handle = storedSession.handle
        )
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

        val gatewaySession = sessionManager.getGatewaySession()
        if (gatewaySession == null) {
            if (sessionManager.hasLegacyTokenSession()) {
                Log.w(TAG, "Clearing legacy token session; Android now restores through the gateway session only")
                sessionManager.clearSession()
            }

            // Try OAuth session restoration if configured
            val authService = atProtoClient.authService
            if (authService != null) {
                Log.i(TAG, "No gateway session; attempting OAuth session restore")
                val restored = authService.restoreSession()
                if (restored) {
                    val did = authService.getActiveDid()!!
                    configureDefaultServiceDIDs()
                    initializeMLSCore(did)
                    _authState.value = AuthState.Authenticated(did)
                    schedulePushTokenSync()
                    return@withContext
                }
            }

            resetGatewayClient()
            Log.i(TAG, "No active session found")
            _authState.value = AuthState.Unauthenticated
            return@withContext
        }

        Log.i(TAG, "Restoring gateway session for user: ${gatewaySession.did}")

        try {
            val restoredSession = try {
                withTimeoutOrNull(GATEWAY_LOOKUP_TIMEOUT_MS) {
                    lookupGatewaySession(gatewaySession)
                } ?: run {
                    Log.w(
                        TAG,
                        "Gateway session lookup timed out after ${GATEWAY_LOOKUP_TIMEOUT_MS}ms; " +
                            "restoring cached gateway session for ${gatewaySession.did}"
                    )
                    restoreStoredGatewaySession(gatewaySession)
                }
            } catch (e: GatewaySessionLookupFailed) {
                if (shouldDiscardStoredSession(e.statusCode)) {
                    throw e
                }

                Log.w(
                    TAG,
                    "Gateway session lookup unavailable (status=${e.statusCode}); " +
                        "restoring cached gateway session for ${gatewaySession.did}",
                    e
                )
                restoreStoredGatewaySession(gatewaySession)
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "Gateway session lookup unavailable; restoring cached gateway session " +
                        "for ${gatewaySession.did}",
                    e
                )
                restoreStoredGatewaySession(gatewaySession)
            }
            sessionManager.saveGatewaySession(
                did = restoredSession.did,
                gatewaySessionId = restoredSession.sessionId,
                handle = restoredSession.handle ?: gatewaySession.handle
            )
            configureDefaultServiceDIDs()
            initializeMLSCore(restoredSession.did)
            _authState.value = AuthState.Authenticated(restoredSession.did)
            schedulePushTokenSync()
            Log.i(TAG, "Gateway session restored for ${restoredSession.did}")
        } catch (e: GatewaySessionLookupFailed) {
            Log.e(TAG, "Failed to restore gateway session: ${e.message}", e)
            if (shouldDiscardStoredSession(e.statusCode)) {
                sessionManager.clearSession()
                _authState.value = AuthState.Unauthenticated
            } else {
                _authState.value = AuthState.AuthenticationFailed("Session restore failed")
            }
            resetGatewayClient()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore gateway session: ${e.message}", e)
            resetGatewayClient()
            _authState.value = AuthState.AuthenticationFailed("Session restore failed")
        }
    }

    suspend fun beginGatewayLogin(identifier: String? = null): String = withContext(Dispatchers.IO) {
        _authState.value = AuthState.Unauthenticated // Reset so re-login works after cancel
        resetGatewayClient()
        val authUrl = Uri.parse(atProtoClient.createGatewayLoginUrl(identifier))
            .buildUpon()
            .appendQueryParameter("redirect_to", BuildConfig.CATBIRD_OAUTH_CALLBACK_URL)
            .appendQueryParameter("client", BuildConfig.CATBIRD_OAUTH_CLIENT_ID)
            .build()
            .toString()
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
                sessionManager.saveOAuthSession(did = did, handle = handle)
                configureDefaultServiceDIDs()
                initializeMLSCore(did)
                _authState.value = AuthState.Authenticated(did)
                schedulePushTokenSync()
                Log.i(TAG, "OAuth login successful for $did")
                return@withContext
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
            val session = atProtoClient.handleGatewayCallback(callbackUrl)
            sessionManager.saveGatewaySession(
                did = session.did,
                gatewaySessionId = session.sessionId,
                handle = session.handle
            )

            configureDefaultServiceDIDs()
            initializeMLSCore(session.did)
            _authState.value = AuthState.Authenticated(session.did)
            schedulePushTokenSync()
            Log.i(TAG, "Gateway login successful for ${session.did}")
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
        val gatewaySession = sessionManager.getGatewaySession()
        val didForLogout = currentDid ?: gatewaySession?.did
        Log.i(TAG, "Logging out user: $didForLogout")

        try {
            // Logout from OAuth service if configured
            atProtoClient.authService?.let { authService ->
                runCatching { authService.logout() }
                    .onFailure { Log.w(TAG, "OAuth logout failed: ${it.message}") }
            }

            gatewaySession?.let { activeSession ->
                if (atProtoClient.currentGatewaySessionId() != activeSession.gatewaySessionId ||
                    atProtoClient.getDid() != activeSession.did
                ) {
                    atProtoClient.restoreGatewaySession(
                        sessionId = activeSession.gatewaySessionId,
                        did = activeSession.did,
                        handle = activeSession.handle
                    )
                }

                didForLogout?.let { userDid ->
                    runCatching {
                        mlsClient.configure(mlsApiClient, atProtoClient)
                        mlsClient.removePushToken(userDid)
                    }.onFailure { error ->
                        Log.w(TAG, "Failed to unregister MLS push token during logout: ${error.message}")
                    }
                }

                runCatching { atProtoClient.gatewayLogout() }
                    .onFailure { error ->
                        Log.w(TAG, "Gateway logout request failed: ${error.message}")
                    }
            }

            // Clear MLS Data
            didForLogout?.let {
                MLSCoreManager.clearAllData(it)
                databaseProvider.clearDatabase(it)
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

sealed class AuthState {
    object Unauthenticated : AuthState()
    object Loading : AuthState()
    data class Authenticated(val did: String) : AuthState()
    data class OAuthLoginRequired(val authUrl: String) : AuthState()
    data class AuthenticationFailed(val error: String) : AuthState()
}

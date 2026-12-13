package blue.catbird.services.notifications

import android.content.Context
import androidx.core.content.edit
import blue.catbird.BuildConfig
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.sendAs
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.AppBskyNotificationRegisterPushInput
import blue.catbird.petrel.generated.AppBskyNotificationUnregisterPushInput
import blue.catbird.petrel.generated.registerPush
import blue.catbird.petrel.generated.unregisterPush
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Registers and unregisters this device's push token with Nest (for gateway accounts)
 * or Bluesky AppView (for direct-OAuth accounts).
 *
 * Both calls name the account and are sent as that account ([sendAs]), whichever account the
 * shared client happens to be authorised as. `networkService.setServiceDID` access for the
 * push registration/unregistration endpoints is serialized under [serviceDidMutex] so
 * concurrent multi-account gateway vs. direct-OAuth calls never race on `atproto-proxy`.
 */
@Singleton
class BskyPushRegistrar
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val atProtoClient: ATProtoClient,
        private val gatewaySessionStore: AndroidGatewaySessionStore,
    ) {
        companion object {
            const val APPVIEW_DID = "did:web:api.bsky.app"
            const val NOTIF_PROXY = "did:web:api.bsky.app#bsky_notif"
            const val APP_ID = "blue.catbird"
            private const val REGISTER_PUSH_NSID = "app.bsky.notification.registerPush"
            private const val UNREGISTER_PUSH_NSID = "app.bsky.notification.unregisterPush"
            private const val PREFS_NAME = "bsky_push_registration"
            private const val KEY_LAST_TOKEN_PREFIX = "last_token_"
            private val serviceDidMutex = Mutex()

            fun gatewayServiceDid(gatewayUrl: String = BuildConfig.CATBIRD_GATEWAY_URL): String {
                val host =
                    runCatching { URI(gatewayUrl).host?.takeIf { it.isNotBlank() } }.getOrNull()
                        ?: "api.catbird.blue"
                return "did:web:$host"
            }
        }

        private val prefs by lazy {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        private fun isGatewayAccount(did: String): Boolean = !gatewaySessionStore.peekSession(did).isNullOrBlank()

        private fun cacheKey(
            serviceDid: String,
            did: String,
        ): String = "$KEY_LAST_TOKEN_PREFIX${serviceDid}_$did"

        private fun legacyCacheKey(did: String): String = "$KEY_LAST_TOKEN_PREFIX$did"

        /**
         * Runs [send] with its requests going out as [did].
         */
        private suspend fun <R> sendAs(
            did: String,
            send: suspend () -> R,
        ): R = atProtoClient.sendAs(did, send)

        /**
         * Registers [token] for [did].
         *
         * Gateway accounts register with Nest (`did:web:<gateway-host>`) and perform a one-time
         * best-effort unregistration of any legacy AppView (`did:web:api.bsky.app`) token so
         * upgraded devices do not receive duplicate pushes.
         */
        suspend fun register(
            token: String,
            did: String,
        ): Result<Unit> {
            val isGateway = isGatewayAccount(did)
            val targetServiceDid = if (isGateway) gatewayServiceDid() else APPVIEW_DID
            val targetCacheKey = cacheKey(targetServiceDid, did)
            val legacyKey = legacyCacheKey(did)
            val legacyToken = if (isGateway) prefs.getString(legacyKey, null)?.takeIf { it.isNotBlank() } else null
            val lastRegisteredToken = prefs.getString(targetCacheKey, null)

            if (lastRegisteredToken == token && legacyToken == null) {
                Timber.d("Skipping Bsky push registration: token already registered for $did ($targetServiceDid)")
                return Result.success(Unit)
            }

            return runCatching {
                if (lastRegisteredToken != token) {
                    serviceDidMutex.withLock {
                        sendAs(did) {
                            val targetProxyDid = if (isGateway) targetServiceDid else NOTIF_PROXY
                            atProtoClient.networkService.setServiceDID(targetProxyDid, REGISTER_PUSH_NSID)

                            val input =
                                AppBskyNotificationRegisterPushInput(
                                    serviceDid = DID.parse(targetServiceDid),
                                    token = token,
                                    platform = "android",
                                    appId = APP_ID,
                                    ageRestricted = false,
                                )

                            val response =
                                atProtoClient.app.bsky.notification
                                    .registerPush(input)
                            if (response.responseCode !in 200..299) {
                                throw IllegalStateException(
                                    "Failed to register push token (HTTP ${response.responseCode})",
                                )
                            }
                        }
                    }

                    prefs.edit { putString(targetCacheKey, token) }
                    Timber.i("Successfully registered push token for $did via $targetServiceDid")
                }

                if (legacyToken != null) {
                    unregisterLegacyAppViewTokenBestEffort(
                        did = did,
                        legacyToken = legacyToken,
                        legacyKey = legacyKey,
                        nestServiceDid = targetServiceDid,
                    )
                }
            }.onFailure {
                Timber.w(it, "Failed to register push token for $did")
            }
        }

        private suspend fun unregisterLegacyAppViewTokenBestEffort(
            did: String,
            legacyToken: String,
            legacyKey: String,
            nestServiceDid: String,
        ) {
            val shouldClearLegacy =
                runCatching {
                    serviceDidMutex.withLock {
                        sendAs(did) {
                            atProtoClient.networkService.setServiceDID(NOTIF_PROXY, UNREGISTER_PUSH_NSID)
                            try {
                                val input =
                                    AppBskyNotificationUnregisterPushInput(
                                        serviceDid = DID.parse(APPVIEW_DID),
                                        token = legacyToken,
                                        platform = "android",
                                        appId = APP_ID,
                                    )
                                val response =
                                    atProtoClient.app.bsky.notification
                                        .unregisterPush(input)
                                val code = response.responseCode
                                when {
                                    code in 200..299 -> true
                                    code in 400..499 && code != 408 && code != 429 -> true
                                    else -> {
                                        Timber.w(
                                            "Legacy AppView unregisterPush returned HTTP $code for $did; will retry",
                                        )
                                        false
                                    }
                                }
                            } finally {
                                atProtoClient.networkService.setServiceDID(nestServiceDid, UNREGISTER_PUSH_NSID)
                            }
                        }
                    }
                }.onFailure {
                    Timber.w(it, "Best-effort legacy AppView unregisterPush failed for $did; will retry")
                }.getOrDefault(false)

            if (shouldClearLegacy) {
                prefs.edit { remove(legacyKey) }
                Timber.i("Cleared legacy AppView push registration cache for $did")
            }
        }

        /** Unregisters [token] for [did]. */
        suspend fun unregister(
            token: String,
            did: String,
        ): Result<Unit> =
            runCatching {
                val isGateway = isGatewayAccount(did)
                val targetServiceDid = if (isGateway) gatewayServiceDid() else APPVIEW_DID
                val targetProxyDid = if (isGateway) targetServiceDid else NOTIF_PROXY

                serviceDidMutex.withLock {
                    sendAs(did) {
                        atProtoClient.networkService.setServiceDID(targetProxyDid, UNREGISTER_PUSH_NSID)

                        val input =
                            AppBskyNotificationUnregisterPushInput(
                                serviceDid = DID.parse(targetServiceDid),
                                token = token,
                                platform = "android",
                                appId = APP_ID,
                            )

                        val response =
                            atProtoClient.app.bsky.notification
                                .unregisterPush(input)
                        if (response.responseCode !in 200..299) {
                            throw IllegalStateException(
                                "Failed to unregister push token (HTTP ${response.responseCode})",
                            )
                        }
                    }
                }

                if (isGateway) {
                    val legacyKey = legacyCacheKey(did)
                    val legacyToken = prefs.getString(legacyKey, null)?.takeIf { it.isNotBlank() }
                    if (legacyToken != null) {
                        unregisterLegacyAppViewTokenBestEffort(
                            did = did,
                            legacyToken = legacyToken,
                            legacyKey = legacyKey,
                            nestServiceDid = targetServiceDid,
                        )
                    }
                }

                prefs.edit {
                    remove(cacheKey(targetServiceDid, did))
                    remove(legacyCacheKey(did))
                }
                Timber.i("Successfully unregistered push token for $did ($targetServiceDid)")
            }.onFailure {
                Timber.w(it, "Failed to unregister push token for $did")
            }
    }

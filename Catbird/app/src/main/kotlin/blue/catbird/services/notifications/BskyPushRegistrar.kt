package blue.catbird.services.notifications

import android.content.Context
import androidx.core.content.edit
import blue.catbird.data.auth.sendAs
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.AppBskyNotificationRegisterPushInput
import blue.catbird.petrel.generated.AppBskyNotificationUnregisterPushInput
import blue.catbird.petrel.generated.registerPush
import blue.catbird.petrel.generated.unregisterPush
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Registers and unregisters this device's push token with Bluesky for one account.
 *
 * Both calls name the account and are sent as that account ([sendAs]), whichever account the
 * shared client happens to be authorised as. The app keeps several accounts signed in at the
 * gateway and one client, so "whoever the client is right now" is not a safe choice of account
 * for a request that changes where an account's notifications go.
 */
@Singleton
class BskyPushRegistrar
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val atProtoClient: ATProtoClient,
    ) {
        companion object {
            const val APPVIEW_DID = "did:web:api.bsky.app"
            const val NOTIF_PROXY = "did:web:api.bsky.app#bsky_notif"
            const val APP_ID = "blue.catbird"
            private const val PREFS_NAME = "bsky_push_registration"
            private const val KEY_LAST_TOKEN_PREFIX = "last_token_"
        }

        private val prefs by lazy {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        /**
         * Runs [send] with its requests going out as [did].
         *
         * A gateway account is sent with its own stored session. An account with no gateway session
         * (one signed in through direct OAuth) can only be reached through the shared client, and
         * only while that client is authorised as this very account; otherwise nothing is sent.
         */
        private suspend fun sendAs(
            did: String,
            send: suspend () -> Unit,
        ) = atProtoClient.sendAs(did, send)

        /** Registers [token] for [did]. A token already registered for [did] is not sent again. */
        suspend fun register(
            token: String,
            did: String,
        ): Result<Unit> {
            val lastRegisteredToken = prefs.getString("$KEY_LAST_TOKEN_PREFIX$did", null)
            if (lastRegisteredToken == token) {
                Timber.d("Skipping Bsky push registration: token already registered for $did")
                return Result.success(Unit)
            }

            return runCatching {
                sendAs(did) {
                    atProtoClient.networkService.setServiceDID(
                        NOTIF_PROXY,
                        "app.bsky.notification.registerPush",
                    )

                    val input =
                        AppBskyNotificationRegisterPushInput(
                            serviceDid = DID.parse(APPVIEW_DID),
                            token = token,
                            platform = "android",
                            appId = APP_ID,
                            ageRestricted = false,
                        )

                    val response =
                        atProtoClient.app.bsky.notification
                            .registerPush(input)
                    if (response.responseCode !in 200..299) {
                        throw IllegalStateException("Failed to register push token (HTTP ${response.responseCode})")
                    }
                }

                prefs.edit { putString("$KEY_LAST_TOKEN_PREFIX$did", token) }
                Timber.i("Successfully registered Bsky push token for $did")
            }.onFailure {
                Timber.w(it, "Failed to register Bsky push token")
            }
        }

        /** Unregisters [token] for [did]. */
        suspend fun unregister(
            token: String,
            did: String,
        ): Result<Unit> =
            runCatching {
                sendAs(did) {
                    atProtoClient.networkService.setServiceDID(
                        NOTIF_PROXY,
                        "app.bsky.notification.unregisterPush",
                    )

                    val input =
                        AppBskyNotificationUnregisterPushInput(
                            serviceDid = DID.parse(APPVIEW_DID),
                            token = token,
                            platform = "android",
                            appId = APP_ID,
                        )

                    val response =
                        atProtoClient.app.bsky.notification
                            .unregisterPush(input)
                    if (response.responseCode !in 200..299) {
                        throw IllegalStateException("Failed to unregister push token (HTTP ${response.responseCode})")
                    }
                }

                prefs.edit { remove("$KEY_LAST_TOKEN_PREFIX$did") }
                Timber.i("Successfully unregistered Bsky push token for $did")
            }.onFailure {
                Timber.w(it, "Failed to unregister Bsky push token for $did")
            }
    }

package blue.catbird.services.notifications

import android.content.Context
import blue.catbird.data.auth.AccountManager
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

@Singleton
class BskyPushRegistrar @Inject constructor(
    @ApplicationContext private val context: Context,
    private val atProtoClient: ATProtoClient,
    private val accountManager: AccountManager,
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

    suspend fun register(token: String): Result<Unit> {
        val currentDid = accountManager.currentDid.value
        if (currentDid == null) {
            Timber.d("Skipping Bsky push registration: no current DID")
            return Result.success(Unit)
        }

        val lastRegisteredToken = prefs.getString("$KEY_LAST_TOKEN_PREFIX$currentDid", null)
        if (lastRegisteredToken == token) {
            Timber.d("Skipping Bsky push registration: token already registered for $currentDid")
            return Result.success(Unit)
        }

        return runCatching {
            atProtoClient.networkService.setServiceDID(
                NOTIF_PROXY,
                "app.bsky.notification.registerPush",
            )

            val input = AppBskyNotificationRegisterPushInput(
                serviceDid = DID.parse(APPVIEW_DID),
                token = token,
                platform = "android",
                appId = APP_ID,
                ageRestricted = false,
            )

            val response = atProtoClient.app.bsky.notification.registerPush(input)
            if (response.responseCode !in 200..299) {
                throw IllegalStateException("Failed to register push token (HTTP ${response.responseCode})")
            }

            prefs.edit().putString("$KEY_LAST_TOKEN_PREFIX$currentDid", token).apply()
            Timber.i("Successfully registered Bsky push token for $currentDid")
        }.onFailure {
            Timber.w(it, "Failed to register Bsky push token")
        }
    }

    suspend fun unregister(token: String, did: String): Result<Unit> = runCatching {
        atProtoClient.networkService.setServiceDID(
            NOTIF_PROXY,
            "app.bsky.notification.unregisterPush",
        )

        val input = AppBskyNotificationUnregisterPushInput(
            serviceDid = DID.parse(APPVIEW_DID),
            token = token,
            platform = "android",
            appId = APP_ID,
        )

        val response = atProtoClient.app.bsky.notification.unregisterPush(input)
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("Failed to unregister push token (HTTP ${response.responseCode})")
        }

        prefs.edit().remove("$KEY_LAST_TOKEN_PREFIX$did").apply()
        Timber.i("Successfully unregistered Bsky push token for $did")
    }.onFailure {
        Timber.w(it, "Failed to unregister Bsky push token for $did")
    }
}

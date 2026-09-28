package blue.catbird.data.account

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyNotificationDeclaration
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.putRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationDeclarationRepository @Inject constructor(
    private val client: ATProtoClient,
) {
    companion object {
        private const val COLLECTION = "app.bsky.notification.declaration"
        private const val RKEY = "self"
        const val DEFAULT_SUBSCRIPTIONS = "followers"
    }

    suspend fun get(did: String): AccountResult<String> = try {
        val response = client.com.atproto.repo.getRecord(
            ComAtprotoRepoGetRecordParameters(
                repo = ATIdentifier.parse(did),
                collection = NSID.parse(COLLECTION),
                rkey = RKEY,
            )
        )
        val data = response.data
        if (data != null) {
            val allowSubscriptions = data.value.jsonObject["allowSubscriptions"]?.jsonPrimitive?.contentOrNull
                ?: DEFAULT_SUBSCRIPTIONS
            AccountResult.Success(allowSubscriptions)
        } else if (response.responseCode == 400 || response.responseCode == 404) {
            AccountResult.Success(DEFAULT_SUBSCRIPTIONS)
        } else {
            AccountResult.Failure(AccountError.UNKNOWN, response.errorBody)
        }
    } catch (e: Exception) {
        Timber.w(e, "Failed to get notification declaration, defaulting to followers")
        AccountResult.Success(DEFAULT_SUBSCRIPTIONS)
    }

    suspend fun set(did: String, allowSubscriptions: String): AccountResult<Unit> = try {
        val declaration = AppBskyNotificationDeclaration(
            allowSubscriptions = allowSubscriptions
        )
        val recordJson = Json.encodeToJsonElement(declaration)
        val response = client.com.atproto.repo.putRecord(
            ComAtprotoRepoPutRecordInput(
                repo = ATIdentifier.parse(did),
                collection = NSID.parse(COLLECTION),
                rkey = RKEY,
                record = recordJson,
            )
        )
        if (response.responseCode in 200..299) {
            AccountResult.Success(Unit)
        } else {
            AccountResult.Failure(AccountError.UNKNOWN, response.errorBody)
        }
    } catch (e: Exception) {
        Timber.e(e, "Failed to put notification declaration")
        AccountResult.Failure(AccountError.UNKNOWN, e.message)
    }
}

package blue.catbird.data.repository

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.mapper.toProfileView
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileSummary
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyNotificationDefsActivitySubscription
import blue.catbird.petrel.generated.AppBskyNotificationListActivitySubscriptionsParameters
import blue.catbird.petrel.generated.AppBskyNotificationPutActivitySubscriptionInput
import blue.catbird.petrel.generated.ComAtprotoRepoGetRecordParameters
import blue.catbird.petrel.generated.ComAtprotoRepoPutRecordInput
import blue.catbird.petrel.generated.getRecord
import blue.catbird.petrel.generated.listActivitySubscriptions
import blue.catbird.petrel.generated.putActivitySubscription
import blue.catbird.petrel.generated.putRecord
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class AllowSubscriptions(val wire: String) {
    FOLLOWERS("followers"),
    MUTUALS("mutuals"),
    NONE("none");

    companion object {
        fun fromWire(value: String?): AllowSubscriptions =
            entries.firstOrNull { it.wire == value } ?: FOLLOWERS
    }
}

interface ActivitySubscriptionRepository {
    suspend fun setSubscription(subjectDid: String, sub: ActivitySubscription): Result<ActivitySubscription>
    suspend fun listSubscriptions(cursor: String? = null, limit: Int = 30): Result<Pair<List<ProfileSummary>, String?>>
    suspend fun getDeclaration(): Result<AllowSubscriptions>
    suspend fun setDeclaration(value: AllowSubscriptions): Result<Unit>
}

@Singleton
class ActivitySubscriptionRepositoryImpl @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val accountManager: AccountManager,
) : ActivitySubscriptionRepository {

    override suspend fun setSubscription(
        subjectDid: String,
        sub: ActivitySubscription,
    ): Result<ActivitySubscription> = runCatching {
        val input = AppBskyNotificationPutActivitySubscriptionInput(
            subject = DID.parse(subjectDid),
            activitySubscription = AppBskyNotificationDefsActivitySubscription(
                post = sub.post,
                reply = sub.reply,
            ),
        )
        val response = atProtoClient.app.bsky.notification.putActivitySubscription(input)
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("Failed to put activity subscription (HTTP ${response.responseCode})")
        }
        val returned = response.data?.activitySubscription
        if (returned != null) {
            ActivitySubscription(post = returned.post, reply = returned.reply)
        } else {
            sub
        }
    }.onFailure { Timber.e(it, "Failed to set activity subscription for $subjectDid") }

    override suspend fun listSubscriptions(
        cursor: String?,
        limit: Int,
    ): Result<Pair<List<ProfileSummary>, String?>> = runCatching {
        val params = AppBskyNotificationListActivitySubscriptionsParameters(
            cursor = cursor,
            limit = limit.coerceIn(1, 100),
        )
        val response = atProtoClient.app.bsky.notification.listActivitySubscriptions(params)
        val data = response.data
            ?: throw IllegalStateException("Failed to list activity subscriptions (HTTP ${response.responseCode})")

        val profiles = data.subscriptions.map { it.toProfileView() }
        profiles to data.cursor
    }.onFailure { Timber.e(it, "Failed to list activity subscriptions") }

    override suspend fun getDeclaration(): Result<AllowSubscriptions> = runCatching {
        val currentDid = accountManager.currentDid.value
            ?: throw IllegalStateException("No authenticated session for declaration")

        val params = ComAtprotoRepoGetRecordParameters(
            repo = ATIdentifier.parse(currentDid),
            collection = NSID.parse("app.bsky.notification.declaration"),
            rkey = "self",
        )
        val response = atProtoClient.com.atproto.repo.getRecord(params)
        if (response.responseCode !in 200..299 || response.data == null) {
            // Missing record => default to followers
            return@runCatching AllowSubscriptions.FOLLOWERS
        }

        val jsonVal = response.data?.value as? JsonObject
        val wireVal = jsonVal?.get("allowSubscriptions")?.jsonPrimitive?.contentOrNull
        AllowSubscriptions.fromWire(wireVal)
    }.recover {
        // Record not found or other read errors default to FOLLOWERS per spec
        AllowSubscriptions.FOLLOWERS
    }

    override suspend fun setDeclaration(value: AllowSubscriptions): Result<Unit> = runCatching {
        val currentDid = accountManager.currentDid.value
            ?: throw IllegalStateException("No authenticated session for declaration")

        val jsonRecord = JsonObject(
            mapOf(
                "\$type" to JsonPrimitive("app.bsky.notification.declaration"),
                "allowSubscriptions" to JsonPrimitive(value.wire),
            )
        )

        val input = ComAtprotoRepoPutRecordInput(
            repo = ATIdentifier.parse(currentDid),
            collection = NSID.parse("app.bsky.notification.declaration"),
            rkey = "self",
            record = jsonRecord,
        )

        val response = atProtoClient.com.atproto.repo.putRecord(input)
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("Failed to put declaration record (HTTP ${response.responseCode})")
        }
    }.onFailure { Timber.e(it, "Failed to set notification declaration") }
}

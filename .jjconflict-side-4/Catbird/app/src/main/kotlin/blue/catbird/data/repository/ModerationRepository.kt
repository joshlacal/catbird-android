package blue.catbird.data.repository

import blue.catbird.domain.model.ModerationProfile
import blue.catbird.domain.model.ProfilePage
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.client.ATProtoClient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

interface ModerationRepository {
    suspend fun createReport(
        reasonType: String,
        subject: ReportSubject,
        reason: String?
    ): Result<Unit>

    suspend fun getMutedAccounts(cursor: String? = null): Result<ProfilePage>
    suspend fun getBlockedAccounts(cursor: String? = null): Result<ProfilePage>
    suspend fun muteActor(did: String): Result<Unit>
    suspend fun unmuteActor(did: String): Result<Unit>
}

@Singleton
class ModerationRepositoryImpl @Inject constructor(
    private val atProtoClient: ATProtoClient
) : ModerationRepository {

    companion object {
        private const val TAG = "ModerationRepository"
    }

    override suspend fun createReport(
        reasonType: String,
        subject: ReportSubject,
        reason: String?
    ): Result<Unit> = runCatching {
        val subjectJson = when (subject) {
            is ReportSubject.Post -> buildJsonObject {
                put("\$type", "com.atproto.repo.strongRef")
                put("uri", subject.uri)
                put("cid", subject.cid)
            }
            is ReportSubject.Account -> buildJsonObject {
                put("\$type", "com.atproto.admin.defs#repoRef")
                put("did", subject.did)
            }
        }

        val body = buildJsonObject {
            put("reasonType", reasonType)
            reason?.let { put("reason", it) }
            put("subject", subjectJson)
        }

        atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "com.atproto.moderation.createReport",
            body = body,
            headers = mapOf("Content-Type" to "application/json")
        )
        Timber.d("Report submitted: reasonType=$reasonType")
    }.onFailure { e ->
        Timber.e(e, "Failed to create report")
    }

    override suspend fun getMutedAccounts(cursor: String?): Result<ProfilePage> = runCatching {
        val queryParams = mutableMapOf<String, String>("limit" to "50")
        cursor?.let { queryParams["cursor"] = it }

        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.graph.getMutes",
            queryParams = queryParams,
            headers = mapOf("Accept" to "application/json")
        )

        parseProfilePage(response.data ?: throw IllegalStateException("Empty mutes response"), "mutes")
    }.onFailure { e ->
        Timber.e(e, "Failed to fetch muted accounts")
    }

    override suspend fun getBlockedAccounts(cursor: String?): Result<ProfilePage> = runCatching {
        val queryParams = mutableMapOf<String, String>("limit" to "50")
        cursor?.let { queryParams["cursor"] = it }

        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.graph.getBlocks",
            queryParams = queryParams,
            headers = mapOf("Accept" to "application/json")
        )

        parseProfilePage(response.data ?: throw IllegalStateException("Empty blocks response"), "blocks")
    }.onFailure { e ->
        Timber.e(e, "Failed to fetch blocked accounts")
    }

    override suspend fun muteActor(did: String): Result<Unit> = runCatching {
        val body = buildJsonObject { put("actor", did) }

        atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "app.bsky.graph.muteActor",
            body = body,
            headers = mapOf("Content-Type" to "application/json")
        )
        Timber.d("Muted actor: $did")
    }.onFailure { e ->
        Timber.e(e, "Failed to mute actor: $did")
    }

    override suspend fun unmuteActor(did: String): Result<Unit> = runCatching {
        val body = buildJsonObject { put("actor", did) }

        atProtoClient.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "app.bsky.graph.unmuteActor",
            body = body,
            headers = mapOf("Content-Type" to "application/json")
        )
        Timber.d("Unmuted actor: $did")
    }.onFailure { e ->
        Timber.e(e, "Failed to unmute actor: $did")
    }

    private fun parseProfilePage(response: JsonElement, key: String): ProfilePage {
        val obj = response.jsonObject
        val cursor = obj["cursor"]?.jsonPrimitive?.content
        val profiles = obj[key]?.jsonArray?.map { element ->
            val profile = element.jsonObject
            ModerationProfile(
                did = profile["did"]?.jsonPrimitive?.content ?: "",
                handle = profile["handle"]?.jsonPrimitive?.content ?: "",
                displayName = profile["displayName"]?.jsonPrimitive?.content,
                avatarUrl = profile["avatar"]?.jsonPrimitive?.content
            )
        } ?: emptyList()

        return ProfilePage(profiles = profiles, cursor = cursor)
    }
}

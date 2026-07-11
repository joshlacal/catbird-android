package blue.catbird.services.interactions

import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles liking/unliking and reposting/unreposting actions via the AT Protocol.
 */
@Singleton
class PostInteractionService @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
    private val json: Json,
) {
    companion object {
        private const val COLLECTION_FEED_LIKE = "app.bsky.feed.like"
        private const val COLLECTION_FEED_REPOST = "app.bsky.feed.repost"
    }

    /**
     * Likes a post. Returns the URI of the created like record.
     */
    suspend fun like(postUri: String, postCid: String): Result<String> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val like = AppBskyFeedLike(
            subject = ComAtprotoRepoStrongRef(
                uri = ATProtocolURI(postUri),
                cid = CID(postCid)
            ),
            createdAt = ATProtocolDate(nowISO8601())
        )

        val recordJson = json.encodeToJsonElement(like)
        val recordWithType = addTypeField(recordJson, COLLECTION_FEED_LIKE)

        val response = atProtoClient.com.atproto.repo.createRecord(
            ComAtprotoRepoCreateRecordInput(
                repo = ATIdentifier.parse(session.did),
                collection = NSID.parse(COLLECTION_FEED_LIKE),
                record = recordWithType,
            )
        )

        val output = response.data
            ?: throw Exception("Failed to like post: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")

        output.uri.toString()
    }

    /**
     * Unlikes a post by deleting the like record.
     */
    suspend fun unlike(likeUri: String): Result<Unit> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val rkey = extractRkey(likeUri)

        val response = atProtoClient.com.atproto.repo.deleteRecord(
            ComAtprotoRepoDeleteRecordInput(
                repo = ATIdentifier.parse(session.did),
                collection = NSID.parse(COLLECTION_FEED_LIKE),
                rkey = rkey,
            )
        )

        if (response.responseCode !in 200..299) {
            throw Exception("Failed to unlike post: HTTP ${response.responseCode}")
        }
    }

    /**
     * Reposts a post. Returns the URI of the created repost record.
     */
    suspend fun repost(postUri: String, postCid: String): Result<String> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val repost = AppBskyFeedRepost(
            subject = ComAtprotoRepoStrongRef(
                uri = ATProtocolURI(postUri),
                cid = CID(postCid)
            ),
            createdAt = ATProtocolDate(nowISO8601())
        )

        val recordJson = json.encodeToJsonElement(repost)
        val recordWithType = addTypeField(recordJson, COLLECTION_FEED_REPOST)

        val response = atProtoClient.com.atproto.repo.createRecord(
            ComAtprotoRepoCreateRecordInput(
                repo = ATIdentifier.parse(session.did),
                collection = NSID.parse(COLLECTION_FEED_REPOST),
                record = recordWithType,
            )
        )

        val output = response.data
            ?: throw Exception("Failed to repost: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")

        output.uri.toString()
    }

    /**
     * Unreposts a post by deleting the repost record.
     */
    suspend fun unrepost(repostUri: String): Result<Unit> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val rkey = extractRkey(repostUri)

        val response = atProtoClient.com.atproto.repo.deleteRecord(
            ComAtprotoRepoDeleteRecordInput(
                repo = ATIdentifier.parse(session.did),
                collection = NSID.parse(COLLECTION_FEED_REPOST),
                rkey = rkey,
            )
        )

        if (response.responseCode !in 200..299) {
            throw Exception("Failed to unrepost: HTTP ${response.responseCode}")
        }
    }

    private fun addTypeField(element: JsonElement, type: String): JsonElement {
        if (element is JsonObject) {
            val mutable = element.toMutableMap()
            mutable["\$type"] = JsonPrimitive(type)
            return JsonObject(mutable)
        }
        return element
    }

    private fun extractRkey(atUri: String): String {
        return atUri.substringAfterLast("/")
    }

    private fun nowISO8601(): String {
        return DateTimeFormatter.ISO_INSTANT.format(Instant.now())
    }
}

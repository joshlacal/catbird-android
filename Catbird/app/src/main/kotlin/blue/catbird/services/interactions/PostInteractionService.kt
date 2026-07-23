package blue.catbird.services.interactions

import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import java.time.Instant
import java.time.format.DateTimeFormatter
import blue.catbird.services.posting.PostingService
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.ReplyRef
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles liking/unliking and reposting/unreposting actions via the AT Protocol.
 *
 * Record writes go through [AtprotoRecordClient] (raw XRPC with `repo` as a
 * plain string) instead of the generated typed endpoints, because the
 * petrel-kotlin `ATIdentifier` serializer emits the data-class `toString()`
 * ("DIDIdentifier(did=...)"), which the PDS rejects with HTTP 400
 * InvalidRequest at `$.repo`. See [AtprotoRecordClient] for details.
 */
@Singleton
class PostInteractionService @Inject constructor(
    private val recordClient: AtprotoRecordClient,
    private val sessionManager: SessionManager,
    private val json: Json,
    private val postingService: PostingService,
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

        val response = recordClient.createRecord(
            repo = session.did,
            collection = COLLECTION_FEED_LIKE,
            record = recordWithType,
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

        val response = recordClient.deleteRecord(
            repo = session.did,
            collection = COLLECTION_FEED_LIKE,
            rkey = extractRkey(likeUri),
        )

        if (response.responseCode !in 200..299) {
            throw Exception("Failed to unlike post: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")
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

        val response = recordClient.createRecord(
            repo = session.did,
            collection = COLLECTION_FEED_REPOST,
            record = recordWithType,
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

        val response = recordClient.deleteRecord(
            repo = session.did,
            collection = COLLECTION_FEED_REPOST,
            rkey = extractRkey(repostUri),
        )

        if (response.responseCode !in 200..299) {
            throw Exception("Failed to unrepost: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")
        }
    }

    /**
     * Creates a reply post record. Delegates the actual record generation,
     * facet detection, and repo write to [PostingService] to reuse its robust
     * validation pipeline.
     */
    suspend fun reply(
        parentUri: String,
        parentCid: String,
        rootUri: String,
        rootCid: String,
        text: String
    ): Result<String> {
        val draft = DraftPost(
            text = text,
            replyTo = ReplyRef(
                parentUri = parentUri,
                parentCid = parentCid,
                rootUri = rootUri,
                rootCid = rootCid
            )
        )
        return postingService.createPost(draft)
    }

    /**
     * Stamps the `$type` field onto the record and drops explicit nulls.
     *
     * The injected [Json] serializes optional fields left at their `null`
     * default (e.g. AppBskyFeedLike.via) as literal `"via": null`, which the
     * PDS lexicon validator rejects with HTTP 400
     * ("Expected object value type (got null) at $.record.via").
     */
    private fun addTypeField(element: JsonElement, type: String): JsonElement {
        if (element is JsonObject) {
            val mutable = element.filterValues { it !is JsonNull }.toMutableMap()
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

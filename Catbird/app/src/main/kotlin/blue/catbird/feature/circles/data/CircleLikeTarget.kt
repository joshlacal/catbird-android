package blue.catbird.feature.circles.data

import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.core.types.SpaceRef
import blue.catbird.petrel.core.types.TID
import blue.catbird.util.Tid
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

internal const val SPACE_APPLY_WRITES = "com.atproto.space.applyWrites"
private const val LIKE = "app.bsky.feed.like"

/** A member's signed like lives in their Space repo and references the verified post by URI and CID. */
class CircleLikeTarget internal constructor(
    private val session: CircleBoundSession,
    private val space: String,
    original: FeedPost,
) {
    private val uri = original.uri
    private val cid = original.cid
    private val lock = Mutex()
    private var likeUri = original.likeUri
    private var count = original.likeCount

    // Keep the same TID and record across an ambiguous write, so retry cannot create a second like.
    private var pending: Pair<String, Instant>? = null

    internal suspend fun setLiked(
        accountDid: String,
        post: FeedPost,
        liked: Boolean,
    ): FeedPost =
        lock.withLock {
            check(session.did == accountDid && uri == post.uri && cid == post.cid)
            session.checkActive()
            if (liked != (likeUri != null)) {
                likeUri = if (liked) create() else remove(checkNotNull(likeUri))
                count = (count.toLong() + if (liked) 1 else -1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                pending = null
            }
            post.copy(likeUri = likeUri, isLiked = likeUri != null, likeCount = count)
        }

    private suspend fun create(): String {
        val (key, date) = pending ?: Instant.now().let { (Tid.next(it) to it).also { intent -> pending = intent } }
        val operation =
            buildJsonObject {
                put("\$type", "$SPACE_APPLY_WRITES#create")
                put("collection", LIKE)
                put("rkey", key)
                put(
                    "value",
                    buildJsonObject {
                        put("\$type", LIKE)
                        put("createdAt", date.toString())
                        put(
                            "subject",
                            buildJsonObject {
                                put("uri", uri)
                                put("cid", cid)
                            },
                        )
                    },
                )
            }
        val result = session.applyWrites(body(operation))
        if (result.status in setOf(400, 409) && result.errorName() == "RecordAlreadyExists") {
            check(ownsLike(key))
            return "at://${session.did}/$LIKE/$key"
        }
        val row =
            result
                .requireObject()
                .requireField("results")
                .array()
                .single()
        check(row["\$type"]?.string == "$SPACE_APPLY_WRITES#createResult")
        val created = checkNotNull(row.requireField("uri").string)
        check(recordKey(created) == key)
        return created
    }

    private suspend fun remove(current: String): String? {
        val key = recordKey(current)
        if (ownsLike(key)) {
            val operation =
                buildJsonObject {
                    put("\$type", "$SPACE_APPLY_WRITES#delete")
                    put("collection", LIKE)
                    put("rkey", key)
                }
            val applied = session.applyWrites(body(operation))
            if (applied.errorName() != "RecordNotFound" || applied.status !in setOf(400, 404)) {
                val row =
                    applied
                        .requireObject()
                        .requireField("results")
                        .array()
                        .single()
                check(row["\$type"]?.string == "$SPACE_APPLY_WRITES#deleteResult")
            }
        }
        return null
    }

    private fun recordKey(value: String): String {
        val key = value.substringAfterLast('/')
        check(TID.isValid(key))
        val standard = "at://${session.did}/$LIKE/$key"
        val member = "$space/${session.did}/$LIKE/$key"
        val owner = SpaceRef.parse(space).spaceDID == session.did && value == "$space/$LIKE/$key"
        check(value == standard || value == member || owner)
        return key
    }

    private suspend fun ownsLike(key: String): Boolean {
        val params = mapOf("space" to space, "repo" to session.did, "collection" to LIKE, "rkey" to key)
        val result = session.request("com.atproto.space.getRecord", params)
        if (result.status in setOf(400, 404) && result.errorName() == "RecordNotFound") return false
        val data = result.requireObject()
        check(recordKey(checkNotNull(data.requireField("uri").string)) == key)
        val record = data.requireField("value")
        val target = record.requireField("subject")
        check(record["\$type"]?.string == LIKE && target["uri"]?.string == uri && target["cid"]?.string == cid)
        return true
    }

    private fun body(operation: kotlinx.serialization.json.JsonObject): String =
        buildJsonObject {
            put("space", space)
            put("repo", session.did)
            put("validate", true)
            put("writes", buildJsonArray { add(operation) })
        }.toString()
}

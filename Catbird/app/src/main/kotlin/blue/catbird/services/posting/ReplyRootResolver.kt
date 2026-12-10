package blue.catbird.services.posting

import blue.catbird.domain.model.ReplyRef
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Resolves `app.bsky.feed.post#replyRef` strong refs per the lexicon: `parent` is the post
 * being replied to, `root` is the conversation root. When the parent is itself a reply, its
 * record already names the root (`record.reply.root`); otherwise the parent is the root.
 */
object ReplyRootResolver {
    /** Returns `(uri, cid)` of `record.reply.root`, or null when absent or malformed. */
    fun rootFromRecord(record: JsonElement?): Pair<String, String>? {
        val root =
            ((record as? JsonObject)?.get("reply") as? JsonObject)?.get("root") as? JsonObject
                ?: return null
        val uri = (root["uri"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val cid = (root["cid"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (uri.isNullOrBlank() || cid.isNullOrBlank()) return null
        return uri to cid
    }

    /**
     * Builds a [ReplyRef] for replying to the post at [parentUri]/[parentCid] whose record is
     * [parentRecord].
     */
    fun replyRefFor(
        parentUri: String,
        parentCid: String,
        parentRecord: JsonElement?,
        parentAuthorHandle: String = "",
        parentAuthorDisplayName: String? = null,
        parentText: String = "",
    ): ReplyRef {
        val (rootUri, rootCid) = rootFromRecord(parentRecord) ?: (parentUri to parentCid)
        return ReplyRef(
            parentUri = parentUri,
            parentCid = parentCid,
            rootUri = rootUri,
            rootCid = rootCid,
            parentAuthorHandle = parentAuthorHandle,
            parentAuthorDisplayName = parentAuthorDisplayName,
            parentText = parentText,
        )
    }
}

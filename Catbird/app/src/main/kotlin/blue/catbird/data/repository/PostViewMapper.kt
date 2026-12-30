package blue.catbird.data.repository

import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.data.bluemoji.MOJI_STICKER
import blue.catbird.data.bluemoji.string
import blue.catbird.data.bluemoji.validBluemojiAlias
import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber

fun AppBskyFeedDefsPostView.toFeedPost(
    includeAuthorModeration: Boolean = false,
    logErrors: Boolean = true,
    errorMessage: String = "Failed to map PostView to FeedPost",
): FeedPost? {
    return try {
        val text = record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""
        FeedPost(
            uri = uri.value,
            cid = cid.value,
            author = author.toDomainModel(),
            text = text,
            indexedAt = indexedAt.value,
            replyCount = replyCount?.toDisplayCount() ?: 0,
            repostCount = repostCount?.toDisplayCount() ?: 0,
            likeCount = likeCount?.toDisplayCount() ?: 0,
            quoteCount = quoteCount?.toDisplayCount() ?: 0,
            isLiked = viewer?.like != null,
            isReposted = viewer?.repost != null,
            isBookmarked = viewer?.bookmarked == true,
            likeUri = viewer?.like?.value,
            repostUri = viewer?.repost?.value,
            embed = postEmbed(),
            labels = labels?.map { it.toDomainModel() } ?: emptyList(),
            authorModeration =
                if (includeAuthorModeration) {
                    author.toAuthorModerationState()
                } else {
                    AuthorModerationState(
                        labels = author.labels?.map { it.toDomainModel() }.orEmpty(),
                    )
                },
            reason = null,
            reply = parseRecordReplyRef(record),
            threadMuted = viewer?.threadMuted == true,
            langs = parseRecordLangs(record),
            isPinned = viewer?.pinned == true,
            facets = postFacets(),
            recordTags = parseRecordTags(record),
            createdAt = (record.jsonObject["createdAt"] as? JsonPrimitive)?.contentOrNull,
            viewerReplyDisabled = viewer?.replyDisabled == true,
            viewerEmbeddingDisabled = viewer?.embeddingDisabled == true,
        )
    } catch (e: Exception) {
        if (logErrors) {
            Timber.e(e, errorMessage)
        }
        null
    }
}

/** Only a missing projection may fall back to the original sticker. Never bypass a rejected view. */
internal fun AppBskyFeedDefsPostView.postEmbed(): FeedEmbed? =
    (if (embed == null) recordSticker(record) else embed?.toDomainModel())
        ?.takeUnless { it is FeedEmbed.Sticker && !author.canShowBluemoji() }

internal fun AppBskyFeedDefsPostView.postFacets(): List<RichTextFacet> =
    parseRecordFacets(record).filterNot { it.feature is FacetFeature.Bluemoji && !author.canShowBluemoji() }

internal fun AppBskyActorDefsProfileViewBasic.canShowBluemoji(): Boolean {
    val state = viewer ?: return true
    val blocked = state.blocking != null || state.blockingByList != null || state.blockedBy == true
    return !blocked && state.muted != true && state.mutedByList == null
}

internal fun recordSticker(record: JsonElement): FeedEmbed.Sticker? = (record as? JsonObject)?.get("embed")?.let(::stickerProjection)

internal fun stickerProjection(value: JsonElement): FeedEmbed.Sticker? {
    val embed = value as? JsonObject ?: return null
    val sticker = embed["sticker"] as? JsonObject
    val type = embed.string("\$type")
    return sticker
        ?.string("name")
        ?.takeIf { validBluemojiAlias(it) && (type == MOJI_STICKER || type == "$MOJI_STICKER#view") }
        ?.let { FeedEmbed.Sticker(it, BluemojiClaim.fromSticker(embed)) }
}

internal fun parseRecordReplyRef(record: JsonElement?): FeedReplyRef? {
    val replyObj = (record as? JsonObject)?.get("reply") as? JsonObject ?: return null
    val parentUri =
        ((replyObj["parent"] as? JsonObject)?.get("uri") as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() }
    val rootUri =
        ((replyObj["root"] as? JsonObject)?.get("uri") as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() }
    return if (parentUri == null && rootUri == null) {
        null
    } else {
        FeedReplyRef(
            parentAuthor = null,
            rootAuthor = null,
            parentUri = parentUri,
            rootUri = rootUri,
        )
    }
}

internal fun parseRecordLangs(record: JsonElement?): List<String> =
    ((record as? JsonObject)?.get("langs") as? JsonArray).orEmpty().mapNotNull {
        (it as? JsonPrimitive)?.takeIf { lang -> lang.isString }?.contentOrNull?.takeIf { lang -> lang.isNotBlank() }
    }

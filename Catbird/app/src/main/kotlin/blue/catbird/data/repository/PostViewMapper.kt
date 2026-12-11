package blue.catbird.data.repository

import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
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
            embed = embed?.toDomainModel(),
            labels = labels?.map { it.toDomainModel() } ?: emptyList(),
            authorModeration =
                if (includeAuthorModeration) {
                    author.toAuthorModerationState()
                } else {
                    AuthorModerationState()
                },
            reason = null,
            reply = null,
            facets = parseRecordFacets(record),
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

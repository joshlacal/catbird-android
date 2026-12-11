package blue.catbird.data.local.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import blue.catbird.data.local.db.AppDatabaseConverters
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedModerationMetadata
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ThreadSliceKind

/**
 * Room entity representing a cached timeline or custom feed post in the local database.
 * Stored in unencrypted [blue.catbird.data.local.db.AppDatabase] for sub-50ms cold-start rendering.
 */
@Entity(
    tableName = "cached_posts",
    primaryKeys = ["feedKey", "ownerDid", "uri"],
    indices = [
        Index(value = ["feedKey", "ownerDid", "position"]),
        Index(value = ["ownerDid", "uri"]),
        Index(value = ["cachedAt"]),
    ],
)
data class CachedPostEntity(
    val feedKey: String,
    val ownerDid: String,
    val uri: String,
    val cid: String,
    val position: Int,
    val authorDid: String,
    val authorHandle: String,
    val authorDisplayName: String?,
    val authorAvatarUrl: String?,
    val text: String,
    val indexedAt: String,
    val indexedAtTimestamp: Long = 0L,
    val replyCount: Int,
    val repostCount: Int,
    val likeCount: Int,
    val quoteCount: Int,
    val isLiked: Boolean,
    val isReposted: Boolean,
    val isBookmarked: Boolean,
    val likeUri: String?,
    val repostUri: String?,
    val embedJson: String?,
    val labelsJson: String,
    val reasonJson: String?,
    val replyJson: String?,
    val parentPostJson: String?,
    val rootPostJson: String?,
    val sliceKind: String = ThreadSliceKind.SINGLE.name,
    val feedContext: String? = null,
    val reqId: String? = null,
    val threadMuted: Boolean = false,
    val langsJson: String? = null,
    val followingAuthor: Boolean = false,
    val facetsJson: String? = null,
    val cachedAt: Long = System.currentTimeMillis(),
    val createdAt: String? = null,
    @ColumnInfo(defaultValue = "0") val viewerReplyDisabled: Boolean = false,
    @ColumnInfo(defaultValue = "0") val viewerEmbeddingDisabled: Boolean = false,
) {
    /**
     * Maps this entity back to the domain model [FeedPost].
     */
    fun toDomainModel(): FeedPost {
        val author =
            FeedAuthor(
                did = authorDid,
                handle = authorHandle,
                displayName = authorDisplayName,
                avatarUrl = authorAvatarUrl,
                following = followingAuthor,
            )

        val resolvedSliceKind =
            try {
                ThreadSliceKind.valueOf(sliceKind)
            } catch (e: Exception) {
                ThreadSliceKind.SINGLE
            }

        val moderation = AppDatabaseConverters.decodeModeration(labelsJson, uri, indexedAt)
        return FeedPost(
            uri = uri,
            cid = cid,
            author = author,
            text = text,
            indexedAt = indexedAt,
            replyCount = replyCount,
            repostCount = repostCount,
            likeCount = likeCount,
            quoteCount = quoteCount,
            isLiked = isLiked,
            isReposted = isReposted,
            isBookmarked = isBookmarked,
            likeUri = likeUri,
            repostUri = repostUri,
            embed = AppDatabaseConverters.decodeFeedEmbed(embedJson),
            labels = moderation.labels,
            authorModeration = moderation.author,
            recordTags = moderation.recordTags,
            contextAltTexts = moderation.altTexts,
            reason = AppDatabaseConverters.decodeFeedReason(reasonJson),
            reply = AppDatabaseConverters.decodeFeedReplyRef(replyJson),
            parentPost = AppDatabaseConverters.decodeThreadContextPost(parentPostJson),
            rootPost = AppDatabaseConverters.decodeThreadContextPost(rootPostJson),
            sliceKind = resolvedSliceKind,
            threadMuted = threadMuted,
            feedContext = feedContext,
            reqId = reqId,
            langs = AppDatabaseConverters.toStringList(langsJson),
            facets = AppDatabaseConverters.decodeFacets(facetsJson),
            createdAt = createdAt,
            viewerReplyDisabled = viewerReplyDisabled,
            viewerEmbeddingDisabled = viewerEmbeddingDisabled,
        )
    }
}

/** A damaged cache entry must never reappear as an unmoderated post. */
internal fun CachedPostEntity.toReadablePost(): FeedPost? =
    try {
        toDomainModel()
    } catch (_: kotlinx.serialization.SerializationException) {
        null
    }

/**
 * Converts a domain [FeedPost] to [CachedPostEntity].
 */
fun FeedPost.toEntity(
    feedKey: String,
    ownerDid: String,
    position: Int,
    cachedAt: Long = System.currentTimeMillis(),
): CachedPostEntity {
    return CachedPostEntity(
        feedKey = feedKey,
        ownerDid = ownerDid,
        uri = uri,
        cid = cid,
        position = position,
        authorDid = author.did,
        authorHandle = author.handle,
        authorDisplayName = author.displayName,
        authorAvatarUrl = author.avatarUrl,
        text = text,
        indexedAt = indexedAt,
        indexedAtTimestamp = 0L,
        replyCount = replyCount,
        repostCount = repostCount,
        likeCount = likeCount,
        quoteCount = quoteCount,
        isLiked = isLiked,
        isReposted = isReposted,
        isBookmarked = isBookmarked,
        likeUri = likeUri,
        repostUri = repostUri,
        embedJson = AppDatabaseConverters.encodeFeedEmbed(embed),
        labelsJson = AppDatabaseConverters.encodeModeration(FeedModerationMetadata(labels, authorModeration, recordTags, contextAltTexts)),
        reasonJson = AppDatabaseConverters.encodeFeedReason(reason),
        replyJson = AppDatabaseConverters.encodeFeedReplyRef(reply),
        parentPostJson = AppDatabaseConverters.encodeThreadContextPost(parentPost),
        rootPostJson = AppDatabaseConverters.encodeThreadContextPost(rootPost),
        sliceKind = sliceKind.name,
        feedContext = feedContext,
        reqId = reqId,
        threadMuted = threadMuted,
        langsJson = AppDatabaseConverters.fromStringList(langs),
        followingAuthor = author.following,
        facetsJson = AppDatabaseConverters.encodeFacets(facets),
        createdAt = createdAt,
        viewerReplyDisabled = viewerReplyDisabled,
        viewerEmbeddingDisabled = viewerEmbeddingDisabled,
        cachedAt = cachedAt,
    )
}

package blue.catbird.data.local.db

import androidx.room.TypeConverter
import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.FeedModerationMetadata
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.domain.model.ThreadContextPost
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Date

/**
 * Room TypeConverters and JSON serializers for embedded Feed data structures.
 */
object AppDatabaseConverters {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
            classDiscriminator = "_kind"
        }

    @TypeConverter
    @JvmStatic
    fun fromStringList(value: List<String>?): String {
        return if (value.isNullOrEmpty()) "[]" else json.encodeToString(value)
    }

    @TypeConverter
    @JvmStatic
    fun toStringList(value: String?): List<String> {
        if (value.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString<List<String>>(value)
        } catch (e: Exception) {
            emptyList()
        }
    }

    internal fun encodeModeration(data: FeedModerationMetadata): String = json.encodeToString(data)

    internal fun decodeModeration(
        raw: String,
        uri: String,
        indexedAt: String,
    ): FeedModerationMetadata {
        // Earlier caches stored just label names. Those still honor global moderation preferences.
        if (raw.trimStart().startsWith("[")) {
            val labels = json.decodeFromString<List<String>>(raw).map { LabelValue(value = it, src = "", uri = uri, cts = indexedAt) }
            return FeedModerationMetadata(labels = labels)
        }
        return json.decodeFromString<FeedModerationMetadata>(raw)
    }

    @TypeConverter
    @JvmStatic
    fun fromTimestamp(value: Long?): Date? {
        return value?.let { Date(it) }
    }

    @TypeConverter
    @JvmStatic
    fun dateToTimestamp(date: Date?): Long? {
        return date?.time
    }

    @TypeConverter
    @JvmStatic
    fun fromOutboxActionType(value: blue.catbird.data.local.entities.OutboxActionType?): String? {
        return value?.name
    }

    @TypeConverter
    @JvmStatic
    fun toOutboxActionType(value: String?): blue.catbird.data.local.entities.OutboxActionType? {
        return value?.let {
            runCatching {
                blue.catbird.data.local.entities.OutboxActionType
                    .valueOf(it)
            }.getOrNull()
        }
    }

    @TypeConverter
    @JvmStatic
    fun fromOutboxStatus(value: blue.catbird.data.local.entities.OutboxStatus?): String? {
        return value?.name
    }

    @TypeConverter
    @JvmStatic
    fun toOutboxStatus(value: String?): blue.catbird.data.local.entities.OutboxStatus? {
        return value?.let {
            runCatching {
                blue.catbird.data.local.entities.OutboxStatus
                    .valueOf(it)
            }.getOrNull()
        }
    }

    // ── FeedEmbed Serialization ──────────────────────────────────────────

    @JvmStatic
    fun encodeFeedEmbed(embed: FeedEmbed?): String? {
        if (embed == null) return null
        return try {
            json.encodeToString(embed.toDto())
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    fun decodeFeedEmbed(jsonStr: String?): FeedEmbed? {
        if (jsonStr.isNullOrBlank()) return null
        return try {
            json.decodeFromString<FeedEmbedDto>(jsonStr).toDomain()
        } catch (e: Exception) {
            null
        }
    }

    // ── FeedReason Serialization ─────────────────────────────────────────

    @JvmStatic
    fun encodeFeedReason(reason: FeedReason?): String? {
        if (reason == null) return null
        return try {
            json.encodeToString(reason.toDto())
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    fun decodeFeedReason(jsonStr: String?): FeedReason? {
        if (jsonStr.isNullOrBlank()) return null
        return try {
            json.decodeFromString<FeedReasonDto>(jsonStr).toDomain()
        } catch (e: Exception) {
            null
        }
    }

    // ── FeedReplyRef Serialization ───────────────────────────────────────

    @JvmStatic
    fun encodeFeedReplyRef(reply: FeedReplyRef?): String? {
        if (reply == null) return null
        return try {
            json.encodeToString(reply.toDto())
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    fun decodeFeedReplyRef(jsonStr: String?): FeedReplyRef? {
        if (jsonStr.isNullOrBlank()) return null
        return try {
            json.decodeFromString<FeedReplyRefDto>(jsonStr).toDomain()
        } catch (e: Exception) {
            null
        }
    }

    // ── Rich-text facets ─────────────────────────────────────────────────

    @JvmStatic
    fun encodeFacets(facets: List<RichTextFacet>): String? {
        if (facets.isEmpty()) return null
        return try {
            json.encodeToString(facets.map { it.toDto() })
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    fun decodeFacets(jsonStr: String?): List<RichTextFacet> {
        if (jsonStr.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString<List<RichTextFacetDto>>(jsonStr).mapNotNull { it.toDomain() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ── ThreadContextPost Serialization ──────────────────────────────────

    @JvmStatic
    fun encodeThreadContextPost(post: ThreadContextPost?): String? {
        if (post == null) return null
        return try {
            json.encodeToString(post.toDto())
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    fun decodeThreadContextPost(jsonStr: String?): ThreadContextPost? {
        if (jsonStr.isNullOrBlank()) return null
        return try {
            json.decodeFromString<ThreadContextPostDto>(jsonStr).toDomain()
        } catch (e: Exception) {
            null
        }
    }
}

// ── Serializable DTOs ───────────────────────────────────────────────────

@Serializable
internal sealed class FeedEmbedDto {
    @Serializable
    @SerialName("sticker")
    data class Sticker(
        val name: String,
        val claim: BluemojiClaim?,
    ) : FeedEmbedDto()

    @Serializable
    @SerialName("images")
    data class Images(
        val images: List<FeedImageDto>,
    ) : FeedEmbedDto()

    @Serializable
    @SerialName("external")
    data class External(
        val link: ExternalLinkDto,
    ) : FeedEmbedDto()

    @Serializable
    @SerialName("linked_record")
    data class LinkedRecord(
        val label: String,
        val title: String,
        val url: String,
        val media: FeedEmbedDto? = null,
    ) : FeedEmbedDto()

    @Serializable
    @SerialName("record")
    data class Record(
        val post: QuotePostDto,
    ) : FeedEmbedDto()

    @Serializable
    @SerialName("record_with_media")
    data class RecordWithMedia(
        val post: QuotePostDto,
        val media: FeedEmbedDto,
    ) : FeedEmbedDto()

    @Serializable
    @SerialName("video")
    data class Video(
        val thumbnail: String?,
        val playlist: String,
        val alt: String?,
        val aspectWidth: Int? = null,
        val aspectHeight: Int? = null,
        val isGifPresentation: Boolean = false,
    ) : FeedEmbedDto()

    @Serializable
    @SerialName("unknown")
    data class Unknown(
        val type: String,
    ) : FeedEmbedDto()
}

@Serializable
internal data class FeedImageDto(
    val thumb: String,
    val fullsize: String,
    val alt: String,
    val aspectWidth: Int? = null,
    val aspectHeight: Int? = null,
)

@Serializable
internal data class ExternalLinkDto(
    val uri: String,
    val title: String,
    val description: String,
    val thumb: String?,
)

@Serializable
internal data class FeedAuthorDto(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

@Serializable
internal data class QuotePostDto(
    val uri: String,
    val cid: String,
    val author: FeedAuthorDto,
    val text: String,
    val indexedAt: String,
    val embed: FeedEmbedDto? = null,
    val isNotFound: Boolean = false,
    val isBlocked: Boolean = false,
    val isDetached: Boolean = false,
    val facets: List<RichTextFacetDto> = emptyList(),
)

@Serializable
internal sealed class FeedReasonDto {
    @Serializable
    @SerialName("repost")
    data class Repost(
        val by: FeedAuthorDto,
        val indexedAt: String,
    ) : FeedReasonDto()

    @Serializable
    @SerialName("pin")
    data object Pin : FeedReasonDto()
}

@Serializable
internal data class FeedReplyRefDto(
    val parentAuthor: FeedAuthorDto?,
    val rootAuthor: FeedAuthorDto?,
    val parentUri: String? = null,
    val rootUri: String? = null,
)

@Serializable
internal data class ThreadContextPostDto(
    val uri: String,
    val cid: String,
    val author: FeedAuthorDto,
    val text: String,
    val indexedAt: String,
    val facets: List<RichTextFacetDto> = emptyList(),
    val moderation: FeedModerationMetadata = FeedModerationMetadata(),
    val viewerReplyDisabled: Boolean = false,
    val viewerEmbeddingDisabled: Boolean = false,
)

/** [kind] is `mention` / `link` / `tag`; [value] the DID, URI or tag. */
@Serializable
internal data class RichTextFacetDto(
    val byteStart: Int,
    val byteEnd: Int,
    val kind: String,
    val value: String,
    val claim: BluemojiClaim? = null,
)

internal fun RichTextFacet.toDto() =
    when (val f = feature) {
        is FacetFeature.Bluemoji -> RichTextFacetDto(byteStart, byteEnd, "bluemoji", f.claim.name, f.claim)
        is FacetFeature.Mention -> RichTextFacetDto(byteStart, byteEnd, "mention", f.did)
        is FacetFeature.Link -> RichTextFacetDto(byteStart, byteEnd, "link", f.uri)
        is FacetFeature.Hashtag -> RichTextFacetDto(byteStart, byteEnd, "tag", f.tag)
    }

internal fun RichTextFacetDto.toDomain(): RichTextFacet? {
    val feature =
        when (kind) {
            "bluemoji" -> claim?.let(FacetFeature::Bluemoji)
            "mention" -> FacetFeature.Mention(value)
            "link" -> FacetFeature.Link(value)
            "tag" -> FacetFeature.Hashtag(value)
            else -> return null
        }
    return feature?.let { RichTextFacet(byteStart, byteEnd, it) }
}

// ── DTO Conversion Extensions ───────────────────────────────────────────

internal fun FeedAuthor.toDto() =
    FeedAuthorDto(
        did = did,
        handle = handle,
        displayName = displayName,
        avatarUrl = avatarUrl,
    )

internal fun FeedAuthorDto.toDomain() =
    FeedAuthor(
        did = did,
        handle = handle,
        displayName = displayName,
        avatarUrl = avatarUrl,
    )

internal fun FeedImage.toDto() =
    FeedImageDto(
        thumb = thumb,
        fullsize = fullsize,
        alt = alt,
        aspectWidth = aspectRatio?.first,
        aspectHeight = aspectRatio?.second,
    )

internal fun FeedImageDto.toDomain() =
    FeedImage(
        thumb = thumb,
        fullsize = fullsize,
        alt = alt,
        aspectRatio = if (aspectWidth != null && aspectHeight != null) aspectWidth to aspectHeight else null,
    )

internal fun ExternalLink.toDto() =
    ExternalLinkDto(
        uri = uri,
        title = title,
        description = description,
        thumb = thumb,
    )

internal fun ExternalLinkDto.toDomain() =
    ExternalLink(
        uri = uri,
        title = title,
        description = description,
        thumb = thumb,
    )

internal fun QuotePost.toDto() =
    QuotePostDto(
        uri = uri,
        cid = cid,
        author = author.toDto(),
        text = text,
        indexedAt = indexedAt,
        embed = embed?.toDto(),
        isNotFound = isNotFound,
        isBlocked = isBlocked,
        isDetached = isDetached,
        facets = facets.map { it.toDto() },
    )

internal fun QuotePostDto.toDomain() =
    QuotePost(
        uri = uri,
        cid = cid,
        author = author.toDomain(),
        text = text,
        indexedAt = indexedAt,
        embed = embed?.toDomain(),
        isNotFound = isNotFound,
        isBlocked = isBlocked,
        isDetached = isDetached,
        facets = facets.mapNotNull { it.toDomain() },
    )

internal fun FeedEmbed.toDto(): FeedEmbedDto =
    when (this) {
        is FeedEmbed.Images -> FeedEmbedDto.Images(images.map { it.toDto() })
        is FeedEmbed.External -> FeedEmbedDto.External(link.toDto())
        is FeedEmbed.LinkedRecord -> FeedEmbedDto.LinkedRecord(label, title, url, media?.toDto())
        is FeedEmbed.Record -> FeedEmbedDto.Record(post.toDto())
        is FeedEmbed.RecordWithMedia -> FeedEmbedDto.RecordWithMedia(post.toDto(), media.toDto())
        is FeedEmbed.Video ->
            FeedEmbedDto.Video(
                thumbnail = thumbnail,
                playlist = playlist,
                alt = alt,
                aspectWidth = aspectRatio?.first,
                aspectHeight = aspectRatio?.second,
                isGifPresentation = isGifPresentation,
            )
        is FeedEmbed.Sticker -> FeedEmbedDto.Sticker(name, claim)
        is FeedEmbed.Unknown -> FeedEmbedDto.Unknown(type)
    }

internal fun FeedEmbedDto.toDomain(): FeedEmbed =
    when (this) {
        is FeedEmbedDto.Images -> FeedEmbed.Images(images.map { it.toDomain() })
        is FeedEmbedDto.External -> FeedEmbed.External(link.toDomain())
        is FeedEmbedDto.LinkedRecord -> FeedEmbed.LinkedRecord(label, title, url, media?.toDomain())
        is FeedEmbedDto.Record -> FeedEmbed.Record(post.toDomain())
        is FeedEmbedDto.RecordWithMedia -> FeedEmbed.RecordWithMedia(post.toDomain(), media.toDomain())
        is FeedEmbedDto.Video ->
            FeedEmbed.Video(
                thumbnail = thumbnail,
                playlist = playlist,
                alt = alt,
                aspectRatio = if (aspectWidth != null && aspectHeight != null) aspectWidth to aspectHeight else null,
                isGifPresentation = isGifPresentation,
            )
        is FeedEmbedDto.Sticker -> FeedEmbed.Sticker(name, claim)
        is FeedEmbedDto.Unknown -> FeedEmbed.Unknown(type)
    }

internal fun FeedReason.toDto(): FeedReasonDto =
    when (this) {
        is FeedReason.Repost -> FeedReasonDto.Repost(by.toDto(), indexedAt)
        is FeedReason.Pin -> FeedReasonDto.Pin
    }

internal fun FeedReasonDto.toDomain(): FeedReason =
    when (this) {
        is FeedReasonDto.Repost -> FeedReason.Repost(by.toDomain(), indexedAt)
        is FeedReasonDto.Pin -> FeedReason.Pin
    }

internal fun FeedReplyRef.toDto() =
    FeedReplyRefDto(
        parentAuthor = parentAuthor?.toDto(),
        rootAuthor = rootAuthor?.toDto(),
        parentUri = parentUri,
        rootUri = rootUri,
    )

internal fun FeedReplyRefDto.toDomain() =
    FeedReplyRef(
        parentAuthor = parentAuthor?.toDomain(),
        rootAuthor = rootAuthor?.toDomain(),
        parentUri = parentUri,
        rootUri = rootUri,
    )

internal fun ThreadContextPost.toDto() =
    ThreadContextPostDto(
        uri = uri,
        cid = cid,
        author = author.toDto(),
        text = text,
        indexedAt = indexedAt,
        viewerReplyDisabled = viewerReplyDisabled,
        viewerEmbeddingDisabled = viewerEmbeddingDisabled,
        facets = facets.map { it.toDto() },
        moderation = moderation,
    )

internal fun ThreadContextPostDto.toDomain() =
    ThreadContextPost(
        uri = uri,
        cid = cid,
        author = author.toDomain(),
        text = text,
        indexedAt = indexedAt,
        viewerReplyDisabled = viewerReplyDisabled,
        viewerEmbeddingDisabled = viewerEmbeddingDisabled,
        facets = facets.mapNotNull { it.toDomain() },
        moderation = moderation,
    )

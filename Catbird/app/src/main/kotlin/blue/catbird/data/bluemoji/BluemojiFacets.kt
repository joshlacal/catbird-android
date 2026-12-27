package blue.catbird.data.bluemoji

import blue.catbird.petrel.generated.AppBskyFeedPostEmbedUnion
import blue.catbird.petrel.generated.AppBskyRichtextFacet
import blue.catbird.petrel.generated.AppBskyRichtextFacetByteSlice
import blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Unverified claim from an incoming record. Resolve with BluemojiCatalog.item before rendering. */
@Serializable
data class BluemojiClaim(
    val did: String,
    val name: String,
    val uri: String?,
    val cid: String?,
) {
    companion object {
        fun fromFacet(feature: AppBskyRichtextFacetFeaturesUnion): BluemojiClaim? {
            val obj = (feature as? AppBskyRichtextFacetFeaturesUnion.Unexpected)?.value as? JsonObject ?: return null
            return fromFacet(obj)
        }

        internal fun fromFacet(obj: JsonObject): BluemojiClaim? {
            return if (obj.string("\$type") == MOJI_FACET) parse(obj) else null
        }

        fun fromSticker(embed: JsonObject): BluemojiClaim? {
            val sticker = embed["sticker"] as? JsonObject ?: return null
            return when (embed.string("\$type")) {
                MOJI_STICKER -> parse(sticker)
                // Only a record reference identifies artwork in a view. A raw sticker can also use did + name.
                "$MOJI_STICKER#view" -> parse(sticker)?.takeIf { it.uri != null && it.cid != null }
                else -> null
            }
        }

        private fun parse(obj: JsonObject): BluemojiClaim? {
            val name = obj.string("name")?.takeIf(::validBluemojiAlias)
            val ref = obj["record"] as? JsonObject
            val uri = ref?.string("uri")
            val cid = ref?.string("cid")
            val did = obj.string("did") ?: uri?.removePrefix("at://")?.substringBefore('/')
            return when {
                did == null || name == null -> null
                "adultOnly" in obj && obj["adultOnly"] != JsonPrimitive(false) -> null
                "labels" in obj && obj["labels"] != JsonArray(emptyList()) -> null
                "record" in obj && (uri == null || cid == null) -> null
                uri != null && !uri.startsWith("at://$did/$MOJI_COLLECTION/") -> null
                else -> BluemojiClaim(did, name, uri, cid)
            }
        }
    }
}

private fun BluemojiItem.claim(sticker: Boolean): JsonObject =
    buildJsonObject {
        if (!sticker) put("\$type", MOJI_FACET)
        put("did", did)
        put("name", name)
        alt?.let { put("alt", it) }
        if (sticker || uri.substringAfterLast('/') != name.trim(':')) {
            putJsonObject("record") {
                put("uri", uri)
                put("cid", cid)
            }
        }
        putJsonObject("formats") {
            put("\$type", if (sticker) "$MOJI_STICKER#formats_v0" else "$MOJI_FACET#formats_v1")
            val renditions = if (sticker) stickerFormats else inlineFormats
            renditions.forEach { (key, cid) -> put(key, cid) }
        }
    }

internal fun BluemojiItem.stickerEmbed(): AppBskyFeedPostEmbedUnion {
    require(stickerFormats.isNotEmpty())
    return AppBskyFeedPostEmbedUnion.Unexpected(
        buildJsonObject {
            put("\$type", MOJI_STICKER)
            put("sticker", claim(sticker = true))
        },
    )
}

/** A deliberate insertion in the final Kotlin string, measured in UTF-16 code units, end exclusive. */
@Serializable
data class BluemojiPlacement(
    val start: Int,
    val end: Int,
    val item: BluemojiItem,
) {
    internal fun matches(text: String): Boolean = end - start == item.name.length && text.startsWith(item.name, start)
}

/** Convert only selected, unchanged aliases. A link or mention always owns its entire range. */
internal fun appendBluemojiFacets(
    text: String,
    placements: List<BluemojiPlacement>,
    existing: List<AppBskyRichtextFacet>,
): List<AppBskyRichtextFacet> {
    if (placements.isEmpty()) return existing
    val facets = existing.toMutableList()
    for (placement in placements) {
        if (!placement.matches(text)) continue
        val (start, _, item) = placement
        val prefix = text.substring(0, start)
        val byteStart = prefix.toByteArray().size.toLong()
        val byteEnd = byteStart + item.name.toByteArray().size
        if (facets.none { it.index.byteStart < byteEnd && it.index.byteEnd > byteStart }) {
            facets +=
                AppBskyRichtextFacet(
                    index = AppBskyRichtextFacetByteSlice(byteStart = byteStart, byteEnd = byteEnd),
                    features = listOf(AppBskyRichtextFacetFeaturesUnion.Unexpected(item.claim(sticker = false))),
                )
        }
    }
    return facets.sortedBy { it.index.byteStart }
}

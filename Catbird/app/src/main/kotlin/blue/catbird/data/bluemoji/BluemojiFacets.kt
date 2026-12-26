package blue.catbird.data.bluemoji

import blue.catbird.petrel.generated.AppBskyFeedPostEmbedUnion
import blue.catbird.petrel.generated.AppBskyRichtextFacet
import blue.catbird.petrel.generated.AppBskyRichtextFacetByteSlice
import blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Unverified claim from an incoming record. Resolve with BluemojiCatalog.item before rendering. */
data class BluemojiClaim(
    val did: String,
    val name: String,
    val uri: String?,
    val cid: String?,
) {
    companion object {
        fun fromFacet(feature: AppBskyRichtextFacetFeaturesUnion): BluemojiClaim? {
            val obj = (feature as? AppBskyRichtextFacetFeaturesUnion.Unexpected)?.value as? JsonObject ?: return null
            return if (obj.string("\$type") == MOJI_FACET) parse(obj) else null
        }

        fun fromSticker(embed: JsonObject): BluemojiClaim? {
            val type = embed.string("\$type")
            if (type != MOJI_STICKER && type != "$MOJI_STICKER#view") return null
            val claim = embed["sticker"] as? JsonObject ?: return null
            if ("labels" in claim && claim["labels"] != JsonArray(emptyList())) return null
            return parse(claim)
        }

        private fun parse(obj: JsonObject): BluemojiClaim? {
            val name = obj.string("name")?.takeIf(::validBluemojiAlias) ?: return null
            val ref = obj["record"] as? JsonObject
            val uri = ref?.string("uri")
            val cid = ref?.string("cid")
            if ("record" in obj && (uri == null || cid == null)) return null
            val did = obj.string("did") ?: uri?.removePrefix("at://")?.substringBefore('/') ?: return null
            if (uri != null && !uri.startsWith("at://$did/$MOJI_COLLECTION/")) return null
            return BluemojiClaim(did, name, uri, cid)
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

/** Recalculate UTF-8 ranges from final text. A link or mention always owns its entire range. */
internal fun appendBluemojiFacets(
    text: String,
    selected: Map<String, BluemojiItem>,
    existing: List<AppBskyRichtextFacet>,
): List<AppBskyRichtextFacet> {
    if (selected.isEmpty()) return existing
    val facets = existing.toMutableList()
    selected.forEach { (alias, item) ->
        if (!validBluemojiAlias(alias)) return@forEach
        var from = 0
        while (from < text.length) {
            val position = text.indexOf(alias, from)
            if (position < 0) break
            from = position + alias.length
            val prefix = text.substring(0, position)
            val start = prefix.toByteArray().size.toLong()
            val end = start + alias.toByteArray().size
            if (facets.any { it.index.byteStart < end && it.index.byteEnd > start }) continue
            facets +=
                AppBskyRichtextFacet(
                    index = AppBskyRichtextFacetByteSlice(byteStart = start, byteEnd = end),
                    features = listOf(AppBskyRichtextFacetFeaturesUnion.Unexpected(item.claim(sticker = false))),
                )
        }
    }
    return facets.sortedBy { it.index.byteStart }
}

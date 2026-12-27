package blue.catbird.data.repository

import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

private const val FACET_MENTION = "app.bsky.richtext.facet#mention"
private const val FACET_LINK = "app.bsky.richtext.facet#link"
private const val FACET_TAG = "app.bsky.richtext.facet#tag"

/**
 * Reads `facets` from a post record (or any object with an `app.bsky.richtext.facet` array).
 * Keeps byte offsets as-is; range validation happens when spans are built against the text.
 * Malformed entries and unsupported features are skipped.
 */
fun parseRecordFacets(record: JsonElement?): List<RichTextFacet> = parseFacetArray((record as? JsonObject)?.get("facets"))

/** Auxiliary post tags may be present without a corresponding visible rich-text facet. */
internal fun parseRecordTags(record: JsonElement?): List<String> =
    ((record as? JsonObject)?.get("tags") as? JsonArray).orEmpty().mapNotNull {
        (it as? JsonPrimitive)?.takeIf { tag -> tag.isString }?.contentOrNull
    }

fun parseFacetArray(facets: JsonElement?): List<RichTextFacet> {
    val array = facets as? JsonArray ?: return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val index = obj["index"] as? JsonObject ?: return@mapNotNull null
        val start = index.int("byteStart") ?: return@mapNotNull null
        val end = index.int("byteEnd") ?: return@mapNotNull null
        val features = (obj["features"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: return@mapNotNull null
        // A link must never disappear behind an image sharing its range.
        val feature =
            features.firstNotNullOfOrNull { it.toFeature() }
                ?: features.firstNotNullOfOrNull { BluemojiClaim.fromFacet(it) }?.let(FacetFeature::Bluemoji)
                ?: return@mapNotNull null
        RichTextFacet(byteStart = start, byteEnd = end, feature = feature)
    }
}

private fun JsonObject.toFeature(): FacetFeature? =
    when (string("\$type")) {
        FACET_MENTION -> string("did")?.let { FacetFeature.Mention(it) }
        FACET_LINK -> string("uri")?.let { FacetFeature.Link(it) }
        FACET_TAG -> string("tag")?.let { FacetFeature.Hashtag(it) }
        else -> null
    }

private fun JsonObject.string(key: String): String? = runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()

private fun JsonObject.int(key: String): Int? = runCatching { get(key)?.jsonPrimitive?.intOrNull }.getOrNull()

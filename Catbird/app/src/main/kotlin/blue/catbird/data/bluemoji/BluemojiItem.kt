package blue.catbird.data.bluemoji

import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import kotlinx.serialization.Serializable

internal const val MOJI_HOST = "https://moji.blue"
internal const val MOJI_COLLECTION = "blue.moji.collection.item"
internal const val MOJI_FACET = "blue.moji.richtext.facet"
internal const val MOJI_STICKER = "blue.moji.embed.sticker"

data class BluemojiPage(
    val items: List<BluemojiItem>,
    val cursor: String? = null,
)

/** Local selection from a public AppView read or a completed upload. Never accept incoming facets as selections. */
@Serializable
data class BluemojiItem(
    val uri: String,
    val cid: String,
    val did: String,
    val name: String,
    val alt: String?,
    val inlineFormats: Map<String, String>,
    val stickerFormats: Map<String, String> = emptyMap(),
) {
    init {
        DID.parse(did)
        require(ATProtocolURI.isValid(uri) && uri.startsWith("at://$did/$MOJI_COLLECTION/"))
        require(CID.isValidSyntax(cid) && validBluemojiAlias(name))
        require(inlineFormats.isNotEmpty() && inlineFormats.keys.all { it in inlineKeys })
        require(stickerFormats.keys.all { it in stickerKeys })
        require((inlineFormats.values + stickerFormats.values).all(CID::isValidSyntax))
    }

    val imageUrl: String
        get() = "$MOJI_HOST/img/$did/${inlineKeys.firstNotNullOf(inlineFormats::get)}"

    val stickerUrl: String?
        get() = stickerKeys.firstNotNullOfOrNull(stickerFormats::get)?.let { "$MOJI_HOST/img/$did/$it" }

    internal companion object {
        val inlineKeys = listOf("png_128", "webp_128", "gif_128", "apng_128")
        val stickerKeys = listOf("png_512", "webp_512", "gif_512", "apng_512")
    }
}

internal fun validBluemojiAlias(name: String): Boolean =
    name.length in 3..130 &&
        name.startsWith(':') &&
        name.endsWith(':') &&
        name.substring(1, name.lastIndex).none { it == ':' || it.isWhitespace() || it.isISOControl() }

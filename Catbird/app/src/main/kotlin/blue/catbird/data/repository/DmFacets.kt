package blue.catbird.data.repository

import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyRichtextFacet
import blue.catbird.petrel.generated.AppBskyRichtextFacetByteSlice
import blue.catbird.petrel.generated.AppBskyRichtextFacetFeaturesUnion
import blue.catbird.petrel.generated.AppBskyRichtextFacetLink
import blue.catbird.petrel.generated.AppBskyRichtextFacetMention
import blue.catbird.petrel.generated.AppBskyRichtextFacetTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** Upper bound on mention resolution before a DM is sent without mention facets. */
internal const val DM_FACET_DETECT_TIMEOUT_MS = 3_000L

/** First supported feature of a lexicon facet; byte offsets outside Int range are dropped. */
internal fun AppBskyRichtextFacet.toDomainFacet(): RichTextFacet? {
    val start = index.byteStart.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
    val end = index.byteEnd.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
    val feature =
        features.firstNotNullOfOrNull { union ->
            when (union) {
                is AppBskyRichtextFacetFeaturesUnion.Mention -> FacetFeature.Mention(union.value.did.toString())
                is AppBskyRichtextFacetFeaturesUnion.Link -> FacetFeature.Link(union.value.uri.toString())
                is AppBskyRichtextFacetFeaturesUnion.Tag -> FacetFeature.Hashtag(union.value.tag)
                is AppBskyRichtextFacetFeaturesUnion.Unexpected -> null
            }
        }
    return if (start != null && end != null && feature != null) RichTextFacet(start, end, feature) else null
}

/** Lexicon facet for sending; null when a DID or URI does not parse (or a mention is unresolved). */
internal fun RichTextFacet.toLexiconFacet(): AppBskyRichtextFacet? =
    runCatching {
        val union =
            when (val f = feature) {
                is FacetFeature.Bluemoji -> return null
                is FacetFeature.Mention -> {
                    if (f.did.isBlank()) return null
                    AppBskyRichtextFacetFeaturesUnion.Mention(AppBskyRichtextFacetMention(did = DID.parse(f.did)))
                }
                is FacetFeature.Link -> AppBskyRichtextFacetFeaturesUnion.Link(AppBskyRichtextFacetLink(uri = URI.parse(f.uri)))
                is FacetFeature.Hashtag -> AppBskyRichtextFacetFeaturesUnion.Tag(AppBskyRichtextFacetTag(tag = f.tag))
            }
        AppBskyRichtextFacet(
            index = AppBskyRichtextFacetByteSlice(byteStart = byteStart.toLong(), byteEnd = byteEnd.toLong()),
            features = listOf(union),
        )
    }.getOrNull()

/**
 * Facets (UTF-8 byte offsets) for an outgoing Bluesky DM (`chat.bsky.convo.defs#messageInput`).
 * Mentions need handle resolution; if that fails or exceeds [timeoutMs], the message goes out
 * with link and hashtag facets only. Returns null when there is nothing to attach, so a
 * detection failure never blocks sending.
 */
internal suspend fun detectOutgoingDmFacets(
    text: String,
    detect: suspend (String) -> List<RichTextFacet>,
    detectLocal: (String) -> List<RichTextFacet>,
    timeoutMs: Long = DM_FACET_DETECT_TIMEOUT_MS,
): List<AppBskyRichtextFacet>? {
    if (text.isBlank()) return null
    val facets =
        try {
            withTimeoutOrNull(timeoutMs) { detect(text) }
                ?: detectLocal(text).filter {
                    val feature = it.feature
                    feature !is FacetFeature.Mention || feature.did.isNotBlank()
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "DM facet detection failed; sending without facets")
            emptyList()
        }
    return facets.mapNotNull { it.toLexiconFacet() }.takeIf { it.isNotEmpty() }
}

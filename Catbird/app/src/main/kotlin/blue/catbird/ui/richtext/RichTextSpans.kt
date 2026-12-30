package blue.catbird.ui.richtext

import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.ui.components.HighlightKind
import blue.catbird.ui.components.HighlightToken
import blue.catbird.ui.components.findHighlightTokens

/** Where a tapped rich-text span leads. */
sealed interface RichLinkTarget {
    /** [url] is the real destination; [label] is the visible text (used for spoof checks). */
    data class Url(
        val url: String,
        val label: String,
    ) : RichLinkTarget

    /** A DID (from a facet) or a bare handle (from regex detection). */
    data class Mention(
        val didOrHandle: String,
    ) : RichLinkTarget

    /** Tag without the leading `#`, with optional enclosing post/profile author handle. */
    data class Hashtag(
        val tag: String,
        val authorHandle: String? = null,
    ) : RichLinkTarget
}

/** A tappable range of UTF-16 indices in the displayed text: [start] inclusive, [end] exclusive. */
data class RichTextSpan(
    val start: Int,
    val end: Int,
    val target: RichLinkTarget,
)

/**
 * Turns AT Protocol facets (UTF-8 byte offsets) or, when a record has none, the regex scanner's
 * tokens into tappable spans over the UTF-16 string Compose renders.
 */
object RichTextSpans {
    /** Facets when present; the regex scanner only when the record carries no facets at all. */
    fun build(
        text: String,
        facets: List<RichTextFacet>,
    ): List<RichTextSpan> = if (facets.all { it.feature is FacetFeature.Bluemoji }) fromRegex(text) else fromFacets(text, facets)

    fun fromRegex(text: String): List<RichTextSpan> = findHighlightTokens(text).map { RichTextSpan(it.start, it.end, regexTarget(it)) }

    /**
     * Maps facets to UTF-16 spans. Facets whose byte offsets are negative, past the end, not on a
     * code-point boundary, empty, or overlapping an earlier facet are dropped, never clamped into
     * a wrong range.
     */
    fun fromFacets(
        text: String,
        facets: List<RichTextFacet>,
    ): List<RichTextSpan> {
        if (text.isEmpty() || facets.isEmpty()) return emptyList()
        val index = Utf8Index(text)
        val spans = mutableListOf<RichTextSpan>()
        var lastEnd = 0
        for (facet in facets.sortedWith(compareBy({ it.byteStart }, { it.byteEnd }))) {
            // facetTarget is pure, so resolving a span before the overlap check changes nothing.
            val span = spanFor(facet, index, text)
            if (span != null && span.start >= lastEnd) {
                spans += span
                lastEnd = span.end
            }
        }
        return spans
    }

    private fun spanFor(
        facet: RichTextFacet,
        index: Utf8Index,
        text: String,
    ): RichTextSpan? {
        val start = index.toUtf16(facet.byteStart)
        val end = index.toUtf16(facet.byteEnd)
        if (start == null || end == null || end <= start) return null
        return facetTarget(facet.feature, text.substring(start, end))?.let { RichTextSpan(start, end, it) }
    }

    /** UTF-16 index for a UTF-8 [byteOffset] into [text], or null when out of range or mid-character. */
    fun utf8ToUtf16Index(
        text: String,
        byteOffset: Int,
    ): Int? = Utf8Index(text).toUtf16(byteOffset)

    private fun facetTarget(
        feature: FacetFeature,
        visible: String,
    ): RichLinkTarget? =
        when (feature) {
            is FacetFeature.Bluemoji -> null
            is FacetFeature.Link -> feature.uri.takeIf { it.isNotBlank() }?.let { RichLinkTarget.Url(it, visible) }
            is FacetFeature.Mention -> {
                val id = feature.did.ifBlank { visible.removePrefix("@") }
                id.takeIf { it.isNotBlank() }?.let { RichLinkTarget.Mention(it) }
            }
            is FacetFeature.Hashtag -> {
                val tag = feature.tag.removePrefix("#")
                tag.takeIf { it.isNotBlank() }?.let { RichLinkTarget.Hashtag(it) }
            }
        }

    /** Bare domains from the regex scanner open over https. */
    fun regexTarget(token: HighlightToken): RichLinkTarget =
        when (token.kind) {
            HighlightKind.MENTION -> RichLinkTarget.Mention(token.text.removePrefix("@"))
            HighlightKind.HASHTAG -> RichLinkTarget.Hashtag(token.text.removePrefix("#"))
            HighlightKind.URL -> {
                val lower = token.text.lowercase()
                val url = if (lower.startsWith("http://") || lower.startsWith("https://")) token.text else "https://${token.text}"
                RichLinkTarget.Url(url = url, label = token.text)
            }
        }

    /** Byte offset of every code-point boundary, so each facet lookup is a binary search. */
    private class Utf8Index(
        text: String,
    ) {
        private val byteAt: IntArray
        private val charAt: IntArray

        init {
            val bytes = ArrayList<Int>(text.length + 1)
            val chars = ArrayList<Int>(text.length + 1)
            var b = 0
            var i = 0
            while (i < text.length) {
                bytes += b
                chars += i
                val cp = text.codePointAt(i)
                b += utf8Length(cp)
                i += Character.charCount(cp)
            }
            bytes += b
            chars += i
            byteAt = bytes.toIntArray()
            charAt = chars.toIntArray()
        }

        fun toUtf16(byteOffset: Int): Int? {
            if (byteOffset < 0) return null
            val pos = byteAt.binarySearch(byteOffset)
            return if (pos >= 0) charAt[pos] else null
        }

        private fun utf8Length(cp: Int): Int =
            when {
                cp < 0x80 -> 1
                cp < 0x800 -> 2
                // Lone surrogates encode as U+FFFD (3 bytes), matching TextEncoder in the reference app.
                cp < 0x10000 -> 3
                else -> 4
            }
    }
}

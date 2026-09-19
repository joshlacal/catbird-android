package blue.catbird.services.posting

import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.resolveHandle
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Detects rich-text facets (mentions, hashtags, URLs) in post text.
 *
 * CRITICAL: All indices are UTF-8 byte offsets, not character indices.
 * Bluesky requires byte-level precision for facets.
 */
@Singleton
class FacetDetector @Inject constructor(
  private val atProtoClient: ATProtoClient,
) {
  companion object {
    // @handle patterns: starts with @, followed by valid handle chars
    private val MENTION_REGEX = Regex(
      """(?<![a-zA-Z0-9_.])@([a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)+)"""
    )

    // #hashtag patterns: starts with #, followed by non-whitespace, non-punctuation-only
    private val HASHTAG_REGEX = Regex(
      """(?<![a-zA-Z0-9_])#([^\s#\u00AD\u2060\u200D\u200C\u200B]{1,64})(?:\b|$)"""
    )

    // URL patterns: http or https links
    private val URL_REGEX = Regex(
      """https?://[^\s<>\[\]()'"]*[^\s<>\[\]()'"\.,;:!?]"""
    )

    /**
     * Convert character range [charStart, charEnd) to UTF-8 byte range.
     * This is critical for Bluesky facets which use byte offsets.
     */
    internal fun charRangeToByteRange(
      text: String,
      charStart: Int,
      charEnd: Int,
      @Suppress("UNUSED_PARAMETER") utf8Bytes: ByteArray,
    ): Pair<Int, Int> {
      val prefix = text.substring(0, charStart)
      val segment = text.substring(charStart, charEnd)
      val byteStart = prefix.toByteArray(Charsets.UTF_8).size
      val byteEnd = byteStart + segment.toByteArray(Charsets.UTF_8).size
      return byteStart to byteEnd
    }

    fun toShortUrl(url: String): String {
      val stripped = url.removePrefix("https://").removePrefix("http://")
      return if (stripped.length > 27) {
        stripped.take(27) + "…"
      } else {
        stripped
      }
    }

    fun shortenLinks(text: String): String {
      return URL_REGEX.replace(text) { matchResult ->
        toShortUrl(matchResult.value)
      }
    }

    fun shortenedGraphemeLength(text: String): Int {
      val shortened = shortenLinks(text)
      var count = 0
      val it = java.text.BreakIterator.getCharacterInstance()
      it.setText(shortened)
      while (it.next() != java.text.BreakIterator.DONE) {
        count++
      }
      return count
    }
  }

  /**
   * Detect all facets in text. Mentions are resolved to DIDs via the network.
   * Returns facets sorted by byte position.
   */
  suspend fun detectFacets(text: String): List<RichTextFacet> {
    val facets = mutableListOf<RichTextFacet>()
    val utf8Bytes = text.toByteArray(Charsets.UTF_8)

    facets.addAll(detectUrls(text, utf8Bytes))
    facets.addAll(detectHashtags(text, utf8Bytes))
    facets.addAll(detectMentions(text, utf8Bytes))

    return facets.sortedBy { it.byteStart }
  }

  /**
   * Detect mentions without resolving DIDs (for highlighting in the UI).
   * Returns facets with empty DIDs - use for visual purposes only.
   */
  fun detectFacetsLocal(text: String): List<RichTextFacet> {
    val facets = mutableListOf<RichTextFacet>()
    val utf8Bytes = text.toByteArray(Charsets.UTF_8)

    facets.addAll(detectUrls(text, utf8Bytes))
    facets.addAll(detectHashtags(text, utf8Bytes))

    // Mentions without DID resolution
    for (match in MENTION_REGEX.findAll(text)) {
      val (byteStart, byteEnd) = charRangeToByteRange(
        text, match.range.first, match.range.last + 1, utf8Bytes
      )
      facets.add(
        RichTextFacet(
          byteStart = byteStart,
          byteEnd = byteEnd,
          feature = FacetFeature.Mention(did = ""),
        )
      )
    }

    return facets.sortedBy { it.byteStart }
  }

  private fun detectUrls(text: String, utf8Bytes: ByteArray): List<RichTextFacet> {
    return URL_REGEX.findAll(text).map { match ->
      val (byteStart, byteEnd) = charRangeToByteRange(
        text, match.range.first, match.range.last + 1, utf8Bytes
      )
      RichTextFacet(
        byteStart = byteStart,
        byteEnd = byteEnd,
        feature = FacetFeature.Link(uri = match.value),
      )
    }.toList()
  }

  private fun detectHashtags(text: String, utf8Bytes: ByteArray): List<RichTextFacet> {
    return HASHTAG_REGEX.findAll(text).mapNotNull { match ->
      val tag = match.groupValues[1]
      // Skip if tag is only punctuation or digits
      if (tag.all { it.isDigit() || !it.isLetterOrDigit() }) return@mapNotNull null

      val (byteStart, byteEnd) = charRangeToByteRange(
        text, match.range.first, match.range.last + 1, utf8Bytes
      )
      RichTextFacet(
        byteStart = byteStart,
        byteEnd = byteEnd,
        feature = FacetFeature.Hashtag(tag = tag),
      )
    }.toList()
  }

  private suspend fun detectMentions(
    text: String,
    utf8Bytes: ByteArray,
  ): List<RichTextFacet> {
    return buildList {
      for (match in MENTION_REGEX.findAll(text)) {
        val handle = match.groupValues[1]
        val did = resolveHandle(handle) ?: continue

        val (byteStart, byteEnd) = charRangeToByteRange(
          text, match.range.first, match.range.last + 1, utf8Bytes
        )
        add(
          RichTextFacet(
            byteStart = byteStart,
            byteEnd = byteEnd,
            feature = FacetFeature.Mention(did = did),
          )
        )
      }
    }
  }

  /**
   * Resolve a handle to a DID. Returns null on failure.
   */
  suspend fun resolveHandle(handle: String): String? {
    return try {
      val response = atProtoClient.com.atproto.identity.resolveHandle(
        ComAtprotoIdentityResolveHandleParameters(handle = Handle(handle))
      )
      response.data?.did?.toString()
    } catch (e: Exception) {
      Timber.w(e, "Failed to resolve handle: $handle")
      null
    }
  }
}

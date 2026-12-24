package blue.catbird.services.posting

import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.resolveHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
class FacetDetector
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
    ) {
        private val resolveSemaphore = Semaphore(MAX_CONCURRENT_HANDLE_RESOLUTIONS)

        companion object {
            const val MAX_CONCURRENT_HANDLE_RESOLUTIONS = 4

            // @handle patterns: starts with @, followed by valid handle chars
            private val MENTION_REGEX =
                Regex(
                    """(?<![a-zA-Z0-9_.])@([a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)+)""",
                )

            // #hashtag patterns: starts with #, followed by non-whitespace, non-punctuation-only
            private val HASHTAG_REGEX =
                Regex(
                    """(?<![a-zA-Z0-9_])#([^\s#\u00AD\u2060\u200D\u200C\u200B]{1,64})(?:\b|$)""",
                )

            // URL patterns: http or https links
            private val URL_REGEX =
                Regex(
                    """https?://[^\s<>\[\]()'"]*[^\s<>\[\]()'"\.,;:!?]""",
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
         * Detect all facets in text. Mentions are deduplicated case-insensitively and resolved
         * concurrently under a bounded semaphore, skipping network resolution for handles already
         * present in [knownHandleDids]. Returns facets sorted by byte position.
         */
        suspend fun detectFacets(
            text: String,
            knownHandleDids: Map<String, String> = emptyMap(),
        ): List<RichTextFacet> {
            val facets = mutableListOf<RichTextFacet>()
            val utf8Bytes = text.toByteArray(Charsets.UTF_8)

            facets.addAll(detectUrls(text, utf8Bytes))
            facets.addAll(detectHashtags(text, utf8Bytes))
            facets.addAll(detectMentions(text, utf8Bytes, knownHandleDids))

            return facets.sortedBy { it.byteStart }
        }

        /**
         * Batch-detect facets across multiple posts (e.g. a thread), deduplicating handle
         * lookups case-insensitively once across every post and resolving unique handles
         * concurrently under a bounded semaphore.
         */
        suspend fun detectFacetsBatch(texts: List<String>): List<List<RichTextFacet>> {
            if (texts.isEmpty()) return emptyList()

            val perPostMatches =
                texts.map { text ->
                    MENTION_REGEX.findAll(text).toList()
                }

            val uniqueHandlesByKey = LinkedHashMap<String, String>()
            for (matches in perPostMatches) {
                for (match in matches) {
                    val handle = match.groupValues[1]
                    val key = handle.lowercase()
                    uniqueHandlesByKey.putIfAbsent(key, handle)
                }
            }

            val resolvedByKey = resolveHandlesConcurrently(uniqueHandlesByKey)

            return texts.mapIndexed { index, text ->
                val utf8Bytes = text.toByteArray(Charsets.UTF_8)
                val facets = mutableListOf<RichTextFacet>()
                facets.addAll(detectUrls(text, utf8Bytes))
                facets.addAll(detectHashtags(text, utf8Bytes))
                facets.addAll(buildMentionFacets(text, utf8Bytes, perPostMatches[index], resolvedByKey))
                facets.sortedBy { it.byteStart }
            }
        }

        /**
         * Detect mentions without network DID resolution (for highlighting in the UI or timeout fallback).
         * Handles present in [knownHandleDids] receive their known DID; unknown handles receive an empty DID.
         */
        fun detectFacetsLocal(
            text: String,
            knownHandleDids: Map<String, String> = emptyMap(),
        ): List<RichTextFacet> {
            val facets = mutableListOf<RichTextFacet>()
            val utf8Bytes = text.toByteArray(Charsets.UTF_8)
            val knownByKey = normalizeKnownHandleDids(knownHandleDids)

            facets.addAll(detectUrls(text, utf8Bytes))
            facets.addAll(detectHashtags(text, utf8Bytes))

            // Mentions without network DID resolution
            for (match in MENTION_REGEX.findAll(text)) {
                val handleKey = match.groupValues[1].lowercase()
                val (byteStart, byteEnd) =
                    charRangeToByteRange(
                        text,
                        match.range.first,
                        match.range.last + 1,
                        utf8Bytes,
                    )
                facets.add(
                    RichTextFacet(
                        byteStart = byteStart,
                        byteEnd = byteEnd,
                        feature = FacetFeature.Mention(did = knownByKey[handleKey].orEmpty()),
                    ),
                )
            }

            return facets.sortedBy { it.byteStart }
        }

        private fun detectUrls(
            text: String,
            utf8Bytes: ByteArray,
        ): List<RichTextFacet> {
            return URL_REGEX
                .findAll(text)
                .map { match ->
                    val (byteStart, byteEnd) =
                        charRangeToByteRange(
                            text,
                            match.range.first,
                            match.range.last + 1,
                            utf8Bytes,
                        )
                    RichTextFacet(
                        byteStart = byteStart,
                        byteEnd = byteEnd,
                        feature = FacetFeature.Link(uri = match.value),
                    )
                }.toList()
        }

        private fun detectHashtags(
            text: String,
            utf8Bytes: ByteArray,
        ): List<RichTextFacet> {
            return HASHTAG_REGEX
                .findAll(text)
                .mapNotNull { match ->
                    val tag = match.groupValues[1]
                    // Skip if tag is only punctuation or digits
                    if (tag.all { it.isDigit() || !it.isLetterOrDigit() }) return@mapNotNull null

                    val (byteStart, byteEnd) =
                        charRangeToByteRange(
                            text,
                            match.range.first,
                            match.range.last + 1,
                            utf8Bytes,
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
            knownHandleDids: Map<String, String> = emptyMap(),
        ): List<RichTextFacet> {
            val matches = MENTION_REGEX.findAll(text).toList()
            if (matches.isEmpty()) return emptyList()

            val knownByKey = normalizeKnownHandleDids(knownHandleDids)
            val uniqueHandlesByKey = LinkedHashMap<String, String>()
            for (match in matches) {
                val handle = match.groupValues[1]
                val key = handle.lowercase()
                if (key !in knownByKey) {
                    uniqueHandlesByKey.putIfAbsent(key, handle)
                }
            }

            val resolvedByKey = knownByKey + resolveHandlesConcurrently(uniqueHandlesByKey)
            return buildMentionFacets(text, utf8Bytes, matches, resolvedByKey)
        }

        private fun normalizeKnownHandleDids(knownHandleDids: Map<String, String>): Map<String, String> {
            if (knownHandleDids.isEmpty()) return emptyMap()
            val normalized = LinkedHashMap<String, String>(knownHandleDids.size)
            for ((rawHandle, rawDid) in knownHandleDids) {
                val handleKey = rawHandle.trim().removePrefix("@").lowercase()
                val did = rawDid.trim()
                if (handleKey.isNotEmpty() && did.isNotEmpty()) {
                    normalized[handleKey] = did
                }
            }
            return normalized
        }

        private suspend fun resolveHandlesConcurrently(uniqueHandlesByKey: Map<String, String>): Map<String, String> {
            if (uniqueHandlesByKey.isEmpty()) return emptyMap()
            return coroutineScope {
                uniqueHandlesByKey.entries
                    .map { (key, handle) ->
                        async {
                            val did =
                                resolveSemaphore.withPermit {
                                    resolveHandle(handle)
                                }
                            if (did != null) key to did else null
                        }
                    }.awaitAll()
                    .filterNotNull()
                    .toMap()
            }
        }

        private fun buildMentionFacets(
            text: String,
            utf8Bytes: ByteArray,
            matches: List<MatchResult>,
            resolvedByKey: Map<String, String>,
        ): List<RichTextFacet> {
            return buildList {
                for (match in matches) {
                    val did = resolvedByKey[match.groupValues[1].lowercase()] ?: continue
                    val (byteStart, byteEnd) =
                        charRangeToByteRange(
                            text,
                            match.range.first,
                            match.range.last + 1,
                            utf8Bytes,
                        )
                    add(
                        RichTextFacet(
                            byteStart = byteStart,
                            byteEnd = byteEnd,
                            feature = FacetFeature.Mention(did = did),
                        ),
                    )
                }
            }
        }

        /**
         * Resolve a handle to a DID. Returns null on failure.
         */
        suspend fun resolveHandle(handle: String): String? {
            return try {
                val response =
                    atProtoClient.com.atproto.identity.resolveHandle(
                        ComAtprotoIdentityResolveHandleParameters(handle = Handle(handle)),
                    )
                response.data?.did?.toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to resolve handle: $handle")
                null
            }
        }
    }

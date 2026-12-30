package blue.catbird.services.posting

import java.net.URI

class LinkCardSuggester {
    data class DetectedLink(
        val url: String,
        val byteEnd: Int,
        val textAfter: String,
    )

    companion object {
        private val URL_REGEX =
            Regex(
                """^https?://(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,}(?::\d+)?(?:/[^\s]*)?$""",
                RegexOption.IGNORE_CASE,
            )
    }

    fun isValidUrlAndDomain(value: String): Boolean {
        if (!URL_REGEX.matches(value)) return false
        return try {
            val uri = URI(value)
            val host = uri.host ?: return false
            // Check for private IP / bare localhost
            if (host.equals("localhost", ignoreCase = true) ||
                host.startsWith("127.") ||
                host.startsWith("10.") ||
                host.startsWith("192.168.") ||
                host.startsWith("172.16.")
            ) {
                false
            } else {
                host.contains('.')
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Port of social-app suggestLinkCardUri: returns at most one newly stable URL.
     */
    fun suggest(
        immediate: Boolean,
        next: List<DetectedLink>,
        prev: List<DetectedLink>,
        pastSuggested: MutableSet<String>,
    ): String? {
        if (next.isEmpty()) {
            pastSuggested.clear()
            return null
        }

        // Re-arm URLs that have vanished from text
        if (pastSuggested.isNotEmpty()) {
            val currentUrls = next.mapTo(HashSet(next.size)) { it.url }
            pastSuggested.retainAll(currentUrls)
        }

        if (immediate) {
            for (link in next) {
                if (!pastSuggested.contains(link.url) && isValidUrlAndDomain(link.url)) {
                    pastSuggested.add(link.url)
                    return link.url
                }
            }
            return null
        }

        val prevByUrl =
            if (prev.isEmpty()) {
                emptyMap()
            } else {
                HashMap<String, DetectedLink>(prev.size).apply {
                    for (link in prev) {
                        putIfAbsent(link.url, link)
                    }
                }
            }

        // Typing heuristic
        for (nextLink in next) {
            if (pastSuggested.contains(nextLink.url) || !isValidUrlAndDomain(nextLink.url)) {
                continue
            }

            val prevLink = prevByUrl[nextLink.url]
            val isStable =
                when {
                    // User typed whitespace after the link (covers space, newline, tab, etc.)
                    nextLink.textAfter.any { it.isWhitespace() } -> true
                    // Text after didn't change across strokes -> user typed elsewhere
                    prevLink != null && prevLink.textAfter == nextLink.textAfter && prevLink.textAfter.isNotEmpty() -> true
                    else -> false
                }

            if (isStable) {
                pastSuggested.add(nextLink.url)
                return nextLink.url
            }
        }

        return null
    }
}

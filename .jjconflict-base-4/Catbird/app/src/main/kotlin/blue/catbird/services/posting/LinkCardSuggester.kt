package blue.catbird.services.posting

import java.net.URI

class LinkCardSuggester {
    data class DetectedLink(val url: String, val byteEnd: Int, val textAfter: String)

    private val urlRegex = Regex(
        "^https?://(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,}(?::\\d+)?(?:/[^\\s]*)?$",
        RegexOption.IGNORE_CASE
    )

    fun isValidUrlAndDomain(value: String): Boolean {
        if (!urlRegex.matches(value)) return false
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
        // Re-arm URLs that have vanished from text
        val currentUrls = next.map { it.url }.toSet()
        pastSuggested.retainAll(currentUrls)

        if (immediate) {
            for (link in next) {
                if (isValidUrlAndDomain(link.url) && !pastSuggested.contains(link.url)) {
                    pastSuggested.add(link.url)
                    return link.url
                }
            }
            return null
        }

        // Typing heuristic
        for (nextLink in next) {
            if (!isValidUrlAndDomain(nextLink.url) || pastSuggested.contains(nextLink.url)) {
                continue
            }

            val prevLink = prev.find { it.url == nextLink.url }
            val isStable = when {
                // User typed whitespace after the link
                nextLink.textAfter.isNotEmpty() && nextLink.textAfter.contains(Regex("\\s")) -> true
                // User typed punctuation followed by space/newline or ended with space
                nextLink.textAfter.startsWith(" ") || nextLink.textAfter.startsWith("\n") -> true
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

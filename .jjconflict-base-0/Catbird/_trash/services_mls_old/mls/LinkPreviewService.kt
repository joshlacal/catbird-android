package blue.catbird.services.mls

import android.util.Log
import android.util.LruCache
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Link preview metadata parsed from Open Graph tags.
 */
data class LinkPreview(
    val url: String,
    val title: String? = null,
    val description: String? = null,
    val imageUrl: String? = null,
    val siteName: String? = null
)

/**
 * Service for fetching and caching link preview metadata from URLs.
 * Parses Open Graph meta tags from HTML pages.
 */
@Singleton
class LinkPreviewService @Inject constructor(
    private val httpClient: HttpClient
) {
    companion object {
        private const val TAG = "LinkPreviewService"
        private const val CACHE_SIZE = 100
        private const val TIMEOUT_MS = 5000L
        private val URL_REGEX = Regex(
            """https?://[^\s<>\[\](){}"'`,]+""",
            RegexOption.IGNORE_CASE
        )
        private val OG_TITLE_REGEX = Regex(
            """<meta[^>]+property\s*=\s*["']og:title["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_TITLE_REGEX_ALT = Regex(
            """<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+property\s*=\s*["']og:title["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_DESC_REGEX = Regex(
            """<meta[^>]+property\s*=\s*["']og:description["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_DESC_REGEX_ALT = Regex(
            """<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+property\s*=\s*["']og:description["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_IMAGE_REGEX = Regex(
            """<meta[^>]+property\s*=\s*["']og:image["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_IMAGE_REGEX_ALT = Regex(
            """<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+property\s*=\s*["']og:image["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_SITE_NAME_REGEX = Regex(
            """<meta[^>]+property\s*=\s*["']og:site_name["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val OG_SITE_NAME_REGEX_ALT = Regex(
            """<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+property\s*=\s*["']og:site_name["']""",
            RegexOption.IGNORE_CASE
        )
        private val HTML_TITLE_REGEX = Regex(
            """<title[^>]*>([^<]+)</title>""",
            RegexOption.IGNORE_CASE
        )
    }

    private val cache = LruCache<String, LinkPreview>(CACHE_SIZE)

    /**
     * Extract URLs from a text string.
     */
    fun extractUrls(text: String): List<String> {
        return URL_REGEX.findAll(text).map { it.value.trimEnd('.', ',', ')', ']') }.toList()
    }

    /**
     * Fetch link preview for a URL. Returns cached result if available.
     */
    suspend fun fetchPreview(url: String): Result<LinkPreview> {
        cache.get(url)?.let { return Result.success(it) }

        return try {
            withTimeout(TIMEOUT_MS) {
                val response = httpClient.get(url) {
                    header("User-Agent", "CatbirdBot/1.0 (Link Preview)")
                    header("Accept", "text/html")
                }
                val html = response.bodyAsText().take(50_000) // Only parse first 50KB

                val title = findMatch(html, OG_TITLE_REGEX, OG_TITLE_REGEX_ALT)
                    ?: HTML_TITLE_REGEX.find(html)?.groupValues?.get(1)?.trim()
                val description = findMatch(html, OG_DESC_REGEX, OG_DESC_REGEX_ALT)
                val imageUrl = findMatch(html, OG_IMAGE_REGEX, OG_IMAGE_REGEX_ALT)
                val siteName = findMatch(html, OG_SITE_NAME_REGEX, OG_SITE_NAME_REGEX_ALT)
                    ?: extractDomain(url)

                val preview = LinkPreview(
                    url = url,
                    title = title?.decodeHtmlEntities(),
                    description = description?.decodeHtmlEntities(),
                    imageUrl = imageUrl,
                    siteName = siteName?.decodeHtmlEntities()
                )

                cache.put(url, preview)
                Result.success(preview)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch preview for $url: ${e.message}")
            Result.failure(e)
        }
    }

    private fun findMatch(html: String, vararg patterns: Regex): String? {
        for (pattern in patterns) {
            val match = pattern.find(html)
            if (match != null) return match.groupValues[1]
        }
        return null
    }

    private fun extractDomain(url: String): String? {
        return try {
            java.net.URI(url).host?.removePrefix("www.")
        } catch (_: Exception) {
            null
        }
    }
}

private fun String.decodeHtmlEntities(): String {
    return this
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&apos;", "'")
}

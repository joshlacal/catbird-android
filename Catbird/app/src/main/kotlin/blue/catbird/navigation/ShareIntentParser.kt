package blue.catbird.navigation

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URLDecoder
import java.util.Base64

/**
 * Structured result of extracting shared text and media URIs from an Android
 * [Intent.ACTION_SEND] or [Intent.ACTION_SEND_MULTIPLE] intent.
 *
 * Integration hook for `MainActivity` / `DeepLinkHandler`:
 * ```kotlin
 * ShareIntentParser.toComposerRoute(intent)?.let { route ->
 *     return DeepLinkHandler.DeepLinkResult(
 *         route = route,
 *         shareText = ShareIntentParser.parse(intent)?.text,
 *     )
 * }
 * ```
 */
data class ParsedShareIntent(
    val text: String? = null,
    val imageUris: List<Uri> = emptyList(),
    val videoUri: Uri? = null,
) {
    val hasMedia: Boolean get() = imageUris.isNotEmpty() || videoUri != null
    val isEmpty: Boolean get() = text.isNullOrBlank() && !hasMedia
}

object ShareIntentParser {

    // Only content:// URIs are accepted from cross-app share intents; file:// and android.resource://
    // from untrusted callers could reference app-private files inside Catbird's sandbox.
    private val ALLOWED_MEDIA_SCHEMES = setOf("content")
    private val json = Json { ignoreUnknownKeys = true }

    fun isShareAction(intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        return action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE
    }

    /**
     * Extracts shared text, image URIs, or video URI from [intent] using
     * [IntentCompat] parcelable APIs with a [android.content.ClipData] fallback.
     *
     * Returns null if [intent] is not an `ACTION_SEND` / `ACTION_SEND_MULTIPLE` share intent.
     */
    fun parse(intent: Intent?): ParsedShareIntent? {
        if (!isShareAction(intent) || intent == null) return null

        val mimeType = intent.type?.lowercase().orEmpty()
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }

        val extractedUris = extractMediaUris(intent)
            .filter { isSafeMediaUri(it) }
            .distinctBy { it.toString() }

        return when {
            mimeType.startsWith("video/") -> {
                ParsedShareIntent(
                    text = text,
                    videoUri = extractedUris.firstOrNull(),
                )
            }

            mimeType.startsWith("image/") -> {
                ParsedShareIntent(
                    text = text,
                    imageUris = extractedUris,
                )
            }

            mimeType == "text/plain" -> {
                ParsedShareIntent(text = text)
            }

            extractedUris.isNotEmpty() -> {
                // Wildcard or unspecified MIME type with stream/clipData URIs:
                // check whether the first URI looks like video, otherwise attach as images.
                val first = extractedUris.first()
                if (looksLikeVideoUri(first)) {
                    ParsedShareIntent(text = text, videoUri = first)
                } else {
                    ParsedShareIntent(text = text, imageUris = extractedUris)
                }
            }

            else -> ParsedShareIntent(text = text)
        }
    }

    /**
     * Converts an incoming share [Intent] into a [Routes.composer] destination carrying
     * extracted shared image/video URIs without launching an empty gallery picker.
     */
    fun toComposerRoute(intent: Intent?): String? {
        val parsed = parse(intent) ?: return null
        return Routes.composer(
            initialText = parsed.text,
            openGallery = false,
            sharedImageUris = parsed.imageUris.map { it.toString() }.ifEmpty { null },
            sharedVideoUri = parsed.videoUri?.toString(),
        )
    }

    /**
     * Encodes a list of URI strings into a URL-safe Base64 token immune to Navigation
     * query-parameter double-decoding and special characters (`+`, `,`, `?`, `&`).
     */
    fun encodeUriList(uris: List<String>): String {
        val payload = json.encodeToString(uris)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray(Charsets.UTF_8))
    }

    /**
     * Decodes a [sharedImageUris] route argument produced by [encodeUriList].
     * Also tolerates raw comma-separated URL-encoded URIs as a fallback.
     */
    fun decodeUriList(encoded: String?): List<String> {
        if (encoded.isNullOrBlank() || encoded == "{sharedImageUris}") return emptyList()
        runCatching {
            val decodedBytes = Base64.getUrlDecoder().decode(encoded)
            val parsed = json.decodeFromString<List<String>>(String(decodedBytes, Charsets.UTF_8))
            return parsed.filter { it.isNotBlank() && isSafeMediaUriString(it) }
        }
        return encoded.split(",")
            .mapNotNull { segment ->
                val raw = runCatching { URLDecoder.decode(segment.trim(), "UTF-8") }.getOrDefault(segment.trim())
                raw.takeIf { it.isNotBlank() && isSafeMediaUriString(it) }
            }
    }

    fun encodeSingleUri(uri: String): String {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(uri.toByteArray(Charsets.UTF_8))
    }

    fun decodeSingleUri(encoded: String?): String? {
        if (encoded.isNullOrBlank() || encoded == "{sharedVideoUri}") return null
        if (isSafeMediaUriString(encoded)) return encoded
        runCatching {
            val decoded = String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
            if (isSafeMediaUriString(decoded)) return decoded
        }
        val urlDecoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)
        return urlDecoded.takeIf { isSafeMediaUriString(it) }
    }

    private fun extractMediaUris(intent: Intent): List<Uri> {
        val fromExtra: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> {
                val single = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                listOfNotNull(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                list?.filterNotNull().orEmpty()
            }
            else -> emptyList()
        }
        if (fromExtra.isNotEmpty()) return fromExtra

        val clipData = intent.clipData ?: return emptyList()
        return buildList {
            for (index in 0 until clipData.itemCount) {
                clipData.getItemAt(index)?.uri?.let { add(it) }
            }
        }
    }

    private fun isSafeMediaUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        return scheme in ALLOWED_MEDIA_SCHEMES
    }

    private fun isSafeMediaUriString(uri: String): Boolean {
        val scheme = uri.substringBefore(":", missingDelimiterValue = "").lowercase()
        return scheme in ALLOWED_MEDIA_SCHEMES
    }

    private fun looksLikeVideoUri(uri: Uri): Boolean {
        val str = uri.toString().lowercase()
        return str.contains("/video/") ||
            str.endsWith(".mp4") ||
            str.endsWith(".mov") ||
            str.endsWith(".webm") ||
            str.endsWith(".mkv")
    }
}

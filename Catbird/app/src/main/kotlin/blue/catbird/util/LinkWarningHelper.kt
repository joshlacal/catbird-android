package blue.catbird.util

import android.net.Uri
import java.util.Locale

object LinkWarningHelper {
    private val TRUSTED_HOSTS = listOf(
        "bsky.app",
        "bsky.social",
        "blueskyweb.xyz",
        "blueskyweb.zendesk.com",
        "catbird.blue",
    )

    private val ALLOWED_WEB_SCHEMES = setOf("http", "https")

    fun isTrustedHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val lower = host.lowercase(Locale.ROOT)
        return TRUSTED_HOSTS.any { trusted ->
            lower == trusted || lower.endsWith(".$trusted")
        }
    }

    fun labelToDomain(label: String): String? {
        val clean = label.trim()
            .lowercase(Locale.ROOT)
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .trim()
        return if (clean.contains('.')) clean else null
    }

    fun linkRequiresWarning(targetUri: String, label: String = ""): Boolean {
        if (targetUri.isEmpty() || targetUri != targetUri.trim() || targetUri.any { it.isISOControl() }) {
            return true
        }
        val uri = runCatching { Uri.parse(targetUri) }.getOrNull() ?: return true
        val rawScheme = uri.scheme?.takeIf { it.isNotEmpty() } ?: return true
        val scheme = rawScheme.lowercase(Locale.ROOT)

        if (scheme == "mailto" || scheme == "tel") {
            return uri.schemeSpecificPart?.trim().isNullOrEmpty()
        }
        if (scheme !in ALLOWED_WEB_SCHEMES) {
            return true
        }
        if (!targetUri.startsWith("$rawScheme://")) {
            return true
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            return true
        }
        val rawAuthority = targetUri
            .substring(rawScheme.length + 3)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        val encodedAuthority = uri.encodedAuthority
        if (rawAuthority.isEmpty() ||
            encodedAuthority.isNullOrBlank() ||
            rawAuthority != encodedAuthority ||
            rawAuthority.contains('%') ||
            rawAuthority.contains('\\') ||
            rawAuthority.contains('@')
        ) {
            return true
        }

        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return true

        val isTrusted = isTrustedHost(host)
        val labelDomain = labelToDomain(label)

        return if (isTrusted) {
            // Target is trusted. Warn only if the label looks like a DIFFERENT domain (spoof attempt)
            labelDomain != null && !isTrustedHost(labelDomain)
        } else {
            // Target is external.
            if (labelDomain != null) {
                // If label domain doesn't match target host, definitely warn (spoof)
                labelDomain != host && !host.endsWith(".$labelDomain")
            } else {
                false
            }
        }
    }
}

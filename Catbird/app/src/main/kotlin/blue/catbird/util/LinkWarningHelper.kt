package blue.catbird.util

import android.net.Uri

object LinkWarningHelper {
    private val TRUSTED_HOSTS = listOf(
        "bsky.app",
        "bsky.social",
        "blueskyweb.xyz",
        "blueskyweb.zendesk.com",
        "catbird.blue",
    )

    fun isTrustedHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val lower = host.lowercase()
        return TRUSTED_HOSTS.any { trusted ->
            lower == trusted || lower.endsWith(".$trusted")
        }
    }

    fun labelToDomain(label: String): String? {
        val clean = label.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .trim()
            .lowercase()
        return if (clean.contains('.')) clean else null
    }

    fun linkRequiresWarning(targetUri: String, label: String = ""): Boolean {
        if (targetUri.startsWith("#") || targetUri.startsWith("/") || targetUri.startsWith("mailto:") || targetUri.startsWith("tel:")) {
            return false
        }
        val uri = runCatching { Uri.parse(targetUri) }.getOrNull() ?: return true
        val host = uri.host?.lowercase() ?: return true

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

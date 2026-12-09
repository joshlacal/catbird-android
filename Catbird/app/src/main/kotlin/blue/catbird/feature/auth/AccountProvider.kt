package blue.catbird.feature.auth

import java.net.URI

enum class LoginMode {
    SIGN_IN,
    CREATE_ACCOUNT,
}

enum class AccountProvider(
    val id: String,
    val displayName: String,
    val hostLabel: String?,
    val pdsUrl: String?,
    val termsUrl: String,
    val privacyUrl: String,
) {
    Bluesky(
        id = "bluesky",
        displayName = "Bluesky",
        hostLabel = "bsky.social",
        pdsUrl = "https://bsky.social",
        termsUrl = "https://bsky.social/about/support/tos",
        privacyUrl = "https://bsky.social/about/support/privacy-policy",
    ),
    Blacksky(
        id = "blacksky",
        displayName = "Blacksky",
        hostLabel = "blacksky.app",
        pdsUrl = "https://blacksky.app",
        termsUrl = "https://blacksky.app/terms",
        privacyUrl = "https://blacksky.app/privacy",
    ),
    Eurosky(
        id = "eurosky",
        displayName = "Eurosky",
        hostLabel = "eurosky.social",
        pdsUrl = "https://eurosky.social",
        termsUrl = "https://eurosky.social/terms",
        privacyUrl = "https://eurosky.social/privacy",
    ),
    Custom(
        id = "custom",
        displayName = "Another provider",
        hostLabel = null,
        pdsUrl = null,
        termsUrl = "https://catbird.blue/terms",
        privacyUrl = "https://catbird.blue/privacy",
    );

    companion object {
        /**
         * Validates and normalizes a custom AT Protocol PDS endpoint.
         * Enforces strict HTTPS with a non-blank domain host and no credentials, query, or fragment.
         * Returns the normalized URL without trailing slash, or `null` when invalid.
         */
        fun validateCustomPdsUrl(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty() || !host.contains('.')) return null
            if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
            return trimmed.trimEnd('/')
        }
    }
}

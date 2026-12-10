package blue.catbird.util

import android.net.Uri
import androidx.core.net.toUri
import java.util.Locale

/**
 * Shared URL scheme/authority/host validation for the app's URL security helpers
 * (`EmbedPlayerParser`, `EmbedWebViewPolicy`, `LinkWarningHelper`, `InAppBrowser`).
 *
 * Each caller passes an explicit [WebUrlPolicy]; the policies differ on purpose and
 * are pinned by `UrlSecurityPinningTest`. Tightening or loosening one is a behaviour
 * change for that caller, not a refactor.
 */
internal object UrlSecurityValidator {
    private val STRICT_DNS_HOST_REGEX =
        Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")
    private const val MAX_DNS_HOST_LENGTH = 253
    private const val DEFAULT_HTTPS_PORT = 443

    val ACTION_SCHEMES: Set<String> = setOf("mailto", "tel")

    data class WebUrlPolicy(
        /** Lowercase schemes accepted (compared case-insensitively against the raw scheme). */
        val allowedSchemes: Set<String>,
        /** Reject any non-empty `userInfo` (`user@host`, `user:pass@host`). */
        val rejectUserInfo: Boolean,
        /** Reject `%` and `@` anywhere in the raw authority. `\` is always rejected. */
        val rejectPercentAndAtInAuthority: Boolean,
        /** Only allow no explicit port or port 443. */
        val requireDefaultHttpsPort: Boolean,
        /** Require a lowercase multi-label DNS hostname of at most 253 chars. */
        val requireStrictDnsHost: Boolean,
    )

    /** Embedded players: https only, default port, strict DNS host, no userinfo/`%`/`@`. */
    val EMBED_HTTPS =
        WebUrlPolicy(
            allowedSchemes = setOf("https"),
            rejectUserInfo = true,
            rejectPercentAndAtInAuthority = true,
            requireDefaultHttpsPort = true,
            requireStrictDnsHost = true,
        )

    /** Link spoof warnings: http/https, no userinfo/`%`/`@`, any port, any non-blank host. */
    val LINK_WARNING =
        WebUrlPolicy(
            allowedSchemes = setOf("http", "https"),
            rejectUserInfo = true,
            rejectPercentAndAtInAuthority = true,
            requireDefaultHttpsPort = false,
            requireStrictDnsHost = false,
        )

    /**
     * Opening external links: http/https with any port (e.g. `http://localhost:2583`).
     * Unlike [LINK_WARNING] this does not reject userinfo, `%` or `@` in the authority;
     * that is the pre-existing behaviour, and tightening it is a behaviour change.
     */
    val IN_APP_BROWSER =
        WebUrlPolicy(
            allowedSchemes = setOf("http", "https"),
            rejectUserInfo = false,
            rejectPercentAndAtInAuthority = false,
            requireDefaultHttpsPort = false,
            requireStrictDnsHost = false,
        )

    /** Empty, whitespace-padded, or containing an ISO control character. */
    fun hasUnsafeRawForm(raw: String): Boolean = raw.isEmpty() || raw != raw.trim() || raw.any { it.isISOControl() }

    fun parseOrNull(raw: String): Uri? = runCatching { raw.toUri() }.getOrNull()

    /** The raw (case-preserved) scheme, or null when absent/empty. */
    fun rawSchemeOf(uri: Uri): String? = uri.scheme?.takeIf { it.isNotEmpty() }

    /** `mailto:` / `tel:` URIs must carry a non-blank target. */
    fun hasActionTarget(uri: Uri): Boolean = !uri.schemeSpecificPart?.trim().isNullOrEmpty()

    /**
     * Validates [raw] (and its parsed form [uri]) as a hierarchical web URL under [policy].
     * Returns the lowercased host on success, null on any violation.
     */
    @Suppress("ReturnCount", "CyclomaticComplexMethod", "ComplexCondition")
    fun validatedWebHost(
        raw: String,
        uri: Uri,
        policy: WebUrlPolicy,
    ): String? {
        if (hasUnsafeRawForm(raw)) return null
        val rawScheme = rawSchemeOf(uri) ?: return null
        if (rawScheme.lowercase(Locale.ROOT) !in policy.allowedSchemes) return null
        if (!raw.startsWith("$rawScheme://")) return null
        if (policy.rejectUserInfo && !uri.userInfo.isNullOrEmpty()) return null
        val rawAuthority =
            raw
                .substring(rawScheme.length + 3)
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
        val encodedAuthority = uri.encodedAuthority
        if (rawAuthority.isEmpty() ||
            encodedAuthority.isNullOrBlank() ||
            rawAuthority != encodedAuthority ||
            rawAuthority.contains('\\')
        ) {
            return null
        }
        if (policy.rejectPercentAndAtInAuthority &&
            (rawAuthority.contains('%') || rawAuthority.contains('@'))
        ) {
            return null
        }
        if (policy.requireDefaultHttpsPort && uri.port != -1 && uri.port != DEFAULT_HTTPS_PORT) {
            return null
        }
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        if (policy.requireStrictDnsHost &&
            (host.length > MAX_DNS_HOST_LENGTH || !STRICT_DNS_HOST_REGEX.matches(host))
        ) {
            return null
        }
        return host
    }
}

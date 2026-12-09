package blue.catbird.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import timber.log.Timber
import java.util.Locale

object InAppBrowser {
    private val WEB_SCHEMES = setOf("http", "https")
    private val ACTION_SCHEMES = setOf("mailto", "tel")

    /**
     * Parses and validates [url] against the explicit external link scheme allowlist
     * (`https`, `http`, `mailto`, `tel`), rejecting scheme-less, whitespace-padded,
     * control-character, empty-host, or custom-scheme URIs.
     */
    internal fun parseAllowedUri(url: String): Uri? {
        if (url.isEmpty() || url != url.trim() || url.any { it.isISOControl() }) {
            return null
        }
        val uri = runCatching { url.toUri() }.getOrNull() ?: return null
        val rawScheme = uri.scheme?.takeIf { it.isNotEmpty() } ?: return null
        val scheme = rawScheme.lowercase(Locale.ROOT)
        return when (scheme) {
            in ACTION_SCHEMES -> {
                if (uri.schemeSpecificPart?.trim().isNullOrEmpty()) return null
                if (rawScheme == scheme) uri else "$scheme:${url.substring(rawScheme.length + 1)}".toUri()
            }
            in WEB_SCHEMES -> {
                if (!url.startsWith("$rawScheme://")) return null
                val rawAuthority = url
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
                if (uri.host.isNullOrBlank()) return null
                if (rawScheme == scheme) uri else uri.buildUpon().scheme(scheme).build()
            }
            else -> null
        }
    }

    internal fun buildFallbackViewIntent(uri: Uri): Intent =
        Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }

    fun openUrl(context: Context, url: String, useInApp: Boolean = true) {
        val uri = parseAllowedUri(url)
        if (uri == null) {
            val rejectedScheme = runCatching { url.trim().toUri().scheme?.lowercase(Locale.ROOT) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "<missing>"
            Timber.w("Blocked unsupported URI scheme in InAppBrowser: %s", rejectedScheme)
            return
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme in ACTION_SCHEMES) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e: Exception) {
                Timber.e(e, "Failed to open %s URI", scheme)
            }
            return
        }

        if (useInApp) {
            try {
                val customTabsIntent = CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .setShareState(CustomTabsIntent.SHARE_STATE_ON)
                    .build()
                customTabsIntent.launchUrl(context, uri)
                return
            } catch (e: Exception) {
                Timber.w(e, "CustomTabs failed, falling back to system browser")
            }
        }

        try {
            context.startActivity(buildFallbackViewIntent(uri))
        } catch (e: Exception) {
            Timber.e(e, "Failed to open browser for %s URI", scheme)
        }
    }
}

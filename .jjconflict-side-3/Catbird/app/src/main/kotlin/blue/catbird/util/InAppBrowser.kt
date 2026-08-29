package blue.catbird.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import timber.log.Timber

object InAppBrowser {
    fun openUrl(context: Context, url: String, useInApp: Boolean = true) {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme == "mailto" || scheme == "tel") {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e: Exception) {
                Timber.e(e, "Failed to open $url")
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
            val intent = Intent(Intent.ACTION_VIEW, uri)
            context.startActivity(intent)
        } catch (e: Exception) {
            Timber.e(e, "Failed to open browser for $url")
        }
    }
}

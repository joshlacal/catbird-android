package blue.catbird.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext

/**
 * Provides Chrome Custom Tab integration for opening web links in-app.
 *
 * Falls back to the system browser when Custom Tabs are unavailable.
 */
object InAppBrowser {

  /**
   * Opens a URL in a Chrome Custom Tab, or falls back to the system browser.
   *
   * @param context Android context
   * @param url The URL to open
   * @param toolbarColor Optional toolbar color (ARGB int)
   */
  fun open(context: Context, url: String, toolbarColor: Int? = null) {
    open(context, Uri.parse(url), toolbarColor)
  }

  /**
   * Opens a URI in a Chrome Custom Tab, or falls back to the system browser.
   */
  fun open(context: Context, uri: Uri, toolbarColor: Int? = null) {
    try {
      val builder = CustomTabsIntent.Builder()
        .setShowTitle(true)
        .setShareState(CustomTabsIntent.SHARE_STATE_ON)

      if (toolbarColor != null) {
        val colorParams = CustomTabColorSchemeParams.Builder()
          .setToolbarColor(toolbarColor)
          .build()
        builder.setDefaultColorSchemeParams(colorParams)
      }

      builder.build().launchUrl(context, uri)
    } catch (_: Exception) {
      // Custom Tabs not available — fall back to system browser
      val fallback = Intent(Intent.ACTION_VIEW, uri)
      fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(fallback)
    }
  }
}

/**
 * Remembers a lambda that opens a URL in a Chrome Custom Tab themed
 * to match the current Material 3 surface color.
 *
 * Usage:
 * ```
 * val openUrl = rememberInAppBrowser()
 * Button(onClick = { openUrl("https://example.com") }) { … }
 * ```
 */
@Composable
fun rememberInAppBrowser(): (String) -> Unit {
  val context = LocalContext.current
  val toolbarColor = MaterialTheme.colorScheme.surface.toArgb()
  return remember(context, toolbarColor) {
    { url: String -> InAppBrowser.open(context, url, toolbarColor) }
  }
}

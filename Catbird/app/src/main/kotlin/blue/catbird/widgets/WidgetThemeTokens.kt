package blue.catbird.widgets

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt

/**
 * Color tokens for Catbird home screen RemoteViews.
 * Uses Android 12+ (API 31+) Material You dynamic palette resources when available,
 * and falls back to Catbird Light / Dim colors on API 26–30.
 */
data class WidgetThemeTokens(
    val isDark: Boolean,
    val isDynamic: Boolean,
    val textPrimary: Int,
    val textSecondary: Int,
    val accent: Int,
    val onAccent: Int,
    val tonalContent: Int,
) {
    companion object {
        fun resolve(
            context: Context,
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): WidgetThemeTokens {
            val nightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val isDark = nightMode == Configuration.UI_MODE_NIGHT_YES

            return if (sdkInt >= Build.VERSION_CODES.S && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                resolveDynamic(context, isDark)
            } else {
                resolveFallback(isDark)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun resolveDynamic(
            context: Context,
            isDark: Boolean,
        ): WidgetThemeTokens =
            if (isDark) {
                WidgetThemeTokens(
                    isDark = true,
                    isDynamic = true,
                    textPrimary = ContextCompat.getColor(context, android.R.color.system_neutral1_50),
                    textSecondary = ContextCompat.getColor(context, android.R.color.system_neutral2_300),
                    accent = ContextCompat.getColor(context, android.R.color.system_accent1_200),
                    onAccent = ContextCompat.getColor(context, android.R.color.system_neutral1_900),
                    tonalContent = ContextCompat.getColor(context, android.R.color.system_neutral1_50),
                )
            } else {
                WidgetThemeTokens(
                    isDark = false,
                    isDynamic = true,
                    textPrimary = ContextCompat.getColor(context, android.R.color.system_neutral1_900),
                    textSecondary = ContextCompat.getColor(context, android.R.color.system_neutral2_600),
                    accent = ContextCompat.getColor(context, android.R.color.system_accent1_600),
                    onAccent = ContextCompat.getColor(context, android.R.color.system_neutral1_10),
                    tonalContent = ContextCompat.getColor(context, android.R.color.system_accent1_700),
                )
            }

        internal fun resolveFallback(isDark: Boolean): WidgetThemeTokens =
            if (isDark) {
                WidgetThemeTokens(
                    isDark = true,
                    isDynamic = false,
                    textPrimary = "#F1F3F5".toColorInt(),
                    textSecondary = "#ADB5BD".toColorInt(),
                    accent = "#4DABF7".toColorInt(),
                    onAccent = "#111318".toColorInt(),
                    tonalContent = "#74C0FC".toColorInt(),
                )
            } else {
                WidgetThemeTokens(
                    isDark = false,
                    isDynamic = false,
                    textPrimary = "#181A20".toColorInt(),
                    textSecondary = "#5C6270".toColorInt(),
                    accent = "#1C7ED6".toColorInt(),
                    onAccent = "#FFFFFF".toColorInt(),
                    tonalContent = "#1C7ED6".toColorInt(),
                )
            }
    }
}

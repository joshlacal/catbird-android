package blue.catbird.util

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

object AppLocales {
    /**
     * Verified locales that ship packaged Android string resources (`res/values` + `res/values-<tag>`).
     * Keep this registry strictly in sync with `res/xml/locales_config.xml` and `res/values-<tag>/`.
     */
    val SHIPPED_LOCALE_TAGS: Set<String> = setOf("en", "es", "ja")

    val APP_LANGUAGES: List<Pair<String, String>> =
        listOf(
            "" to "System Default",
            "en" to "English",
            "es" to "Español",
            "ja" to "日本語",
        )

    val ALL_LANGUAGES: List<Pair<String, String>> by lazy {
        Locale
            .getISOLanguages()
            .map { code ->
                val locale = Locale(code)
                code to locale.getDisplayLanguage(locale).replaceFirstChar { it.uppercase(locale) }
            }.filter { it.second.isNotBlank() && it.first.length == 2 }
            .distinctBy { it.first }
            .sortedBy { it.second }
    }

    /**
     * Returns [tag] when it is blank (System Default) or maps to a shipped interface locale;
     * otherwise falls back cleanly to `""` (System Default) so upgraded devices that previously
     * selected an unshipped language never crash or render an invalid picker state.
     */
    fun sanitizeAppLanguageTag(tag: String?): String {
        val normalized = tag?.trim().orEmpty()
        if (normalized.isEmpty()) return ""
        return if (normalized in SHIPPED_LOCALE_TAGS) normalized else ""
    }

    fun applyAppLanguage(tag: String) {
        val sanitized = sanitizeAppLanguageTag(tag)
        val locales =
            if (sanitized.isBlank()) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(sanitized)
            }
        AppCompatDelegate.setApplicationLocales(locales)
    }
}

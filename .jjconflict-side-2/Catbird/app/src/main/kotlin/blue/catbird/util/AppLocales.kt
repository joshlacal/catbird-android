package blue.catbird.util

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

object AppLocales {
    val APP_LANGUAGES: List<Pair<String, String>> = listOf(
        "" to "System Default",
        "en" to "English",
        "de" to "Deutsch",
        "es" to "Español",
        "fr" to "Français",
        "it" to "Italiano",
        "ja" to "日本語",
        "ko" to "한국어",
        "pt-BR" to "Português (Brasil)",
        "ru" to "Русский",
        "uk" to "Українська",
        "zh-CN" to "简体中文",
        "zh-TW" to "繁體中文",
    )

    val ALL_LANGUAGES: List<Pair<String, String>> by lazy {
        Locale.getISOLanguages()
            .map { code ->
                val locale = Locale(code)
                code to locale.getDisplayLanguage(locale).replaceFirstChar { it.uppercase(locale) }
            }
            .filter { it.second.isNotBlank() && it.first.length == 2 }
            .distinctBy { it.first }
            .sortedBy { it.second }
    }

    fun applyAppLanguage(tag: String) {
        val locales = if (tag.isBlank()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        AppCompatDelegate.setApplicationLocales(locales)
    }
}

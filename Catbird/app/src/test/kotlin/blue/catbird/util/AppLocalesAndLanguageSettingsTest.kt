package blue.catbird.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.settings.LanguageSettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AppLocalesAndLanguageSettingsTest {

    @Test
    fun appLanguages_everyShippedNonDefaultLocaleHasPackagedResourceDirectoriesAndLocaleConfig() {
        val resDir = listOf(
            File("src/main/res"),
            File("app/src/main/res"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/res from working directory ${File(".").absolutePath}")

        val localeConfigFile = File(resDir, "xml/locales_config.xml")
        assertTrue("locales_config.xml must exist", localeConfigFile.isFile)
        val localeConfigText = localeConfigFile.readText()

        val nonEmptyTags = AppLocales.APP_LANGUAGES
            .map { it.first }
            .filter { it.isNotBlank() }

        assertEquals(AppLocales.SHIPPED_LOCALE_TAGS, nonEmptyTags.toSet())

        for (tag in nonEmptyTags) {
            assertTrue(
                "locales_config.xml must declare locale $tag",
                localeConfigText.contains("""android:name="$tag""""),
            )
            if (tag != "en") {
                val valuesDir = File(resDir, "values-$tag")
                assertTrue("Expected localized directory ${valuesDir.path}", valuesDir.isDirectory)
                assertTrue(
                    "Expected localized entry_strings.xml in ${valuesDir.path}",
                    File(valuesDir, "entry_strings.xml").isFile,
                )
                assertTrue(
                    "Expected localized core_chrome_strings.xml in ${valuesDir.path}",
                    File(valuesDir, "core_chrome_strings.xml").isFile,
                )
            }
        }
    }

    @Test
    fun sanitizeAppLanguageTag_keepsShippedLocalesAndFallsBackUnsupportedTagsToSystemDefault() {
        assertEquals("", AppLocales.sanitizeAppLanguageTag(""))
        assertEquals("", AppLocales.sanitizeAppLanguageTag(null))
        assertEquals("en", AppLocales.sanitizeAppLanguageTag("en"))
        assertEquals("es", AppLocales.sanitizeAppLanguageTag("es"))
        assertEquals("ja", AppLocales.sanitizeAppLanguageTag("ja"))

        // Previously advertised unshipped locales must safely fall back to System Default ("")
        for (unsupported in listOf("de", "fr", "it", "ko", "pt-BR", "ru", "uk", "zh-CN", "zh-TW")) {
            assertEquals(
                "Unsupported tag $unsupported must fall back to System Default",
                "",
                AppLocales.sanitizeAppLanguageTag(unsupported),
            )
        }
    }

    @Test
    fun settingsRepository_andViewModel_sanitizeLegacyUnsupportedAppLanguageAndPreserveAllContentLanguages() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = context.getSharedPreferences("catbird_settings", Context.MODE_PRIVATE)
        rawPrefs.edit().putString("app_language", "de").commit()

        val repo = SettingsRepository(context)
        assertEquals("Legacy unsupported app_language must read as System Default", "", repo.appLanguage)

        val viewModel = LanguageSettingsViewModel(repo)
        viewModel.setAppLanguage("es")
        assertEquals("es", repo.appLanguage)

        viewModel.setAppLanguage("fr")
        assertEquals("", repo.appLanguage)

        // Translation target and content languages remain unrestricted ISO languages
        viewModel.setPrimaryLanguage("de")
        assertEquals("de", repo.primaryLanguage)
        viewModel.toggleContentLanguage("ko")
        assertTrue(repo.contentLanguages.contains("ko"))
        assertTrue("ALL_LANGUAGES must keep broad ISO language coverage", AppLocales.ALL_LANGUAGES.size > 100)
    }
}

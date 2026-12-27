package blue.catbird.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.settings.LanguageSettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
class AppLocalesAndLanguageSettingsTest {
    private data class ResourceCatalog(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
    )

    private val formatSpecifierRegex = Regex("""%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z]|%%""")

    private fun parseStringResourceCatalog(xmlFile: File): ResourceCatalog {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val elements =
            (0 until doc.documentElement.childNodes.length)
                .map { doc.documentElement.childNodes.item(it) }
                .filterIsInstance<org.w3c.dom.Element>()
                .filter { it.getAttribute("translatable") != "false" }

        val strings = linkedMapOf<String, String>()
        val plurals = linkedMapOf<String, Map<String, String>>()
        for (elem in elements) {
            when (elem.tagName) {
                "string" -> parseStringElement(elem, strings)
                "plurals" -> parsePluralsElement(elem, plurals)
            }
        }
        return ResourceCatalog(strings = strings, plurals = plurals)
    }

    private fun parseStringElement(
        elem: org.w3c.dom.Element,
        out: MutableMap<String, String>,
    ) {
        val name = elem.getAttribute("name")
        if (name.isNotBlank()) {
            out[name] = elem.textContent.orEmpty()
        }
    }

    private fun parsePluralsElement(
        elem: org.w3c.dom.Element,
        out: MutableMap<String, Map<String, String>>,
    ) {
        val name = elem.getAttribute("name")
        if (name.isBlank()) return
        val items = linkedMapOf<String, String>()
        val itemNodes = elem.getElementsByTagName("item")
        for (j in 0 until itemNodes.length) {
            val itemElem = itemNodes.item(j) as org.w3c.dom.Element
            val qty = itemElem.getAttribute("quantity")
            if (qty.isNotBlank()) {
                items[qty] = itemElem.textContent.orEmpty()
            }
        }
        out[name] = items
    }

    private fun resolveStringValue(
        value: String,
        strings: Map<String, String>,
        visited: MutableSet<String> = mutableSetOf(),
    ): String {
        val trimmed = value.trim()
        val refKey = trimmed.takeIf { it.startsWith("@string/") }?.removePrefix("@string/")
        val target = refKey?.takeIf { visited.add(it) }?.let { strings[it] }
        return if (target != null) resolveStringValue(target, strings, visited) else value
    }

    private fun extractFormatSpecifiers(value: String): List<String> =
        formatSpecifierRegex
            .findAll(value)
            .map { it.value }
            .sorted()
            .toList()

    private fun locateResDir(): File =
        listOf(
            File("src/main/res"),
            File("app/src/main/res"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/res from working directory ${File(".").absolutePath}")

    private fun collectTranslatableXmlFiles(defaultValuesDir: File): List<File> =
        defaultValuesDir
            .listFiles { file -> file.isFile && file.extension == "xml" }
            ?.sortedBy { it.name }
            ?.filter { xmlFile ->
                val catalog = parseStringResourceCatalog(xmlFile)
                catalog.strings.isNotEmpty() || catalog.plurals.isNotEmpty()
            }.orEmpty()

    private fun collectCatalogParityFailures(
        tag: String,
        defaultFile: File,
        localizedFile: File,
    ): List<String> {
        if (!localizedFile.isFile) {
            return listOf("Missing localized file values-$tag/${defaultFile.name}")
        }
        val defaultCatalog = parseStringResourceCatalog(defaultFile)
        val localizedCatalog = parseStringResourceCatalog(localizedFile)
        val prefix = "values-$tag/${defaultFile.name}"
        return collectStringParityFailures(prefix, tag, defaultCatalog.strings, localizedCatalog.strings) +
            collectPluralParityFailures(prefix, tag, defaultCatalog.plurals, localizedCatalog.plurals)
    }

    private fun collectStringParityFailures(
        prefix: String,
        tag: String,
        defaultStrings: Map<String, String>,
        localizedStrings: Map<String, String>,
    ): List<String> {
        val failures = mutableListOf<String>()
        val missing = defaultStrings.keys - localizedStrings.keys
        val extra = localizedStrings.keys - defaultStrings.keys
        if (missing.isNotEmpty()) failures += "$prefix missing strings: $missing"
        if (extra.isNotEmpty()) failures += "$prefix extra strings: $extra"
        for ((key, enVal) in defaultStrings) {
            val locVal = localizedStrings[key] ?: continue
            val enSpecs = extractFormatSpecifiers(resolveStringValue(enVal, defaultStrings))
            val locSpecs = extractFormatSpecifiers(resolveStringValue(locVal, localizedStrings))
            if (enSpecs != locSpecs) {
                failures += "$prefix format mismatch for '$key': en=$enSpecs vs $tag=$locSpecs"
            }
        }
        return failures
    }

    private fun collectPluralParityFailures(
        prefix: String,
        tag: String,
        defaultPlurals: Map<String, Map<String, String>>,
        localizedPlurals: Map<String, Map<String, String>>,
    ): List<String> {
        val failures = mutableListOf<String>()
        val missing = defaultPlurals.keys - localizedPlurals.keys
        val extra = localizedPlurals.keys - defaultPlurals.keys
        if (missing.isNotEmpty()) failures += "$prefix missing plurals: $missing"
        if (extra.isNotEmpty()) failures += "$prefix extra plurals: $extra"
        for ((pluralKey, enItems) in defaultPlurals) {
            val locItems = localizedPlurals[pluralKey] ?: continue
            val expectedSpecs =
                enItems["other"]?.let(::extractFormatSpecifiers)
                    ?: enItems.values.firstOrNull()?.let(::extractFormatSpecifiers)
                    ?: emptyList()
            for ((qty, locText) in locItems) {
                val locSpecs = extractFormatSpecifiers(locText)
                if (expectedSpecs != locSpecs) {
                    failures += "$prefix plural format mismatch for '$pluralKey[$qty]': en=$expectedSpecs vs $tag=$locSpecs"
                }
            }
        }
        return failures
    }

    @Test
    fun appLanguages_everyShippedNonDefaultLocaleHasPackagedResourceDirectoriesAndFullXmlParity() {
        val resDir = locateResDir()
        val localeConfigFile = File(resDir, "xml/locales_config.xml")
        assertTrue("locales_config.xml must exist", localeConfigFile.isFile)
        val localeConfigText = localeConfigFile.readText()

        val nonEmptyTags = AppLocales.APP_LANGUAGES.map { it.first }.filter { it.isNotBlank() }
        assertEquals(AppLocales.SHIPPED_LOCALE_TAGS, nonEmptyTags.toSet())

        for ((tag, label) in AppLocales.APP_LANGUAGES) {
            assertFalse(
                "Shipped locale $tag ($label) must not carry a (Beta) suffix",
                label.contains("Beta", ignoreCase = true),
            )
        }

        val stringResourceFiles = collectTranslatableXmlFiles(File(resDir, "values"))
        assertTrue("Expected translatable XML catalogs in res/values/", stringResourceFiles.isNotEmpty())

        val failures = mutableListOf<String>()
        for (tag in nonEmptyTags) {
            assertTrue(
                "locales_config.xml must declare locale $tag",
                localeConfigText.contains("""android:name="$tag""""),
            )
            if (tag == "en") continue
            val valuesDir = File(resDir, "values-$tag")
            assertTrue("Expected localized directory ${valuesDir.path}", valuesDir.isDirectory)
            for (defaultFile in stringResourceFiles) {
                failures += collectCatalogParityFailures(tag, defaultFile, File(valuesDir, defaultFile.name))
            }
        }

        assertTrue(
            "Localization parity failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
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

package blue.catbird.feature.chat.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class StringsResourceParityTest {
    private fun findResDir(): File =
        listOf(File("src/main/res"), File("app/src/main/res"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/res from ${File(".").absolutePath}")

    private fun extractKeys(
        file: File,
        includeNonTranslatable: Boolean = false,
    ): Pair<Set<String>, Set<String>> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val strings = mutableSetOf<String>()
        val plurals = mutableSetOf<String>()

        val stringNodes = doc.getElementsByTagName("string")
        for (i in 0 until stringNodes.length) {
            val el = stringNodes.item(i) as Element
            if (!includeNonTranslatable && el.getAttribute("translatable") == "false") continue
            strings.add(el.getAttribute("name"))
        }
        val pluralNodes = doc.getElementsByTagName("plurals")
        for (i in 0 until pluralNodes.length) {
            val el = pluralNodes.item(i) as Element
            plurals.add(el.getAttribute("name"))
        }
        return strings to plurals
    }

    @Test
    fun spanishAndJapaneseStringsMatchDefaultStringsXmlKeys() {
        val resDir = findResDir()
        val (enStrings, enPlurals) = extractKeys(File(resDir, "values/strings.xml"))
        assertTrue("Expected translatable strings in values/strings.xml", enStrings.size >= 100)

        for (locale in listOf("es", "ja")) {
            val file = File(resDir, "values-$locale/strings.xml")
            assertTrue("Missing ${file.path}", file.isFile)
            val (locStrings, locPlurals) = extractKeys(file, includeNonTranslatable = true)

            assertEquals("Missing string keys in values-$locale/strings.xml", emptySet<String>(), enStrings - locStrings)
            assertEquals("Extra string keys in values-$locale/strings.xml", emptySet<String>(), locStrings - enStrings)
            assertEquals("Missing plurals in values-$locale/strings.xml", emptySet<String>(), enPlurals - locPlurals)
            assertEquals("Extra plurals in values-$locale/strings.xml", emptySet<String>(), locPlurals - enPlurals)
        }
    }
}

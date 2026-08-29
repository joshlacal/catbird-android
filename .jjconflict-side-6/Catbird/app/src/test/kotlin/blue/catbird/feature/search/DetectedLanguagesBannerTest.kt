package blue.catbird.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DetectedLanguagesBannerTest {

    @Test
    fun `language code resolves to display name`() {
        val displayName = Locale.forLanguageTag("ja").getDisplayLanguage(Locale.ENGLISH)
        assertEquals("Japanese", displayName)

        val esName = Locale.forLanguageTag("es").getDisplayLanguage(Locale.ENGLISH)
        assertEquals("Spanish", esName)
    }

    @Test
    fun `language codes filtering logic`() {
        val detected = listOf("ja", "es")
        val currentLang = "ja"
        val shouldShow = detected.isNotEmpty() && !detected.contains(currentLang)
        assertFalse(shouldShow)

        val otherLang = "fr"
        val shouldShowOther = detected.isNotEmpty() && !detected.contains(otherLang)
        assertTrue(shouldShowOther)
    }
}

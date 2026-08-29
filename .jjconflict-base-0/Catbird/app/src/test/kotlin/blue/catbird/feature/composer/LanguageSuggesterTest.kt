package blue.catbird.feature.composer

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageSuggesterTest {

    private class FakeLanguageIdentifier(
        var response: Pair<String, Float>? = null,
    ) : LanguageIdentifierProvider {
        override suspend fun identifyLanguage(text: String): Pair<String, Float>? = response
    }

    @Test
    fun `short text returns null suggestion`() = runTest {
        val fake = FakeLanguageIdentifier(Pair("es", 0.95f))
        val suggester = LanguageSuggester(fake)
        assertNull(suggester.suggest("hola", currentLanguages = listOf("en"), deviceLocales = listOf("en")))
    }

    @Test
    fun `high confidence suggests language`() = runTest {
        val fake = FakeLanguageIdentifier(Pair("fr", 0.92f))
        val suggester = LanguageSuggester(fake)
        val suggestion = suggester.suggest("bonjour tout le monde", currentLanguages = listOf("en"), deviceLocales = listOf("en"))
        assertEquals("fr", suggestion?.languageCode)
        assertEquals(0.92f, suggestion?.confidence)
    }

    @Test
    fun `device locale boosted threshold accepts lower confidence`() = runTest {
        val fake = FakeLanguageIdentifier(Pair("es", 0.75f))
        val suggester = LanguageSuggester(fake)

        // Without device locale -> rejected (0.75 < 0.90)
        assertNull(suggester.suggest("hola como estas amigo", currentLanguages = listOf("en"), deviceLocales = listOf("en")))

        // With device locale -> accepted (0.75 >= 0.60)
        val suggestion = suggester.suggest("hola como estas amigo", currentLanguages = listOf("en"), deviceLocales = listOf("en", "es"))
        assertEquals("es", suggestion?.languageCode)
    }

    @Test
    fun `already selected language is not suggested`() = runTest {
        val fake = FakeLanguageIdentifier(Pair("en", 0.99f))
        val suggester = LanguageSuggester(fake)
        assertNull(suggester.suggest("hello how are you doing", currentLanguages = listOf("en"), deviceLocales = listOf("en")))
    }
}

package blue.catbird.data.settings

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PostLanguagePrefsTest {

    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext())

    @Test
    fun actualSelectionIsRememberedWithoutChangingTheDeviceDefault() {
        repo.postLanguage = "en,ja"
        repo.postLanguageHistory = listOf("de", "fr,es")
        repo.savePostLanguageToHistory(listOf("fr", "es"))
        repo.savePostLanguageToHistory(emptyList())

        val reopened = SettingsRepository(ApplicationProvider.getApplicationContext())
        assertEquals("en,ja", reopened.postLanguage)
        assertEquals(listOf("fr,es", "de"), reopened.postLanguageHistory)
    }

    @Test
    fun savePostLanguageToHistory_dedupesAndCapsAtSix() {
        repo.postLanguageHistory = listOf("en", "ja", "pt", "de", "fr", "it")
        repo.postLanguage = "de"
        repo.savePostLanguageToHistory()
        assertEquals(listOf("de", "en", "ja", "pt", "fr", "it"), repo.postLanguageHistory)
        assertEquals(6, repo.postLanguageHistory.size)
    }

    @Test
    fun postLanguage_capsAtThree() {
        repo.postLanguage = "en,ja,fr,de"
        assertEquals("en,ja,fr", repo.postLanguage)
    }
}

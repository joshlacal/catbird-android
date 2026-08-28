package blue.catbird.data.settings

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalEmbedPrefsRepositoryTest {
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext())

    @Test
    fun externalEmbedPref_defaultsToUnset_andRoundTrips() {
        assertEquals(ExternalEmbedPref.UNSET, repo.getExternalEmbedPref("youtube"))
        repo.setExternalEmbedPref("youtube", ExternalEmbedPref.HIDE)
        assertEquals(ExternalEmbedPref.HIDE, repo.getExternalEmbedPref("youtube"))
        repo.setAllExternalEmbedPrefs(listOf("youtube", "spotify"), ExternalEmbedPref.SHOW)
        assertEquals(ExternalEmbedPref.SHOW, repo.getExternalEmbedPref("spotify"))
    }

    @Test
    fun setAllExternalEmbedPrefs_emitsOnObserver() = runTest {
        repo.setAllExternalEmbedPrefs(listOf("vimeo"), ExternalEmbedPref.SHOW)
        assertEquals(ExternalEmbedPref.SHOW, repo.observeExternalEmbedPref("vimeo").first())
    }
}

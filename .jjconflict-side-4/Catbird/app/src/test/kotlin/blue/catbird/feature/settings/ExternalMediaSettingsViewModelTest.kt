package blue.catbird.feature.settings

import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.ExternalEmbedPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.util.embed.EmbedPlayerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalMediaSettingsViewModelTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val settings = SettingsRepository(context)

    @Test
    fun togglingSource_updatesSettingsAndState() {
        val viewModel = ExternalMediaSettingsViewModel(settings)

        // Initially unset -> false
        val initialYoutubeRow = viewModel.uiState.value.first { it.source == EmbedPlayerSource.YOUTUBE }
        assertFalse(initialYoutubeRow.enabled)

        // Enable YouTube
        viewModel.setEnabled(EmbedPlayerSource.YOUTUBE, true)
        assertEquals(ExternalEmbedPref.SHOW, settings.getExternalEmbedPref(EmbedPlayerSource.YOUTUBE.key))
        val updatedRow = viewModel.uiState.value.first { it.source == EmbedPlayerSource.YOUTUBE }
        assertTrue(updatedRow.enabled)

        // Disable YouTube
        viewModel.setEnabled(EmbedPlayerSource.YOUTUBE, false)
        assertEquals(ExternalEmbedPref.HIDE, settings.getExternalEmbedPref(EmbedPlayerSource.YOUTUBE.key))
        val disabledRow = viewModel.uiState.value.first { it.source == EmbedPlayerSource.YOUTUBE }
        assertFalse(disabledRow.enabled)
    }
}

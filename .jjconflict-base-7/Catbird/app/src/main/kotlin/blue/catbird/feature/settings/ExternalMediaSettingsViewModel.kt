package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import blue.catbird.data.settings.ExternalEmbedPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.util.embed.EmbedPlayerParser
import blue.catbird.util.embed.EmbedPlayerSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class ExternalMediaSettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
) : ViewModel() {
    data class Row(val source: EmbedPlayerSource, val enabled: Boolean)

    private val nonExemptSources = EmbedPlayerSource.entries.filter {
        it !in EmbedPlayerParser.consentExemptSources
    }

    private val _uiState = MutableStateFlow<List<Row>>(emptyList())
    val uiState: StateFlow<List<Row>> = _uiState.asStateFlow()

    init {
        loadSettings()
    }

    private fun loadSettings() {
        _uiState.value = nonExemptSources.map { source ->
            val pref = settings.getExternalEmbedPref(source.key)
            Row(source = source, enabled = pref == ExternalEmbedPref.SHOW)
        }
    }

    fun setEnabled(source: EmbedPlayerSource, enabled: Boolean) {
        val newPref = if (enabled) ExternalEmbedPref.SHOW else ExternalEmbedPref.HIDE
        settings.setExternalEmbedPref(source.key, newPref)
        loadSettings()
    }
}

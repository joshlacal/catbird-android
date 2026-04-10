package blue.catbird.ui.moderation

import android.content.Context
import androidx.lifecycle.ViewModel
import blue.catbird.domain.model.MutedWord
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class MutedWordsViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {

    companion object {
        private const val TAG = "MutedWordsVM"
        private const val PREFS_NAME = "catbird_muted_words"
        private const val KEY_MUTED_WORDS = "muted_words"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(MutedWordsUiState())
    val uiState: StateFlow<MutedWordsUiState> = _uiState.asStateFlow()

    init {
        loadWords()
    }

    fun onEvent(event: MutedWordsUiEvent) {
        when (event) {
            is MutedWordsUiEvent.UpdateInput -> updateInput(event.text)
            is MutedWordsUiEvent.ToggleTarget -> toggleTarget(event.target)
            is MutedWordsUiEvent.AddWord -> addWord()
            is MutedWordsUiEvent.DeleteWord -> deleteWord(event.value)
            is MutedWordsUiEvent.DismissError -> dismissError()
        }
    }

    private fun loadWords() {
        try {
            val json = prefs.getString(KEY_MUTED_WORDS, null)
            if (json != null) {
                val stored = Json.decodeFromString<List<StoredMutedWord>>(json)
                val words = stored.map { MutedWord(value = it.value, targets = it.targets) }
                _uiState.update { it.copy(words = words) }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to load muted words")
        }
    }

    private fun saveWords(words: List<MutedWord>) {
        try {
            val stored = words.map { StoredMutedWord(value = it.value, targets = it.targets) }
            val json = Json.encodeToString(stored)
            prefs.edit().putString(KEY_MUTED_WORDS, json).apply()
        } catch (e: Exception) {
            Timber.e(e, "Failed to save muted words")
        }
    }

    private fun updateInput(text: String) {
        _uiState.update { it.copy(newWordInput = text) }
    }

    private fun toggleTarget(target: String) {
        _uiState.update { state ->
            val current = state.selectedTargets.toMutableSet()
            if (target in current && current.size > 1) {
                current.remove(target)
            } else {
                current.add(target)
            }
            state.copy(selectedTargets = current)
        }
    }

    private fun addWord() {
        val state = _uiState.value
        val value = state.newWordInput.trim().lowercase()
        if (value.isBlank()) return

        if (state.words.any { it.value == value }) {
            _uiState.update { it.copy(error = "\"$value\" is already muted") }
            return
        }

        val word = MutedWord(value = value, targets = state.selectedTargets.toList())
        val updatedWords = state.words + word
        saveWords(updatedWords)

        _uiState.update {
            it.copy(
                words = updatedWords,
                newWordInput = ""
            )
        }
    }

    private fun deleteWord(value: String) {
        val updatedWords = _uiState.value.words.filter { it.value != value }
        saveWords(updatedWords)
        _uiState.update { it.copy(words = updatedWords) }
    }

    private fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    @kotlinx.serialization.Serializable
    private data class StoredMutedWord(
        val value: String,
        val targets: List<String>
    )
}

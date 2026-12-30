package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.MutedWordConflictException
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.domain.error.UiErrorMapper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

enum class MuteDuration(
    val duration: Duration?,
    val label: String,
) {
    FOREVER(null, "Forever"),
    HOURS_24(Duration.ofHours(24), "24 hours"),
    DAYS_7(Duration.ofDays(7), "7 days"),
    DAYS_30(Duration.ofDays(30), "30 days"),
}

data class MutedWordsUiState(
    val field: String = "",
    val duration: MuteDuration = MuteDuration.FOREVER,
    val tagsOnly: Boolean = false,
    val excludeFollowing: Boolean = false,
    val words: List<MutedWord> = emptyList(),
    val isSaving: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class MutedWordsViewModel
    @Inject
    constructor(
        private val preferencesRepository: PreferencesRepository,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(MutedWordsUiState())
        val uiState: StateFlow<MutedWordsUiState> = _uiState.asStateFlow()

        init {
            viewModelScope.launch {
                preferencesRepository.preferences.collect { prefs ->
                    _uiState.update { current ->
                        current.copy(words = prefs.moderationPrefs.mutedWords.reversed())
                    }
                }
            }
        }

        fun setField(value: String) {
            _uiState.update { it.copy(field = value, error = null) }
        }

        fun setDuration(duration: MuteDuration) {
            _uiState.update { it.copy(duration = duration) }
        }

        fun setTagsOnly(tagsOnly: Boolean) {
            _uiState.update { it.copy(tagsOnly = tagsOnly) }
        }

        fun setExcludeFollowing(exclude: Boolean) {
            _uiState.update { it.copy(excludeFollowing = exclude) }
        }

        fun add() {
            val raw = _uiState.value.field.trim()
            val sanitized = raw.removePrefix("#").trim()
            if (sanitized.isBlank()) {
                _uiState.update { it.copy(error = "Please enter a valid word, tag, or phrase to mute") }
                return
            }

            val targets =
                if (_uiState.value.tagsOnly || raw.startsWith("#")) {
                    setOf(MutedWordTarget.TAG)
                } else {
                    setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG)
                }
            val actorTarget = if (_uiState.value.excludeFollowing) "exclude-following" else "all"
            val expiresAt =
                _uiState.value.duration.duration
                    ?.let { Instant.now().plus(it) }

            val word =
                MutedWord(
                    id = null,
                    value = sanitized,
                    targets = targets,
                    actorTarget = actorTarget,
                    expiresAt = expiresAt,
                )

            _uiState.update { it.copy(isSaving = true, error = null) }

            viewModelScope.launch {
                preferencesRepository
                    .upsertMutedWords(listOf(word))
                    .onSuccess {
                        _uiState.update { it.copy(field = "", isSaving = false) }
                    }.onFailure { e ->
                        Timber.e(e, "Failed to add muted word")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Couldn't add muted word",
                                fallbackMessage = "We couldn't add that muted word right now. Please try again.",
                            )
                        _uiState.update { it.copy(isSaving = false, error = mapped.message) }
                    }
            }
        }

        fun remove(word: MutedWord) {
            _uiState.update { it.copy(isSaving = true, error = null) }

            viewModelScope.launch {
                preferencesRepository
                    .removeMutedWords(listOf(word))
                    .onSuccess {
                        _uiState.update { it.copy(isSaving = false) }
                    }.onFailure { e ->
                        Timber.e(e, "Failed to remove muted word")
                        val message =
                            mapMutationError(
                                throwable = e,
                                fallbackTitle = "Couldn't remove muted word",
                                fallbackMessage = "We couldn't remove that muted word right now. Please try again.",
                            )
                        _uiState.update { it.copy(isSaving = false, error = message) }
                    }
            }
        }

        fun renew(
            word: MutedWord,
            duration: MuteDuration,
        ) {
            val updated =
                word.copy(
                    expiresAt = duration.duration?.let { Instant.now().plus(it) },
                )
            _uiState.update { it.copy(isSaving = true, error = null) }

            viewModelScope.launch {
                preferencesRepository
                    .updateMutedWord(updated, original = word)
                    .onSuccess {
                        _uiState.update { it.copy(isSaving = false) }
                    }.onFailure { e ->
                        Timber.e(e, "Failed to renew muted word")
                        val message =
                            mapMutationError(
                                throwable = e,
                                fallbackTitle = "Couldn't renew muted word",
                                fallbackMessage = "We couldn't renew that muted word right now. Please try again.",
                            )
                        _uiState.update { it.copy(isSaving = false, error = message) }
                    }
            }
        }

        fun update(
            word: MutedWord,
            tagsOnly: Boolean,
            excludeFollowing: Boolean,
            duration: MuteDuration? = null,
        ) {
            val targets =
                if (tagsOnly) {
                    setOf(MutedWordTarget.TAG)
                } else {
                    setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG)
                }
            val actorTarget = if (excludeFollowing) "exclude-following" else "all"
            val expiresAt =
                if (duration == null) {
                    word.expiresAt
                } else {
                    duration.duration?.let { Instant.now().plus(it) }
                }
            val updated =
                word.copy(
                    targets = targets,
                    actorTarget = actorTarget,
                    expiresAt = expiresAt,
                )
            _uiState.update { it.copy(isSaving = true, error = null) }

            viewModelScope.launch {
                preferencesRepository
                    .updateMutedWord(updated, original = word)
                    .onSuccess {
                        _uiState.update { it.copy(isSaving = false) }
                    }.onFailure { e ->
                        Timber.e(e, "Failed to update muted word")
                        val message =
                            mapMutationError(
                                throwable = e,
                                fallbackTitle = "Couldn't update muted word",
                                fallbackMessage = "We couldn't update that muted word right now. Please try again.",
                            )
                        _uiState.update { it.copy(isSaving = false, error = message) }
                    }
            }
        }

        fun clearError() {
            _uiState.update { it.copy(error = null) }
        }

        private fun mapMutationError(
            throwable: Throwable,
            fallbackTitle: String,
            fallbackMessage: String,
        ): String =
            if (throwable is MutedWordConflictException) {
                STALE_MUTED_WORD_CONFLICT_MESSAGE
            } else {
                UiErrorMapper
                    .map(
                        throwable = throwable,
                        fallbackTitle = fallbackTitle,
                        fallbackMessage = fallbackMessage,
                    ).message
            }

        companion object {
            internal const val STALE_MUTED_WORD_CONFLICT_MESSAGE =
                "This muted word changed on another device. Your list has been refreshed."
        }
    }

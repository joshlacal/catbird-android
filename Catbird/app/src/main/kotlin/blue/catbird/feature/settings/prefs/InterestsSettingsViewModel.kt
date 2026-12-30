package blue.catbird.feature.settings.prefs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.InterestCatalog
import blue.catbird.di.ApplicationScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class InterestsSettingsUiState(
    val selectedInterests: Set<String> = emptySet(),
    val legacyInterests: List<String> = emptyList(),
    val saving: Boolean = false,
)

@HiltViewModel
class InterestsSettingsViewModel
    @Inject
    constructor(
        private val preferencesRepository: PreferencesRepository,
        @ApplicationScope private val applicationScope: CoroutineScope,
    ) : ViewModel() {
        private val localInterestsOverride = MutableStateFlow<List<String>?>(null)
        private val isSaving = MutableStateFlow(false)

        private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
        val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

        private var debounceJob: Job? = null
        private var pendingTagsToSave: List<String>? = null
        private var lastCommittedInterests: List<String>? = null

        val uiState: StateFlow<InterestsSettingsUiState> =
            combine(
                preferencesRepository.preferences,
                localInterestsOverride,
                isSaving,
            ) { prefs, override, saving ->
                val activeList = (override ?: prefs.interests).distinct()
                val activeSet = activeList.toCollection(linkedSetOf())
                val legacy = activeList.filter { it !in InterestCatalog.CANONICAL_TAG_IDS }
                InterestsSettingsUiState(
                    selectedInterests = activeSet,
                    legacyInterests = legacy,
                    saving = saving,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = InterestsSettingsUiState(),
            )

        fun toggleInterest(tag: String) {
            val current = (localInterestsOverride.value ?: preferencesRepository.preferences.value.interests).distinct()
            if (localInterestsOverride.value == null) {
                lastCommittedInterests = null
            }
            val updated =
                if (tag in current) {
                    current.filterNot { it == tag }
                } else {
                    current + tag
                }
            localInterestsOverride.value = updated
            pendingTagsToSave = updated

            debounceJob?.cancel()
            debounceJob =
                viewModelScope.launch {
                    delay(SAVE_DEBOUNCE_MS)
                    persistInterests(updated)
                }
        }

        fun flushPendingSave() {
            val tags = pendingTagsToSave ?: return
            pendingTagsToSave = null
            debounceJob?.cancel()
            debounceJob = null
            applicationScope.launch {
                preferencesRepository.setInterests(tags)
            }
        }

        override fun onCleared() {
            flushPendingSave()
            super.onCleared()
        }

        private suspend fun persistInterests(tags: List<String>) {
            pendingTagsToSave = null
            isSaving.value = true
            val result = preferencesRepository.setInterests(tags)
            isSaving.value = false
            if (result.isSuccess) {
                lastCommittedInterests = tags
                if (localInterestsOverride.value == tags &&
                    preferencesRepository.preferences.value.interests
                        .distinct() == tags
                ) {
                    localInterestsOverride.value = null
                }
            } else {
                if (localInterestsOverride.value == tags) {
                    localInterestsOverride.value = lastCommittedInterests
                }
                _toastEvents.tryEmit(SAVE_ERROR_MESSAGE)
            }
        }

        companion object {
            const val SAVE_DEBOUNCE_MS = 1500L
            const val SAVE_ERROR_MESSAGE = "Failed to save interests"
        }
    }

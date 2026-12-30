package blue.catbird.feature.settings.prefs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class InterestsSettingsUiState(
    val selectedInterests: Set<String> = emptySet(),
    val legacyInterests: List<String> = emptyList(),
    val saving: Boolean = false,
)

private data class ScopedInterestsEdit(
    val accountDid: String,
    val tags: List<String>,
)

@HiltViewModel
class InterestsSettingsViewModel
    @Inject
    constructor(
        private val preferencesRepository: PreferencesRepository,
        private val authRepository: AuthRepository,
        @ApplicationScope private val applicationScope: CoroutineScope,
    ) : ViewModel() {
        private val localInterestsOverride = MutableStateFlow<ScopedInterestsEdit?>(null)
        private val isSaving = MutableStateFlow(false)

        private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
        val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

        private var activeAccountDid: String? = currentAuthenticatedDid()
        private var debounceJob: Job? = null
        private var pendingEdit: ScopedInterestsEdit? = null
        private var lastCommittedEdit: ScopedInterestsEdit? = null
        private var saveGeneration: Long = 0L

        init {
            viewModelScope.launch {
                authRepository.authState
                    .map { (it as? AuthState.Authenticated)?.did }
                    .distinctUntilChanged()
                    .collect { newDid ->
                        if (newDid != activeAccountDid) {
                            activeAccountDid = newDid
                            discardStaleWorkForAccountChange()
                        }
                    }
            }
        }

        val uiState: StateFlow<InterestsSettingsUiState> =
            combine(
                preferencesRepository.preferences,
                authRepository.authState,
                localInterestsOverride,
                isSaving,
            ) { prefs, authState, override, saving ->
                val activeDid = (authState as? AuthState.Authenticated)?.did
                val effectiveOverride = override?.takeIf { activeDid != null && it.accountDid == activeDid }?.tags
                val activeList = (effectiveOverride ?: prefs.interests).distinct()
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
            val currentDid = currentAuthenticatedDid() ?: return
            if (currentDid != activeAccountDid) {
                activeAccountDid = currentDid
                discardStaleWorkForAccountChange()
            }

            val currentOverride = localInterestsOverride.value?.takeIf { it.accountDid == currentDid }
            if (currentOverride == null) {
                lastCommittedEdit = null
            }
            val current = (currentOverride?.tags ?: preferencesRepository.preferences.value.interests).distinct()
            val updated =
                if (tag in current) {
                    current.filterNot { it == tag }
                } else {
                    current + tag
                }
            val edit = ScopedInterestsEdit(accountDid = currentDid, tags = updated)
            localInterestsOverride.value = edit
            pendingEdit = edit

            debounceJob?.cancel()
            debounceJob =
                viewModelScope.launch {
                    delay(SAVE_DEBOUNCE_MS)
                    if (pendingEdit == edit) {
                        pendingEdit = null
                    }
                    persistInterests(edit)
                }
        }

        fun flushPendingSave() {
            val edit = pendingEdit ?: return
            pendingEdit = null
            debounceJob?.cancel()
            debounceJob = null

            if (currentAuthenticatedDid() != edit.accountDid) {
                if (localInterestsOverride.value == edit) {
                    localInterestsOverride.value = null
                }
                return
            }

            applicationScope.launch {
                persistInterests(edit)
            }
        }

        override fun onCleared() {
            flushPendingSave()
            super.onCleared()
        }

        private fun currentAuthenticatedDid(): String? = (authRepository.authState.value as? AuthState.Authenticated)?.did

        private fun discardStaleWorkForAccountChange() {
            saveGeneration++
            debounceJob?.cancel()
            debounceJob = null
            pendingEdit = null
            localInterestsOverride.value = null
            lastCommittedEdit = null
            isSaving.value = false
        }

        private suspend fun persistInterests(edit: ScopedInterestsEdit) {
            if (currentAuthenticatedDid() != edit.accountDid) {
                if (localInterestsOverride.value == edit) {
                    localInterestsOverride.value = null
                }
                return
            }

            val generation = ++saveGeneration
            isSaving.value = true
            val result = preferencesRepository.setInterests(edit.tags, expectedDid = edit.accountDid)

            if (currentAuthenticatedDid() != edit.accountDid || saveGeneration != generation) {
                if (currentAuthenticatedDid() == edit.accountDid && result.isSuccess) {
                    lastCommittedEdit = edit
                }
                return
            }

            isSaving.value = false
            reconcileSaveResult(edit, result)
        }

        private fun reconcileSaveResult(
            edit: ScopedInterestsEdit,
            result: Result<Unit>,
        ) {
            if (result.isSuccess) {
                lastCommittedEdit = edit
                if (localInterestsOverride.value == edit &&
                    preferencesRepository.preferences.value.interests
                        .distinct() == edit.tags
                ) {
                    localInterestsOverride.value = null
                }
            } else {
                if (localInterestsOverride.value == edit) {
                    localInterestsOverride.value = lastCommittedEdit?.takeIf { it.accountDid == edit.accountDid }
                }
                _toastEvents.tryEmit(SAVE_ERROR_MESSAGE)
            }
        }

        companion object {
            const val SAVE_DEBOUNCE_MS = 1500L
            const val SAVE_ERROR_MESSAGE = "Failed to save interests"
        }
    }

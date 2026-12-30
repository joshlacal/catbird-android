package blue.catbird.feature.settings.prefs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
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
    val isLoading: Boolean = false,
)

private data class ScopedInterestsSnapshot(
    val accountDid: String,
    val interests: List<String>,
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
        private var activeAccountDid: String? = currentAuthenticatedDid()
        private var lastObservedPreferences: BskyPreferences = preferencesRepository.preferences.value
        private var staleAccountPreferences: BskyPreferences? = null

        private val loadedSnapshot =
            MutableStateFlow(
                activeAccountDid?.let { did ->
                    ScopedInterestsSnapshot(
                        accountDid = did,
                        interests = lastObservedPreferences.interests.distinct(),
                    )
                },
            )
        private val localInterestsOverride = MutableStateFlow<ScopedInterestsEdit?>(null)
        private val isSaving = MutableStateFlow(false)

        private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
        val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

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
                        handleAccountChange(newDid)
                    }
            }

            viewModelScope.launch {
                preferencesRepository.preferences.collect { prefs ->
                    onPreferencesReceived(prefs)
                }
            }

            viewModelScope.launch {
                preferencesRepository.loadedAccountDid.collect { loadedDid ->
                    if (loadedDid != null) {
                        onLoadedAccountDidReceived(loadedDid)
                    }
                }
            }
        }

        val uiState: StateFlow<InterestsSettingsUiState> =
            combine(
                loadedSnapshot,
                authRepository.authState,
                localInterestsOverride,
                isSaving,
            ) { snapshot, authState, override, saving ->
                val activeDid = (authState as? AuthState.Authenticated)?.did
                val activeSnapshot = snapshot?.takeIf { activeDid != null && it.accountDid == activeDid }
                if (activeSnapshot == null) {
                    InterestsSettingsUiState(
                        selectedInterests = emptySet(),
                        legacyInterests = emptyList(),
                        saving = false,
                        isLoading = activeDid != null,
                    )
                } else {
                    val effectiveOverride = override?.takeIf { it.accountDid == activeDid }?.tags
                    val activeList = (effectiveOverride ?: activeSnapshot.interests).distinct()
                    val activeSet = activeList.toCollection(linkedSetOf())
                    val legacy = activeList.filter { it !in InterestCatalog.CANONICAL_TAG_IDS }
                    InterestsSettingsUiState(
                        selectedInterests = activeSet,
                        legacyInterests = legacy,
                        saving = saving,
                        isLoading = false,
                    )
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = InterestsSettingsUiState(),
            )

        fun toggleInterest(tag: String) {
            val currentDid = currentAuthenticatedDid() ?: return
            handleAccountChange(currentDid)

            val snapshot = resolveLoadedSnapshot(currentDid) ?: return
            val currentOverride = localInterestsOverride.value?.takeIf { it.accountDid == currentDid }
            if (currentOverride == null) {
                lastCommittedEdit = null
            }
            val current = (currentOverride?.tags ?: snapshot.interests).distinct()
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

            if (currentAuthenticatedDid() != edit.accountDid || loadedSnapshot.value?.accountDid != edit.accountDid) {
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

        private fun handleAccountChange(newDid: String?) {
            if (newDid == activeAccountDid) return
            activeAccountDid = newDid
            staleAccountPreferences = lastObservedPreferences
            loadedSnapshot.value = null
            saveGeneration++
            debounceJob?.cancel()
            debounceJob = null
            pendingEdit = null
            localInterestsOverride.value = null
            lastCommittedEdit = null
            isSaving.value = false
        }

        private fun onPreferencesReceived(prefs: BskyPreferences) {
            val currentDid = currentAuthenticatedDid()
            if (currentDid != activeAccountDid) {
                handleAccountChange(currentDid)
            }
            if (currentDid == null) {
                lastObservedPreferences = prefs
                loadedSnapshot.value = null
                return
            }
            val stalePrefs = staleAccountPreferences
            if (stalePrefs != null && prefs == stalePrefs && preferencesRepository.currentLoadedAccountDid() != currentDid) {
                return
            }
            acceptLoadedSnapshot(currentDid, prefs)
        }

        private fun onLoadedAccountDidReceived(loadedDid: String) {
            val currentDid = currentAuthenticatedDid()
            if (currentDid != activeAccountDid) {
                handleAccountChange(currentDid)
            }
            if (currentDid == null || loadedDid != currentDid) return
            acceptLoadedSnapshot(currentDid, preferencesRepository.preferences.value)
        }

        private fun resolveLoadedSnapshot(currentDid: String): ScopedInterestsSnapshot? =
            loadedSnapshot.value?.takeIf { it.accountDid == currentDid } ?: run {
                val latestPrefs = preferencesRepository.preferences.value
                val repoLoadedForCurrent = preferencesRepository.currentLoadedAccountDid() == currentDid
                val prefsChangedSinceStale = staleAccountPreferences == null || latestPrefs != staleAccountPreferences
                if (repoLoadedForCurrent || prefsChangedSinceStale) {
                    acceptLoadedSnapshot(currentDid, latestPrefs)
                } else {
                    null
                }
            }

        private fun acceptLoadedSnapshot(
            accountDid: String,
            prefs: BskyPreferences,
        ): ScopedInterestsSnapshot {
            lastObservedPreferences = prefs
            staleAccountPreferences = null
            val snapshot =
                ScopedInterestsSnapshot(
                    accountDid = accountDid,
                    interests = prefs.interests.distinct(),
                )
            loadedSnapshot.value = snapshot
            val currentOverride = localInterestsOverride.value
            val matchesOverride =
                currentOverride?.accountDid == accountDid &&
                    currentOverride.tags == snapshot.interests
            if (pendingEdit == null && matchesOverride) {
                localInterestsOverride.value = null
            }
            return snapshot
        }

        private suspend fun persistInterests(edit: ScopedInterestsEdit) {
            if (currentAuthenticatedDid() != edit.accountDid || loadedSnapshot.value?.accountDid != edit.accountDid) {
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
                    loadedSnapshot.value?.takeIf { it.accountDid == edit.accountDid }?.interests == edit.tags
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

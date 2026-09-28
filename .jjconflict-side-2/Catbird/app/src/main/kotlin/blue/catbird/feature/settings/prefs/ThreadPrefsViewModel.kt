package blue.catbird.feature.settings.prefs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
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

data class ThreadPrefsUiState(
    val sort: String = "hotness",
    val treeView: Boolean = false,
    val saving: Boolean = false,
)

@HiltViewModel
class ThreadPrefsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    private val localSortOverride = MutableStateFlow<String?>(null)
    private val localTreeOverride = MutableStateFlow<Boolean?>(null)

    private val _toastEvents = MutableSharedFlow<String>()
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    val uiState: StateFlow<ThreadPrefsUiState> = combine(
        preferencesRepository.preferences,
        localSortOverride,
        localTreeOverride,
    ) { prefs, sortOverride, treeOverride ->
        val threadPrefs = prefs.threadViewPrefs
        ThreadPrefsUiState(
            sort = sortOverride ?: threadPrefs.sort,
            treeView = treeOverride ?: threadPrefs.treeViewEnabled,
            saving = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ThreadPrefsUiState(),
    )

    fun setSort(sort: String) {
        val prev = localSortOverride.value
        localSortOverride.value = sort
        viewModelScope.launch {
            val result = preferencesRepository.setThreadViewPrefs(sort = sort, treeViewEnabled = null)
            if (result.isFailure) {
                localSortOverride.value = prev
                _toastEvents.emit("Failed to save thread sort order")
            }
        }
    }

    fun setTreeView(enabled: Boolean) {
        val prev = localTreeOverride.value
        localTreeOverride.value = enabled
        viewModelScope.launch {
            val result = preferencesRepository.setThreadViewPrefs(sort = null, treeViewEnabled = enabled)
            if (result.isFailure) {
                localTreeOverride.value = prev
                _toastEvents.emit("Failed to save tree view preference")
            }
        }
    }
}

package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.ProfileDetailed
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AutomationLabelUiState(
    val profile: ProfileDetailed? = null,
    val isBotLabeled: Boolean = false,
    val isPending: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class AutomationLabelViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val accountManager: AccountManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AutomationLabelUiState())
    val uiState: StateFlow<AutomationLabelUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>()
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    init {
        loadProfile()
    }

    fun loadProfile() {
        val myDid = accountManager.currentDid.value ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isPending = true)
            val profileResult = profileRepository.getProfile(myDid)
            val selfRecordResult = profileRepository.getSelfProfileRecord()

            var hasBotLabel = false
            selfRecordResult.onSuccess { record ->
                val labelsStr = record.record?.get("labels")?.toString().orEmpty()
                hasBotLabel = labelsStr.contains("\"val\":\"bot\"") || labelsStr.contains("\"val\": \"bot\"")
            }

            profileResult.onSuccess { profile ->
                _uiState.value = _uiState.value.copy(
                    profile = profile,
                    isBotLabeled = hasBotLabel,
                    isPending = false,
                )
            }.onFailure {
                _uiState.value = _uiState.value.copy(
                    isPending = false,
                    error = "Failed to load profile",
                )
            }
        }
    }

    fun toggleBotLabel() {
        val myDid = accountManager.currentDid.value ?: return
        if (_uiState.value.isPending) return

        val nextValue = !_uiState.value.isBotLabeled
        _uiState.value = _uiState.value.copy(isBotLabeled = nextValue, isPending = true, error = null)

        viewModelScope.launch {
            val result = profileRepository.setSelfLabel(myDid, "bot", nextValue)
            result.onSuccess {
                _uiState.value = _uiState.value.copy(isPending = false)
                _toastEvents.emit(if (nextValue) "Automation label added" else "Automation label removed")
            }.onFailure { e ->
                _uiState.value = _uiState.value.copy(
                    isBotLabeled = !nextValue,
                    isPending = false,
                    error = "Couldn't update the automation label. Try again.",
                )
                _toastEvents.emit("Failed to update automation label")
            }
        }
    }
}

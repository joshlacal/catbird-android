package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NotificationSettingsViewModel @Inject constructor(
    private val notificationPrefsRepository: NotificationPrefsRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val preferences: StateFlow<Map<PrefCategory, NotificationPref>?> =
        notificationPrefsRepository.preferences

    val notifyDirectMessages: StateFlow<Boolean> = settingsRepository.observeNotifyDirectMessages()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = settingsRepository.notifyDirectMessages,
        )

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun updatePref(category: PrefCategory, pref: NotificationPref) {
        viewModelScope.launch {
            val result = notificationPrefsRepository.update(category, pref)
            if (result.isFailure) {
                _error.value = "Could not update notification settings"
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun setNotifyDirectMessages(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyDirectMessages = enabled
        }
    }
}

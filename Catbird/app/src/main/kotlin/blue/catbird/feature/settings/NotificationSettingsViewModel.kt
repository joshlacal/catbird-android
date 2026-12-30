package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NotificationSettingsViewModel
    @Inject
    constructor(
        private val notificationPrefsRepository: NotificationPrefsRepository,
        private val settingsRepository: SettingsRepository,
    ) : ViewModel() {
        val preferences: StateFlow<Map<PrefCategory, NotificationPref>?> =
            notificationPrefsRepository.preferences

        val notifyDirectMessages: StateFlow<Boolean> =
            settingsRepository
                .observeNotifyDirectMessages()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = settingsRepository.notifyDirectMessages,
                )

        private val _isLoading = MutableStateFlow(preferences.value == null)
        val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

        private val _isRefreshing = MutableStateFlow(false)
        val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

        private val _loadError = MutableStateFlow<UiError?>(null)
        val loadError: StateFlow<UiError?> = _loadError.asStateFlow()

        private val _error = MutableStateFlow<String?>(null)
        val error: StateFlow<String?> = _error.asStateFlow()

        private var loadJob: Job? = null

        init {
            if (preferences.value == null) {
                loadPreferences(isRefresh = false)
            }
        }

        fun retry() {
            loadPreferences(isRefresh = preferences.value != null)
        }

        fun refresh() {
            loadPreferences(isRefresh = true)
        }

        fun dismissLoadError() {
            _loadError.value = null
        }

        private fun loadPreferences(isRefresh: Boolean) {
            if (loadJob?.isActive == true) return
            loadJob =
                viewModelScope.launch {
                    _loadError.value = null
                    if (isRefresh) {
                        _isRefreshing.value = true
                    } else {
                        _isLoading.value = true
                    }
                    try {
                        notificationPrefsRepository
                            .refresh()
                            .onSuccess {
                                _loadError.value = null
                            }.onFailure { err ->
                                _loadError.value =
                                    UiErrorMapper.map(
                                        throwable = err,
                                        fallbackTitle = "Couldn't load notification settings",
                                        fallbackMessage = "We couldn't load your notification settings right now. Please try again.",
                                    )
                            }
                    } finally {
                        _isLoading.value = false
                        _isRefreshing.value = false
                    }
                }
        }

        fun updatePref(
            category: PrefCategory,
            pref: NotificationPref,
        ) {
            viewModelScope.launch {
                val result = notificationPrefsRepository.update(category, pref)
                result.onFailure { err ->
                    val mapped =
                        UiErrorMapper.map(
                            throwable = err,
                            fallbackTitle = "Couldn't update notification settings",
                            fallbackMessage = "Could not update notification settings",
                        )
                    _error.value = mapped.message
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

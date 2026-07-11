package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NotificationSettingsUiState(
    val notifyLikes: Boolean = true,
    val notifyReposts: Boolean = true,
    val notifyFollows: Boolean = true,
    val notifyMentions: Boolean = true,
    val notifyReplies: Boolean = true,
    val notifyQuotes: Boolean = true,
    val notifyDirectMessages: Boolean = true
)

@HiltViewModel
class NotificationSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    val uiState: StateFlow<NotificationSettingsUiState> = combine(
        settingsRepository.observeNotifyLikes(),
        settingsRepository.observeNotifyReposts(),
        settingsRepository.observeNotifyFollows(),
        settingsRepository.observeNotifyMentions(),
        settingsRepository.observeNotifyReplies(),
        settingsRepository.observeNotifyQuotes(),
        settingsRepository.observeNotifyDirectMessages()
    ) { values: Array<Boolean> ->
        NotificationSettingsUiState(
            notifyLikes = values[0],
            notifyReposts = values[1],
            notifyFollows = values[2],
            notifyMentions = values[3],
            notifyReplies = values[4],
            notifyQuotes = values[5],
            notifyDirectMessages = values[6]
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NotificationSettingsUiState()
    )

    fun setNotifyLikes(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyLikes = enabled
        }
    }

    fun setNotifyReposts(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyReposts = enabled
        }
    }

    fun setNotifyFollows(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyFollows = enabled
        }
    }

    fun setNotifyMentions(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyMentions = enabled
        }
    }

    fun setNotifyReplies(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyReplies = enabled
        }
    }

    fun setNotifyQuotes(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyQuotes = enabled
        }
    }

    fun setNotifyDirectMessages(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.notifyDirectMessages = enabled
        }
    }
}

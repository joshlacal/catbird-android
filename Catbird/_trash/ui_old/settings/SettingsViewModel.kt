package blue.catbird.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.settings.ContentLabelPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import blue.catbird.data.settings.ThreadSort
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// ---------------------------------------------------------------------------
// UI state
// ---------------------------------------------------------------------------

data class SettingsUiState(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val textSize: TextSize = TextSize.DEFAULT,
  val adultContentEnabled: Boolean = false,
  val threadSort: ThreadSort = ThreadSort.OLDEST,
  val contentLabelPrefs: Map<String, ContentLabelPref> = emptyMap(),
  val notifyLikes: Boolean = true,
  val notifyReposts: Boolean = true,
  val notifyFollows: Boolean = true,
  val notifyMentions: Boolean = true,
  val notifyReplies: Boolean = true,
  val notifyQuotes: Boolean = true,
  val notifyDirectMessages: Boolean = true,
  val hideReadReceipts: Boolean = false,
  val isSigningOut: Boolean = false,
  val showDeleteConfirmation: Boolean = false,
  val showSignOutConfirmation: Boolean = false,
)

// ---------------------------------------------------------------------------
// Events
// ---------------------------------------------------------------------------

sealed interface SettingsEvent {
  // Appearance
  data class SetTheme(val mode: ThemeMode) : SettingsEvent
  data class SetTextSize(val size: TextSize) : SettingsEvent

  // Content
  data class SetAdultContent(val enabled: Boolean) : SettingsEvent
  data class SetThreadSort(val sort: ThreadSort) : SettingsEvent
  data class SetContentLabel(val category: String, val pref: ContentLabelPref) : SettingsEvent

  // Notifications
  data class SetNotifyLikes(val enabled: Boolean) : SettingsEvent
  data class SetNotifyReposts(val enabled: Boolean) : SettingsEvent
  data class SetNotifyFollows(val enabled: Boolean) : SettingsEvent
  data class SetNotifyMentions(val enabled: Boolean) : SettingsEvent
  data class SetNotifyReplies(val enabled: Boolean) : SettingsEvent
  data class SetNotifyQuotes(val enabled: Boolean) : SettingsEvent
  data class SetNotifyDirectMessages(val enabled: Boolean) : SettingsEvent

  // Privacy
  data class SetHideReadReceipts(val hidden: Boolean) : SettingsEvent

  // Account actions
  data object SignOut : SettingsEvent
  data object ConfirmSignOut : SettingsEvent
  data object DismissSignOut : SettingsEvent
  data object ShowDeleteConfirmation : SettingsEvent
  data object DismissDeleteConfirmation : SettingsEvent
}

// ---------------------------------------------------------------------------
// ViewModel
// ---------------------------------------------------------------------------

@HiltViewModel
class SettingsViewModel @Inject constructor(
  private val settingsRepository: SettingsRepository,
  private val authRepository: AuthRepository?,
) : ViewModel() {

  private val _uiState = MutableStateFlow(loadState())
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  private val _signOutComplete = MutableStateFlow(false)
  val signOutComplete: StateFlow<Boolean> = _signOutComplete.asStateFlow()

  private fun loadState(): SettingsUiState {
    val labelPrefs = SettingsRepository.CONTENT_LABEL_CATEGORIES.associate { (key, _) ->
      key to settingsRepository.getContentLabelPref(key)
    }
    return SettingsUiState(
      themeMode = settingsRepository.themeMode,
      textSize = settingsRepository.textSize,
      adultContentEnabled = settingsRepository.adultContentEnabled,
      threadSort = settingsRepository.threadSort,
      contentLabelPrefs = labelPrefs,
      notifyLikes = settingsRepository.notifyLikes,
      notifyReposts = settingsRepository.notifyReposts,
      notifyFollows = settingsRepository.notifyFollows,
      notifyMentions = settingsRepository.notifyMentions,
      notifyReplies = settingsRepository.notifyReplies,
      notifyQuotes = settingsRepository.notifyQuotes,
      notifyDirectMessages = settingsRepository.notifyDirectMessages,
      hideReadReceipts = settingsRepository.hideReadReceipts,
    )
  }

  fun onEvent(event: SettingsEvent) {
    when (event) {
      // -- Appearance -------------------------------------------------------
      is SettingsEvent.SetTheme -> {
        settingsRepository.themeMode = event.mode
        _uiState.update { it.copy(themeMode = event.mode) }
      }

      is SettingsEvent.SetTextSize -> {
        settingsRepository.textSize = event.size
        _uiState.update { it.copy(textSize = event.size) }
      }

      // -- Content ----------------------------------------------------------
      is SettingsEvent.SetAdultContent -> {
        settingsRepository.adultContentEnabled = event.enabled
        _uiState.update { it.copy(adultContentEnabled = event.enabled) }
      }

      is SettingsEvent.SetThreadSort -> {
        settingsRepository.threadSort = event.sort
        _uiState.update { it.copy(threadSort = event.sort) }
      }

      is SettingsEvent.SetContentLabel -> {
        settingsRepository.setContentLabelPref(event.category, event.pref)
        _uiState.update {
          it.copy(contentLabelPrefs = it.contentLabelPrefs + (event.category to event.pref))
        }
      }

      // -- Notifications ----------------------------------------------------
      is SettingsEvent.SetNotifyLikes -> {
        settingsRepository.notifyLikes = event.enabled
        _uiState.update { it.copy(notifyLikes = event.enabled) }
      }

      is SettingsEvent.SetNotifyReposts -> {
        settingsRepository.notifyReposts = event.enabled
        _uiState.update { it.copy(notifyReposts = event.enabled) }
      }

      is SettingsEvent.SetNotifyFollows -> {
        settingsRepository.notifyFollows = event.enabled
        _uiState.update { it.copy(notifyFollows = event.enabled) }
      }

      is SettingsEvent.SetNotifyMentions -> {
        settingsRepository.notifyMentions = event.enabled
        _uiState.update { it.copy(notifyMentions = event.enabled) }
      }

      is SettingsEvent.SetNotifyReplies -> {
        settingsRepository.notifyReplies = event.enabled
        _uiState.update { it.copy(notifyReplies = event.enabled) }
      }

      is SettingsEvent.SetNotifyQuotes -> {
        settingsRepository.notifyQuotes = event.enabled
        _uiState.update { it.copy(notifyQuotes = event.enabled) }
      }

      is SettingsEvent.SetNotifyDirectMessages -> {
        settingsRepository.notifyDirectMessages = event.enabled
        _uiState.update { it.copy(notifyDirectMessages = event.enabled) }
      }

      // -- Privacy ----------------------------------------------------------
      is SettingsEvent.SetHideReadReceipts -> {
        settingsRepository.hideReadReceipts = event.hidden
        _uiState.update { it.copy(hideReadReceipts = event.hidden) }
      }

      // -- Account actions --------------------------------------------------
      is SettingsEvent.ConfirmSignOut -> {
        _uiState.update { it.copy(showSignOutConfirmation = true) }
      }

      is SettingsEvent.DismissSignOut -> {
        _uiState.update { it.copy(showSignOutConfirmation = false) }
      }

      is SettingsEvent.SignOut -> {
        _uiState.update { it.copy(showSignOutConfirmation = false, isSigningOut = true) }
        viewModelScope.launch {
          authRepository?.logout()
          _signOutComplete.value = true
        }
      }

      is SettingsEvent.ShowDeleteConfirmation -> {
        _uiState.update { it.copy(showDeleteConfirmation = true) }
      }

      is SettingsEvent.DismissDeleteConfirmation -> {
        _uiState.update { it.copy(showDeleteConfirmation = false) }
      }
    }
  }
}

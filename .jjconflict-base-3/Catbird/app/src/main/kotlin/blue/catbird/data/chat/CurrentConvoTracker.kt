package blue.catbird.data.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks the currently active/focused Bluesky conversation.
 * Used to suppress unread increments and FCM notifications for the open chat.
 */
@Singleton
class CurrentConvoTracker @Inject constructor() {

  private val _current = MutableStateFlow<String?>(null)
  val current: StateFlow<String?> = _current.asStateFlow()

  fun enter(convoId: String) {
    _current.value = convoId
  }

  fun leave(convoId: String) {
    if (_current.value == convoId) {
      _current.value = null
    }
  }
}

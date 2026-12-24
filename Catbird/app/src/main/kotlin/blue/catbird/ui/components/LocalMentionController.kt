package blue.catbird.ui.components

import androidx.compose.ui.text.input.TextFieldValue
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.mls.MlsSdkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Strictly-local mention state machine for encrypted MLS chats (zero network dependencies).
 */
class LocalMentionController(
    private val selfDidProvider: () -> String,
) {
    private val _state = MutableStateFlow(MentionSuggestionsState())
    val state: StateFlow<MentionSuggestionsState> = _state.asStateFlow()

    private var members: List<MentionSuggestion> = emptyList()
    private var activeToken: MentionToken? = null
    private var dismissedToken: MentionToken? = null

    fun updateMlsMembers(activeMembers: List<MemberEntity>) {
        members =
            activeMembers
                .filter { it.isActive }
                .mapNotNull { member ->
                    val handle = normalizeMentionHandle(member.handle) ?: return@mapNotNull null
                    MentionSuggestion(
                        did = MlsSdkManager.stripDidFragment(member.did),
                        handle = handle,
                        displayName = member.displayName?.takeIf { it.isNotBlank() },
                        avatarUrl = member.avatar?.takeIf { it.isNotBlank() },
                        isLocalMember = true,
                    )
                }
        val token = activeToken
        if (token != null && token != dismissedToken) {
            emitMatches(token)
        }
    }

    fun onValueChanged(value: TextFieldValue) {
        val token = detectMentionToken(value)
        when {
            token == null -> {
                dismissedToken = null
                clear()
            }
            token == dismissedToken -> clear()
            else -> {
                dismissedToken = null
                activeToken = token
                emitMatches(token)
            }
        }
    }

    fun dismiss() {
        dismissedToken = activeToken ?: _state.value.token
        clear()
    }

    fun reset() {
        dismissedToken = null
        clear()
    }

    fun clear() {
        activeToken = null
        if (_state.value != MentionSuggestionsState()) {
            _state.value = MentionSuggestionsState()
        }
    }

    private fun emitMatches(token: MentionToken) {
        val matches = filterAndRankLocalMentions(members, token.query, selfDidProvider())
        _state.value = MentionSuggestionsState(token = token, suggestions = matches, isLoading = false)
    }
}

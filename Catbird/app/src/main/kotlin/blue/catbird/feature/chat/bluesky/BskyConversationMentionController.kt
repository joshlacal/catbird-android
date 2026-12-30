package blue.catbird.feature.chat.bluesky

import androidx.compose.ui.text.input.TextFieldValue
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.ui.components.MentionSuggestion
import blue.catbird.ui.components.MentionSuggestionsState
import blue.catbird.ui.components.MentionToken
import blue.catbird.ui.components.detectMentionToken
import blue.catbird.ui.components.filterAndRankLocalMentions
import blue.catbird.ui.components.mergeMentionSuggestions
import blue.catbird.ui.components.normalizeMentionHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Manages `@mention` typeahead suggestions and selected mention DIDs for [BskyConversationViewModel].
 * Kept separate from [BskyConversationUiState] so typing `@` or updating suggestions recomposes
 * only the composer section, never the screen root or message list.
 */
internal class BskyConversationMentionController(
    private val myDid: String,
    private val membersProvider: () -> List<BlueskyProfile>,
    private val searchRepository: SearchRepository?,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(MentionSuggestionsState())
    val state: StateFlow<MentionSuggestionsState> = _state.asStateFlow()

    private var mentionSearchJob: Job? = null
    private var activeMentionToken: MentionToken? = null
    private var dismissedMentionToken: MentionToken? = null
    private val selectedMentionDids = mutableMapOf<String, String>()

    fun updateFromComposer(value: TextFieldValue) {
        val token = detectMentionToken(value)
        when {
            token == null -> {
                dismissedMentionToken = null
                clear()
            }
            token == dismissedMentionToken -> clear()
            token == activeMentionToken && _state.value.token == token -> Unit
            else -> activateMentionToken(token)
        }
    }

    fun onMentionSelected(suggestion: MentionSuggestion) {
        val normalizedHandle = normalizeMentionHandle(suggestion.handle)?.lowercase()
        if (normalizedHandle != null && suggestion.did.isNotBlank()) {
            selectedMentionDids[normalizedHandle] = suggestion.did
        }
        dismissedMentionToken = null
        clear()
    }

    fun dismiss() {
        dismissedMentionToken = activeMentionToken ?: _state.value.token
        clear()
    }

    fun refreshLocalIfActive() {
        val token = activeMentionToken ?: return
        if (token == dismissedMentionToken) return
        val localMatches = filterAndRankLocalMentions(localMentionCandidates(membersProvider()), token.query, myDid)
        _state.update { current ->
            if (current.token != token) {
                current
            } else {
                val existingRemote = current.suggestions.filter { !it.isLocalMember }
                current.copy(suggestions = mergeMentionSuggestions(localMatches, existingRemote))
            }
        }
    }

    fun resolveKnownMentionDids(): Map<String, String> =
        buildMap {
            for (member in membersProvider()) {
                val handle = normalizeMentionHandle(member.handle)?.lowercase() ?: continue
                if (member.did.isNotBlank()) put(handle, member.did)
            }
            putAll(selectedMentionDids)
        }

    fun resetAfterSend() {
        selectedMentionDids.clear()
        dismissedMentionToken = null
        clear()
    }

    fun clear() {
        mentionSearchJob?.cancel()
        mentionSearchJob = null
        activeMentionToken = null
        if (_state.value != MentionSuggestionsState()) {
            _state.value = MentionSuggestionsState()
        }
    }

    private fun activateMentionToken(token: MentionToken) {
        dismissedMentionToken = null
        activeMentionToken = token
        mentionSearchJob?.cancel()

        val localMatches = filterAndRankLocalMentions(localMentionCandidates(membersProvider()), token.query, myDid)
        val repo = searchRepository
        if (token.query.isEmpty() || repo == null) {
            _state.value = MentionSuggestionsState(token = token, suggestions = localMatches, isLoading = false)
        } else {
            _state.value = MentionSuggestionsState(token = token, suggestions = localMatches, isLoading = true)
            launchRemoteMentionSearch(token, repo)
        }
    }

    private fun launchRemoteMentionSearch(
        token: MentionToken,
        repo: SearchRepository,
    ) {
        mentionSearchJob =
            scope.launch {
                delay(BskyConversationViewModel.MENTION_SEARCH_DEBOUNCE_MS)
                if (activeMentionToken != token) return@launch
                repo.searchActorsTypeahead(query = token.query, limit = BskyConversationViewModel.MENTION_REMOTE_LIMIT).fold(
                    onSuccess = { remoteProfiles ->
                        if (activeMentionToken != token) return@fold
                        val latestLocal =
                            filterAndRankLocalMentions(localMentionCandidates(membersProvider()), token.query, myDid)
                        val remoteSuggestions =
                            remoteProfiles.mapNotNull { profile ->
                                val handle = normalizeMentionHandle(profile.handle) ?: return@mapNotNull null
                                MentionSuggestion(
                                    did = profile.did,
                                    handle = handle,
                                    displayName = profile.displayName?.takeIf { it.isNotBlank() },
                                    avatarUrl = profile.avatarUrl?.takeIf { it.isNotBlank() },
                                    isLocalMember = false,
                                )
                            }
                        _state.value =
                            MentionSuggestionsState(
                                token = token,
                                suggestions = mergeMentionSuggestions(latestLocal, remoteSuggestions),
                                isLoading = false,
                            )
                    },
                    onFailure = { err ->
                        Timber.w(err, "Mention typeahead search failed for query=%s", token.query)
                        if (activeMentionToken != token) return@fold
                        val latestLocal =
                            filterAndRankLocalMentions(localMentionCandidates(membersProvider()), token.query, myDid)
                        _state.value =
                            MentionSuggestionsState(
                                token = token,
                                suggestions = latestLocal,
                                isLoading = false,
                            )
                    },
                )
            }
    }
}

private fun localMentionCandidates(members: List<BlueskyProfile>): List<MentionSuggestion> =
    members.mapNotNull { profile ->
        val handle = normalizeMentionHandle(profile.handle) ?: return@mapNotNull null
        MentionSuggestion(
            did = profile.did,
            handle = handle,
            displayName = profile.displayName?.takeIf { it.isNotBlank() },
            avatarUrl = profile.avatarUrl?.takeIf { it.isNotBlank() },
            isLocalMember = true,
        )
    }

package blue.catbird.feature.chat.bluesky

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.chat.BskyConvoSession
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.chat.TypingIndicatorManager
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.chat.components.ChatMessageTranslationController
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.translation.TranslationService
import blue.catbird.ui.components.MentionSuggestion
import blue.catbird.ui.components.MentionSuggestionsState
import blue.catbird.ui.components.MentionToken
import blue.catbird.ui.components.detectMentionToken
import blue.catbird.ui.components.filterAndRankLocalMentions
import blue.catbird.ui.components.mergeMentionSuggestions
import blue.catbird.ui.components.normalizeMentionHandle
import blue.catbird.util.Graphemes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class BskyConversationUiState(
    val conversationName: String = "",
    val messages: List<BlueskyMessage> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    val isGroup: Boolean = false,
    val memberCount: Int = 0,
    val conversationId: String = "",
    val isMuted: Boolean = false,
    val didLeave: Boolean = false,
    val hasMore: Boolean = false,
    val members: List<BlueskyProfile> = emptyList(),
    val replyTarget: BlueskyMessage? = null,
    val isRequest: Boolean = false,
    val blockedByMe: Boolean = false,
    val blockedMe: Boolean = false,
    val blockUri: String? = null,
    val sendFailure: BskyConvoSession.SendFailure = BskyConvoSession.SendFailure.NONE,
    val busError: Boolean = false,
    val historyError: Boolean = false,
    val stagedEmbed: EmbeddedPostPreview? = null,
    val isResolvingEmbed: Boolean = false,
    val snackbarMessage: String? = null,
    val otherMemberDid: String? = null,
    val typingState: TypingIndicatorState = TypingIndicatorState.None,
)

// Pre-existing large ViewModel; message translation is delegated to ChatMessageTranslationController.
@Suppress("LargeClass")
@HiltViewModel
class BskyConversationViewModel
    @Inject
    constructor(
        private val repository: BlueskyConversationRepository,
        private val profileRepository: ProfileRepository,
        private val postLookupRepository: PostLookupRepository,
        private val chatEventBus: ChatEventBus,
        private val draftStore: MessageDraftStore,
        private val currentConvoTracker: CurrentConvoTracker,
        private val atProtoClient: ATProtoClient,
        private val savedStateHandle: SavedStateHandle,
        private val typingIndicatorManager: TypingIndicatorManager? = null,
        private val searchRepository: SearchRepository? = null,
        private val translationService: TranslationService? = null,
    ) : ViewModel() {
        companion object {
            private const val KEY_DRAFT_TEXT = "draft_text"
            private const val KEY_REPLY_TARGET_ID = "reply_target_id"
            private const val KEY_STAGED_EMBED_URI = "staged_embed_uri"
            internal const val MENTION_SEARCH_DEBOUNCE_MS = 200L
            internal const val MENTION_REMOTE_LIMIT = 8
        }

        val convoId: String = savedStateHandle.get<String>("convoId") ?: ""

        private val pendingEmbedUri: String? = savedStateHandle.get<String>("pendingEmbedUri")

        private val myDid: String = atProtoClient.getDid().orEmpty()

        val session =
            BskyConvoSession(
                convoId = convoId,
                myDid = myDid,
                repo = repository,
                bus = chatEventBus,
                scope = viewModelScope,
            )

        private val _uiState = MutableStateFlow(BskyConversationUiState(conversationId = convoId))
        val uiState: StateFlow<BskyConversationUiState> = _uiState.asStateFlow()

        /**
         * Kept separate from [uiState] so typing `@` or updating mention suggestions recomposes
         * only the composer section, never the screen root or message list.
         */
        private val _mentionState = MutableStateFlow(MentionSuggestionsState())
        val mentionState: StateFlow<MentionSuggestionsState> = _mentionState.asStateFlow()

        private var embedResolutionJob: Job? = null
        private var dismissedEmbedUri: String? = null
        private var mentionSearchJob: Job? = null
        private var activeMentionToken: MentionToken? = null
        private var dismissedMentionToken: MentionToken? = null
        private var lastComposerText: String = ""
        private val selectedMentionDids = mutableMapOf<String, String>()
        private val translationController =
            ChatMessageTranslationController(
                keyPrefix = "bsky_dm",
                accountDid = myDid,
                conversationId = convoId,
                translationService = translationService,
                scope = viewModelScope,
            )

        init {
            session.init()
            observeSession()

            val restoredDraft: String? = savedStateHandle["draft_$convoId"] ?: savedStateHandle[KEY_DRAFT_TEXT]
            if (!restoredDraft.isNullOrBlank()) {
                draftStore.set(convoId, restoredDraft)
            }

            applyPendingTextDraft(convoId, savedStateHandle, draftStore)?.let { merged ->
                lastComposerText = merged
            }

            val restoredEmbedUri: String? = savedStateHandle[KEY_STAGED_EMBED_URI] ?: pendingEmbedUri
            // If a pendingEmbedUri or restoredEmbedUri was passed/restored, stage it immediately
            if (!restoredEmbedUri.isNullOrBlank()) {
                resolveEmbedUri(restoredEmbedUri)
            }
        }

        private fun observeSession() {
            viewModelScope.launch {
                typingIndicatorManager?.observeTypingUsers(convoId)?.collect { dids ->
                    val nameResolver: (String) -> String = { did ->
                        val member = _uiState.value.members.firstOrNull { it.did == did }
                        member?.effectiveDisplayName ?: did.takeLast(12)
                    }
                    val state = TypingIndicatorManager.formatTypingState(dids, nameResolver)
                    _uiState.update { it.copy(typingState = state) }
                }
            }

            viewModelScope.launch {
                session.state.collect { sessionState ->
                    val convo = sessionState.convo
                    val otherMember = convo?.primaryPartner(myDid)
                    val isRequest = convo?.status == "request"

                    val restoredReplyTargetId: String? = savedStateHandle[KEY_REPLY_TARGET_ID]
                    val resolvedReplyTarget =
                        if (_uiState.value.replyTarget == null && restoredReplyTargetId != null) {
                            sessionState.items.firstOrNull { it.id == restoredReplyTargetId }
                        } else {
                            _uiState.value.replyTarget
                        }

                    if (sessionState.items.isNotEmpty() || (!sessionState.isLoading && sessionState.initError == null)) {
                        translationController.syncActiveMessages(activeTranslatableBskyTexts(sessionState.items))
                    }

                    _uiState.update { current ->
                        current.copy(
                            conversationName = convo?.displayName(myDid) ?: current.conversationName,
                            messages = sessionState.items,
                            replyTarget = resolvedReplyTarget,
                            isLoading = sessionState.isLoading,
                            isLoadingMore = sessionState.isLoadingMore,
                            hasMore = sessionState.hasMore,
                            isMuted = convo?.muted ?: false,
                            members = convo?.members ?: current.members,
                            isGroup = (convo?.members?.size ?: 0) > 2,
                            memberCount = convo?.members?.size ?: 0,
                            isRequest = isRequest,
                            sendFailure = sessionState.sendFailure,
                            busError = sessionState.busError,
                            historyError = sessionState.historyError,
                            error = sessionState.initError,
                            snackbarMessage = sessionState.snackbarMessage,
                            otherMemberDid = otherMember?.did,
                        )
                    }

                    // Refresh active local mention suggestions if conversation members loaded/changed.
                    refreshLocalMentionSuggestionsIfActive()

                    // Check profile viewer blocking state for direct conversation
                    if (otherMember != null && !_uiState.value.isGroup) {
                        loadViewerRelationship(otherMember.did)
                    }
                }
            }
        }

        private fun loadViewerRelationship(otherDid: String) {
            viewModelScope.launch {
                profileRepository.getProfile(otherDid).onSuccess { profile ->
                    _uiState.update {
                        it.copy(
                            blockedByMe = profile.isBlocked,
                            blockUri = profile.blockUri,
                            blockedMe = profile.viewer.blockedBy,
                        )
                    }
                }
            }
        }

        fun resume() {
            currentConvoTracker.enter(convoId)
            session.resume()
        }

        fun background(currentText: String) {
            currentConvoTracker.leave(convoId)
            savedStateHandle["draft_$convoId"] = currentText
            savedStateHandle[KEY_DRAFT_TEXT] = currentText
            draftStore.set(convoId, currentText)
            typingIndicatorManager?.onLocalMessageSent { }
            clearMentionSuggestions()
            session.background()
        }

        fun getDraft(): String = savedStateHandle["draft_$convoId"] ?: savedStateHandle[KEY_DRAFT_TEXT] ?: draftStore.get(convoId)

        fun onComposerTextChanged(text: String) {
            onComposerValueChanged(TextFieldValue(text = text, selection = TextRange(text.length)))
        }

        fun onComposerValueChanged(value: TextFieldValue) {
            val text = value.text
            if (text != lastComposerText) {
                lastComposerText = text
                persistComposerText(text)
            }
            updateMentionSuggestions(detectMentionToken(value))
        }

        fun onMentionSelected(
            suggestion: MentionSuggestion,
            updatedValue: TextFieldValue,
        ) {
            val normalizedHandle = normalizeMentionHandle(suggestion.handle)?.lowercase()
            if (normalizedHandle != null && suggestion.did.isNotBlank()) {
                selectedMentionDids[normalizedHandle] = suggestion.did
            }
            dismissedMentionToken = null
            clearMentionSuggestions()
            if (updatedValue.text != lastComposerText) {
                lastComposerText = updatedValue.text
                persistComposerText(updatedValue.text)
            }
        }

        fun dismissMentions() {
            dismissedMentionToken = activeMentionToken ?: _mentionState.value.token
            clearMentionSuggestions()
        }

        private fun persistComposerText(text: String) {
            savedStateHandle["draft_$convoId"] = text
            savedStateHandle[KEY_DRAFT_TEXT] = text
            draftStore.set(convoId, text)
            typingIndicatorManager?.onLocalUserTyping(convoId, text) { }

            if (_uiState.value.stagedEmbed != null) return

            val detectedUri = MessageEmbedDetector.detectPostUri(text)
            if (detectedUri != null && detectedUri != dismissedEmbedUri) {
                resolveEmbedUri(detectedUri)
            }
        }

        private fun localMentionCandidates(): List<MentionSuggestion> =
            _uiState.value.members.mapNotNull { profile ->
                val handle = normalizeMentionHandle(profile.handle) ?: return@mapNotNull null
                MentionSuggestion(
                    did = profile.did,
                    handle = handle,
                    displayName = profile.displayName?.takeIf { it.isNotBlank() },
                    avatarUrl = profile.avatarUrl?.takeIf { it.isNotBlank() },
                    isLocalMember = true,
                )
            }

        private fun refreshLocalMentionSuggestionsIfActive() {
            val token = activeMentionToken ?: return
            if (token == dismissedMentionToken) return
            val localMatches = filterAndRankLocalMentions(localMentionCandidates(), token.query, myDid)
            _mentionState.update { current ->
                if (current.token != token) {
                    current
                } else {
                    val existingRemote = current.suggestions.filter { !it.isLocalMember }
                    current.copy(suggestions = mergeMentionSuggestions(localMatches, existingRemote))
                }
            }
        }

        private fun updateMentionSuggestions(token: MentionToken?) {
            when {
                token == null -> {
                    dismissedMentionToken = null
                    clearMentionSuggestions()
                }
                token == dismissedMentionToken -> clearMentionSuggestions()
                token == activeMentionToken && _mentionState.value.token == token -> Unit
                else -> activateMentionToken(token)
            }
        }

        private fun activateMentionToken(token: MentionToken) {
            dismissedMentionToken = null
            activeMentionToken = token
            mentionSearchJob?.cancel()

            val localMatches = filterAndRankLocalMentions(localMentionCandidates(), token.query, myDid)
            val repo = searchRepository
            if (token.query.isEmpty() || repo == null) {
                _mentionState.value = MentionSuggestionsState(token = token, suggestions = localMatches, isLoading = false)
            } else {
                _mentionState.value = MentionSuggestionsState(token = token, suggestions = localMatches, isLoading = true)
                launchRemoteMentionSearch(token, repo)
            }
        }

        private fun launchRemoteMentionSearch(
            token: MentionToken,
            repo: SearchRepository,
        ) {
            mentionSearchJob =
                viewModelScope.launch {
                    delay(MENTION_SEARCH_DEBOUNCE_MS)
                    if (activeMentionToken != token) return@launch
                    repo.searchActorsTypeahead(query = token.query, limit = MENTION_REMOTE_LIMIT).fold(
                        onSuccess = { remoteProfiles ->
                            if (activeMentionToken != token) return@fold
                            val latestLocal = filterAndRankLocalMentions(localMentionCandidates(), token.query, myDid)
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
                            _mentionState.value =
                                MentionSuggestionsState(
                                    token = token,
                                    suggestions = mergeMentionSuggestions(latestLocal, remoteSuggestions),
                                    isLoading = false,
                                )
                        },
                        onFailure = { err ->
                            Timber.w(err, "Mention typeahead search failed for query=%s", token.query)
                            if (activeMentionToken != token) return@fold
                            val latestLocal = filterAndRankLocalMentions(localMentionCandidates(), token.query, myDid)
                            _mentionState.value =
                                MentionSuggestionsState(
                                    token = token,
                                    suggestions = latestLocal,
                                    isLoading = false,
                                )
                        },
                    )
                }
        }

        private fun clearMentionSuggestions() {
            mentionSearchJob?.cancel()
            mentionSearchJob = null
            activeMentionToken = null
            if (_mentionState.value != MentionSuggestionsState()) {
                _mentionState.value = MentionSuggestionsState()
            }
        }

        private fun resolveEmbedUri(uri: String) {
            savedStateHandle[KEY_STAGED_EMBED_URI] = uri
            embedResolutionJob?.cancel()
            embedResolutionJob =
                viewModelScope.launch {
                    delay(300L) // debounce
                    _uiState.update { it.copy(isResolvingEmbed = true) }
                    postLookupRepository.getPost(uri).fold(
                        onSuccess = { preview ->
                            _uiState.update {
                                it.copy(
                                    stagedEmbed = preview,
                                    isResolvingEmbed = false,
                                )
                            }
                        },
                        onFailure = { err ->
                            Timber.w(err, "Failed to resolve embed for $uri")
                            _uiState.update { it.copy(isResolvingEmbed = false) }
                        },
                    )
                }
        }

        fun clearStagedEmbed() {
            savedStateHandle.remove<String>(KEY_STAGED_EMBED_URI)
            dismissedEmbedUri = _uiState.value.stagedEmbed?.uri
            _uiState.update { it.copy(stagedEmbed = null) }
        }

        fun sendMessage(text: String) {
            val message = BlueskyMessageText(text)
            val embed =
                _uiState.value.stagedEmbed?.let {
                    BlueskyEmbedInput(postUri = it.uri, postCid = it.cid)
                }
            if (!message.canSend(embed != null)) return

            val replyToId = _uiState.value.replyTarget?.id
            val knownMentionDids =
                buildMap {
                    for (member in _uiState.value.members) {
                        val handle = normalizeMentionHandle(member.handle)?.lowercase() ?: continue
                        if (member.did.isNotBlank()) put(handle, member.did)
                    }
                    putAll(selectedMentionDids)
                }
            session.send(message.value, replyToId, embed, knownMentionDids)
            typingIndicatorManager?.onLocalMessageSent { }

            savedStateHandle.remove<String>("draft_$convoId")
            savedStateHandle.remove<String>(KEY_DRAFT_TEXT)
            savedStateHandle.remove<String>(KEY_REPLY_TARGET_ID)
            savedStateHandle.remove<String>(KEY_STAGED_EMBED_URI)
            draftStore.clear(convoId)
            dismissedEmbedUri = null
            selectedMentionDids.clear()
            lastComposerText = ""
            dismissedMentionToken = null
            clearMentionSuggestions()
            _uiState.update {
                it.copy(
                    replyTarget = null,
                    stagedEmbed = null,
                )
            }
        }

        fun retryFailedSends() {
            session.retryFailedSends()
        }

        fun retryMessage(messageId: String) {
            session.retryMessage(messageId)
        }

        fun retryBus() {
            chatEventBus.retry()
        }

        fun deleteMessage(messageId: String) {
            session.deleteForSelf(messageId)
        }

        fun loadMore() {
            session.loadMore()
        }

        fun setReplyTarget(message: BlueskyMessage) {
            if (message.isDeleted || message.isPending) return
            savedStateHandle[KEY_REPLY_TARGET_ID] = message.id
            _uiState.update { it.copy(replyTarget = message) }
        }

        fun clearReplyTarget() {
            savedStateHandle.remove<String>(KEY_REPLY_TARGET_ID)
            _uiState.update { it.copy(replyTarget = null) }
        }

        fun addReaction(
            messageId: String,
            value: String,
        ) {
            session.addReaction(messageId, value)
        }

        fun removeReaction(
            messageId: String,
            value: String,
        ) {
            session.removeReaction(messageId, value)
        }

        fun toggleReaction(
            messageId: String,
            value: String,
        ) {
            session.toggleReaction(messageId, value)
        }

        fun accept() {
            session.markAccepted()
            viewModelScope.launch {
                repository.acceptConversation(convoId).onFailure { err ->
                    Timber.e(err, "Failed to accept conversation $convoId")
                    _uiState.update { it.copy(error = "Failed to accept conversation") }
                }
            }
        }

        fun reject() {
            viewModelScope.launch {
                repository.leaveConversation(convoId).fold(
                    onSuccess = {
                        session.dispose()
                        _uiState.update { it.copy(didLeave = true) }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to reject conversation $convoId")
                        _uiState.update { it.copy(error = "Failed to reject conversation") }
                    },
                )
            }
        }

        fun blockAndReject() {
            val otherDid = _uiState.value.otherMemberDid ?: return
            val alreadyBlocked = _uiState.value.blockedByMe

            viewModelScope.launch {
                if (!alreadyBlocked) {
                    val blockResult = profileRepository.blockUser(otherDid)
                    if (blockResult.isFailure) {
                        val err = blockResult.exceptionOrNull()
                        Timber.e(err, "Failed to block user $otherDid")
                        _uiState.update { it.copy(error = "Failed to block user") }
                        return@launch
                    }
                    _uiState.update { it.copy(blockedByMe = true, blockUri = blockResult.getOrNull()) }
                }

                repository.leaveConversation(convoId).fold(
                    onSuccess = {
                        session.dispose()
                        _uiState.update { it.copy(didLeave = true) }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to reject conversation $convoId")
                        _uiState.update { it.copy(error = "Failed to reject conversation") }
                    },
                )
            }
        }

        fun toggleBlockOtherMember() {
            val otherDid = _uiState.value.otherMemberDid ?: return
            val currentBlocked = _uiState.value.blockedByMe
            val blockUri = _uiState.value.blockUri

            viewModelScope.launch {
                if (currentBlocked && blockUri != null) {
                    profileRepository.unblockUser(blockUri).fold(
                        onSuccess = {
                            _uiState.update {
                                it.copy(
                                    blockedByMe = false,
                                    blockUri = null,
                                    snackbarMessage = "Account unblocked",
                                )
                            }
                        },
                        onFailure = { err ->
                            Timber.e(err, "Failed to unblock user $otherDid")
                            _uiState.update {
                                it.copy(
                                    error = "Failed to unblock user",
                                    snackbarMessage = "Failed to unblock user",
                                )
                            }
                        },
                    )
                } else if (!currentBlocked) {
                    profileRepository.blockUser(otherDid).fold(
                        onSuccess = { uri ->
                            _uiState.update {
                                it.copy(
                                    blockedByMe = true,
                                    blockUri = uri,
                                    snackbarMessage = "Account blocked",
                                )
                            }
                        },
                        onFailure = { err ->
                            Timber.e(err, "Failed to block user $otherDid")
                            _uiState.update {
                                it.copy(
                                    error = "Failed to block user",
                                    snackbarMessage = "Failed to block user",
                                )
                            }
                        },
                    )
                }
            }
        }

        fun blockReportedSender(reportedSenderDid: String?) {
            val targetDid =
                resolveBlockableReportedPartnerDid(
                    reportedSenderDid = reportedSenderDid,
                    myDid = myDid,
                    uiState = _uiState.value,
                ) ?: return

            viewModelScope.launch {
                profileRepository.blockUser(targetDid).fold(
                    onSuccess = { uri ->
                        _uiState.update {
                            it.copy(
                                blockedByMe = true,
                                blockUri = uri,
                                snackbarMessage = "Account blocked",
                            )
                        }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to block user $targetDid")
                        _uiState.update {
                            it.copy(
                                error = "Failed to block user",
                                snackbarMessage = "Failed to block user",
                            )
                        }
                    },
                )
            }
        }

        fun resolveConversationReportTarget(): ConversationReportTarget =
            resolveConversationReportTarget(
                convoId = convoId,
                myDid = myDid,
                messages = _uiState.value.messages,
                isGroup = _uiState.value.isGroup,
                otherMemberDid = _uiState.value.otherMemberDid,
                members = _uiState.value.members,
            )

        fun resolveConversationReportSubject(): ReportSubject.ConvoMessage? =
            (resolveConversationReportTarget() as? ConversationReportTarget.Resolved)?.subject

        fun toggleMute() {
            val currentMuted = _uiState.value.isMuted
            viewModelScope.launch {
                val result =
                    if (currentMuted) {
                        repository.unmuteConversation(convoId)
                    } else {
                        repository.muteConversation(convoId)
                    }

                result.fold(
                    onSuccess = {
                        _uiState.update { it.copy(isMuted = !currentMuted) }
                    },
                    onFailure = { throwable ->
                        Timber.e(throwable, "Failed to toggle mute state")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = throwable,
                                fallbackTitle = "Couldn't update mute setting",
                                fallbackMessage = "We couldn't update mute settings right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(error = mapped.message)
                        }
                    },
                )
            }
        }

        fun leaveConversation() {
            viewModelScope.launch {
                repository.leaveConversation(convoId).fold(
                    onSuccess = {
                        session.dispose()
                        _uiState.update { it.copy(didLeave = true) }
                    },
                    onFailure = { throwable ->
                        Timber.e(throwable, "Failed to leave conversation")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = throwable,
                                fallbackTitle = "Couldn't leave conversation",
                                fallbackMessage = "We couldn't leave this conversation right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(error = mapped.message)
                        }
                    },
                )
            }
        }

        fun clearSnackbar() {
            session.clearSnackbar()
            _uiState.update { it.copy(snackbarMessage = null) }
        }

        fun clearError() {
            _uiState.update { it.copy(error = null) }
        }

        fun observeMessageTranslation(messageId: String): Flow<TranslationService.TranslationState> =
            translationController.observe(messageId)

        fun translateMessage(
            messageId: String,
            text: String,
        ) = translationController.translate(messageId, text)

        fun clearMessageTranslation(messageId: String) = translationController.clear(messageId)

        override fun onCleared() {
            super.onCleared()
            translationController.dispose()
            clearMentionSuggestions()
            typingIndicatorManager?.clearConversation(convoId)
            session.dispose()
        }
    }

/** Wire limits from chat.bsky.convo.defs#messageInput, applied to the text sent. */
internal class BlueskyMessageText(
    draft: String,
) {
    val value = draft.trim()
    val graphemes = Graphemes.count(value)
    val exceedsByteLimit = value.toByteArray(Charsets.UTF_8).size > MAX_BYTES
    val exceedsLimit = exceedsByteLimit || graphemes > MAX_GRAPHEMES

    fun canSend(hasEmbed: Boolean): Boolean = !exceedsLimit && (value.isNotEmpty() || hasEmbed)

    companion object {
        const val MAX_GRAPHEMES = 1000
        const val MAX_BYTES = 10_000
    }
}

private fun activeTranslatableBskyTexts(items: List<BlueskyMessage>): Map<String, String> =
    buildMap {
        for (message in items) {
            if (!message.isDeleted && message.text.isNotBlank()) {
                put(message.id, message.text)
            }
        }
    }

sealed interface ConversationReportTarget {
    data class Resolved(
        val subject: ReportSubject.ConvoMessage,
    ) : ConversationReportTarget

    data object SelectMessage : ConversationReportTarget

    data object NoTarget : ConversationReportTarget
}

internal fun resolveConversationReportTarget(
    convoId: String,
    myDid: String,
    messages: List<BlueskyMessage>,
    isGroup: Boolean,
    otherMemberDid: String?,
    members: List<BlueskyProfile>,
): ConversationReportTarget {
    val nonSelfMemberDids = extractNonSelfMemberDids(members, myDid)
    val reportableMessages = messages.filter { msg -> isReportableOtherMessage(msg, myDid) }
    val confirmedPartnerDid = resolveConfirmedOneToOnePartner(isGroup, nonSelfMemberDids, otherMemberDid)
    val hasDisagreeingSender =
        confirmedPartnerDid != null && reportableMessages.any { it.senderDid != confirmedPartnerDid }

    return when {
        convoId.isBlank() -> ConversationReportTarget.NoTarget
        isGroup || nonSelfMemberDids.size > 1 || hasDisagreeingSender -> ConversationReportTarget.SelectMessage
        confirmedPartnerDid == null ->
            if (reportableMessages.isNotEmpty() || nonSelfMemberDids.isNotEmpty()) {
                ConversationReportTarget.SelectMessage
            } else {
                ConversationReportTarget.NoTarget
            }
        else ->
            ConversationReportTarget.Resolved(
                ReportSubject.ConvoMessage(
                    convoId = convoId,
                    messageId = reportableMessages.lastOrNull()?.id.orEmpty(),
                    senderDid = confirmedPartnerDid,
                ),
            )
    }
}

internal fun resolveBlockableReportedPartnerDid(
    reportedSenderDid: String?,
    myDid: String,
    uiState: BskyConversationUiState,
): String? {
    val normalizedSenderDid = reportedSenderDid?.takeIf { it.isNotBlank() }
    val isAlreadyBlocked = uiState.blockedByMe || !uiState.blockUri.isNullOrBlank()
    return if (normalizedSenderDid == null || isAlreadyBlocked) {
        null
    } else {
        val nonSelfMemberDids = extractNonSelfMemberDids(uiState.members, myDid)
        val confirmedPartnerDid =
            resolveConfirmedOneToOnePartner(
                isGroup = uiState.isGroup,
                nonSelfMemberDids = nonSelfMemberDids,
                otherMemberDid = uiState.otherMemberDid,
            )
        confirmedPartnerDid?.takeIf { it == normalizedSenderDid }
    }
}

private fun extractNonSelfMemberDids(
    members: List<BlueskyProfile>,
    myDid: String,
): List<String> =
    members
        .asSequence()
        .map { it.did }
        .filter { it.isNotBlank() && it != myDid }
        .distinct()
        .toList()

internal fun resolveConversationReportSubject(
    convoId: String,
    myDid: String,
    messages: List<BlueskyMessage>,
    isGroup: Boolean,
    otherMemberDid: String?,
    members: List<BlueskyProfile>,
): ReportSubject.ConvoMessage? =
    (
        resolveConversationReportTarget(
            convoId = convoId,
            myDid = myDid,
            messages = messages,
            isGroup = isGroup,
            otherMemberDid = otherMemberDid,
            members = members,
        ) as? ConversationReportTarget.Resolved
    )?.subject

private fun resolveConfirmedOneToOnePartner(
    isGroup: Boolean,
    nonSelfMemberDids: List<String>,
    otherMemberDid: String?,
): String? {
    val rosterPartnerDid = nonSelfMemberDids.singleOrNull()
    val normalizedOtherDid = otherMemberDid?.takeIf { it.isNotBlank() }
    val partnerMatchesRoster = normalizedOtherDid == null || normalizedOtherDid == rosterPartnerDid
    return if (!isGroup && rosterPartnerDid != null && partnerMatchesRoster) {
        rosterPartnerDid
    } else {
        null
    }
}

private fun isReportableOtherMessage(
    msg: BlueskyMessage,
    myDid: String,
): Boolean {
    val isFromOther = !msg.isFromMe && msg.senderDid != myDid
    val isDelivered = !msg.isDeleted && !msg.isPending
    val hasIds = msg.id.isNotBlank() && msg.senderDid.isNotBlank()
    return isFromOther && isDelivered && hasIds
}

private const val KEY_DRAFT_TEXT_TOP = "draft_text"
private const val KEY_PENDING_TEXT_CONSUMED = "pending_text_consumed"

private fun applyPendingTextDraft(
    convoId: String,
    savedStateHandle: SavedStateHandle,
    draftStore: MessageDraftStore,
): String? {
    val pendingText: String? = savedStateHandle.get<String>("pendingText")
    val consumed: Boolean = savedStateHandle.get<Boolean>(KEY_PENDING_TEXT_CONSUMED) ?: false
    if (pendingText.isNullOrBlank() || consumed) return null

    val existingDraft = draftStore.get(convoId)
    val mergedDraft =
        when {
            existingDraft.isBlank() -> pendingText
            existingDraft.endsWith("\n") -> "$existingDraft$pendingText"
            else -> "$existingDraft\n$pendingText"
        }
    draftStore.set(convoId, mergedDraft)
    savedStateHandle["draft_$convoId"] = mergedDraft
    savedStateHandle[KEY_DRAFT_TEXT_TOP] = mergedDraft
    savedStateHandle[KEY_PENDING_TEXT_CONSUMED] = true
    return mergedDraft
}

package blue.catbird.feature.chat.bluesky

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.chat.BskyConvoSession
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.PostLookupRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.text.BreakIterator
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
    val graphemeCount: Int = 0,
)

@HiltViewModel
class BskyConversationViewModel @Inject constructor(
    private val repository: BlueskyConversationRepository,
    private val moderationRepository: ModerationRepository,
    private val profileRepository: ProfileRepository,
    private val postLookupRepository: PostLookupRepository,
    private val chatEventBus: ChatEventBus,
    private val draftStore: MessageDraftStore,
    private val currentConvoTracker: CurrentConvoTracker,
    private val atProtoClient: ATProtoClient,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val convoId: String = savedStateHandle.get<String>("convoId")
        ?: throw IllegalArgumentException("convoId is required")

    private val pendingEmbedUri: String? = savedStateHandle.get<String>("pendingEmbedUri")

    private val myDid: String = atProtoClient.getDid().orEmpty()

    val session = BskyConvoSession(
        convoId = convoId,
        myDid = myDid,
        repo = repository,
        bus = chatEventBus,
        scope = viewModelScope,
    )

    private val _uiState = MutableStateFlow(BskyConversationUiState(conversationId = convoId))
    val uiState: StateFlow<BskyConversationUiState> = _uiState.asStateFlow()

    private var embedResolutionJob: Job? = null
    private var dismissedEmbedUri: String? = null

    init {
        session.init()
        observeSession()

        // If a pendingEmbedUri was passed in via nav argument, stage it immediately
        if (!pendingEmbedUri.isNullOrBlank()) {
            resolveEmbedUri(pendingEmbedUri)
        }
    }

    private fun observeSession() {
        viewModelScope.launch {
            session.state.collect { sessionState ->
                val convo = sessionState.convo
                val otherMember = convo?.members?.firstOrNull { it.did != myDid }
                val isRequest = convo?.status == "request"

                _uiState.update { current ->
                    current.copy(
                        conversationName = convo?.displayName(myDid) ?: current.conversationName,
                        messages = sessionState.items,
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
                        blockedMe = false, // profile basic info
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
        draftStore.set(convoId, currentText)
        session.background()
    }

    fun getDraft(): String = draftStore.get(convoId)

    fun onComposerTextChanged(text: String) {
        val count = countGraphemes(text)
        _uiState.update { it.copy(graphemeCount = count) }

        if (_uiState.value.stagedEmbed != null) return

        val detectedUri = MessageEmbedDetector.detectPostUri(text)
        if (detectedUri != null && detectedUri != dismissedEmbedUri) {
            resolveEmbedUri(detectedUri)
        }
    }

    private fun resolveEmbedUri(uri: String) {
        embedResolutionJob?.cancel()
        embedResolutionJob = viewModelScope.launch {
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
                }
            )
        }
    }

    fun clearStagedEmbed() {
        dismissedEmbedUri = _uiState.value.stagedEmbed?.uri
        _uiState.update { it.copy(stagedEmbed = null) }
    }

    fun sendMessage(text: String) {
        if (countGraphemes(text) > 1000) return
        val embed = _uiState.value.stagedEmbed?.let {
            BlueskyEmbedInput(postUri = it.uri, postCid = it.cid)
        }
        if (text.isBlank() && embed == null) return

        val replyToId = _uiState.value.replyTarget?.id
        session.send(text, replyToId, embed)

        draftStore.clear(convoId)
        dismissedEmbedUri = null
        _uiState.update {
            it.copy(
                replyTarget = null,
                stagedEmbed = null,
                graphemeCount = 0,
            )
        }
    }

    fun retryFailedSends() {
        session.retryFailedSends()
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
        _uiState.update { it.copy(replyTarget = message) }
    }

    fun clearReplyTarget() {
        _uiState.update { it.copy(replyTarget = null) }
    }

    fun addReaction(messageId: String, value: String) {
        session.addReaction(messageId, value)
    }

    fun removeReaction(messageId: String, value: String) {
        session.removeReaction(messageId, value)
    }

    fun toggleReaction(messageId: String, value: String) {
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
                }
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
                        _uiState.update { it.copy(blockedByMe = false, blockUri = null) }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to unblock user $otherDid")
                        _uiState.update { it.copy(error = "Failed to unblock user") }
                    }
                )
            } else if (!currentBlocked) {
                profileRepository.blockUser(otherDid).fold(
                    onSuccess = { uri ->
                        _uiState.update { it.copy(blockedByMe = true, blockUri = uri) }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to block user $otherDid")
                        _uiState.update { it.copy(error = "Failed to block user") }
                    }
                )
            }
        }
    }

    fun reportMessage(messageId: String, reasonType: String, details: String?) {
        val msg = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
        viewModelScope.launch {
            moderationRepository.createReport(
                reasonType = reasonType,
                subject = ReportSubject.ChatMessage(
                    did = msg.senderDid,
                    convoId = convoId,
                    messageId = messageId,
                ),
                reason = details,
            ).fold(
                onSuccess = {
                    _uiState.update { it.copy(snackbarMessage = "Report submitted") }
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to report message $messageId")
                    _uiState.update { it.copy(error = "Failed to submit report") }
                }
            )
        }
    }

    fun reportConversation(reasonType: String, details: String?) {
        val lastOtherMessage = _uiState.value.messages.lastOrNull { !it.isFromMe && !it.isDeleted }
        val otherDid = _uiState.value.otherMemberDid ?: return

        val subject = if (lastOtherMessage != null) {
            ReportSubject.ChatMessage(
                did = lastOtherMessage.senderDid,
                convoId = convoId,
                messageId = lastOtherMessage.id,
            )
        } else {
            ReportSubject.Account(did = otherDid)
        }

        viewModelScope.launch {
            moderationRepository.createReport(
                reasonType = reasonType,
                subject = subject,
                reason = details,
            ).fold(
                onSuccess = {
                    _uiState.update { it.copy(snackbarMessage = "Report submitted") }
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to report conversation")
                    _uiState.update { it.copy(error = "Failed to submit report") }
                }
            )
        }
    }

    fun toggleMute() {
        val currentMuted = _uiState.value.isMuted
        viewModelScope.launch {
            val result = if (currentMuted) {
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
                    _uiState.update {
                        it.copy(error = throwable.message ?: "Failed to toggle mute state")
                    }
                }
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
                    _uiState.update {
                        it.copy(error = throwable.message ?: "Failed to leave conversation")
                    }
                }
            )
        }
    }

    fun clearSnackbar() {
        session.clearSnackbar()
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun countGraphemes(text: String): Int {
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text)
        var count = 0
        while (iterator.next() != BreakIterator.DONE) {
            count++
        }
        return count
    }

    override fun onCleared() {
        super.onCleared()
        session.dispose()
    }
}

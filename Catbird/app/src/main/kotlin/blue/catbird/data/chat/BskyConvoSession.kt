package blue.catbird.data.chat

import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyEmbedInput
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyReaction
import blue.catbird.domain.model.BlueskyRepliedTo
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.MessageDeliveryStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import java.util.Date

val NETWORK_FAILURE_STATUSES = setOf(1, 408, 425, 429, 500, 502, 503, 504, 522, 524)

/**
 * Per-conversation state machine managing message history, log ingestion,
 * sequential optimistic send queue, tombstones, and reactions.
 */
class BskyConvoSession(
    val convoId: String,
    val myDid: String,
    private val repo: BlueskyConversationRepository,
    private val bus: ChatEventBus,
    private val scope: CoroutineScope,
) {
    enum class SendFailure { NONE, RECOVERABLE, UNRECOVERABLE }

    data class PendingSend(
        val tempId: String,
        val text: String,
        val replyToId: String?,
        val embed: BlueskyEmbedInput?,
        val replyToPreview: BlueskyRepliedTo?,
        val createdAt: Date = Date(),
        val knownMentionDids: Map<String, String> = emptyMap(),
    )

    data class State(
        val convo: BlueskyConvo? = null,
        val items: List<BlueskyMessage> = emptyList(),
        val isLoading: Boolean = true,
        val hasMore: Boolean = false,
        val isLoadingMore: Boolean = false,
        val sendFailure: SendFailure = SendFailure.NONE,
        val historyError: Boolean = false,
        val busError: Boolean = false,
        val initError: String? = null,
        val snackbarMessage: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val pastMessages = LinkedHashMap<String, BlueskyMessage>()
    private val newMessages = LinkedHashMap<String, BlueskyMessage>()
    private val pendingSends = ArrayDeque<PendingSend>()
    private val deletedMessages = mutableSetOf<String>()

    private var oldestCursor: String? = null
    private var pollIntervalHandle: AutoCloseable? = null
    private var logJob: Job? = null
    private var sendWorkerJob: Job? = null
    private var isSending = false
    private var lastActiveAt: Long = System.currentTimeMillis()

    fun init(placeholderConvo: BlueskyConvo? = null) {
        if (placeholderConvo != null) {
            _state.update { it.copy(convo = placeholderConvo) }
        }
        _state.update { it.copy(isLoading = true, initError = null) }

        scope.launch {
            val convoResult = repo.getConversation(convoId)
            val messagesResult = repo.getMessages(convoId, cursor = null)

            if (convoResult.isSuccess && messagesResult.isSuccess) {
                val convo = convoResult.getOrThrow()
                val page = messagesResult.getOrThrow()
                oldestCursor = page.cursor

                pastMessages.clear()
                // Messages come newest first; store chronological (oldest to newest)
                page.messages.reversed().forEach { msg ->
                    pastMessages[msg.id] = msg
                }

                _state.update {
                    it.copy(
                        convo = convo,
                        hasMore = page.hasMore,
                        isLoading = false,
                        initError = null,
                    )
                }
                publishSnapshot()
            } else {
                val err =
                    convoResult.exceptionOrNull()?.message
                        ?: messagesResult.exceptionOrNull()?.message
                        ?: "Failed to load conversation"
                _state.update { it.copy(isLoading = false, initError = err) }
            }
        }

        subscribeToBus()
    }

    private fun subscribeToBus() {
        logJob?.cancel()
        logJob =
            scope.launch {
                bus.eventsFor(convoId).collect { event ->
                    when (event) {
                        is ChatEventBus.BusEvent.Logs -> {
                            _state.update { it.copy(busError = false) }
                            handleLogs(event.entries)
                        }
                        is ChatEventBus.BusEvent.Connected -> {
                            _state.update { it.copy(busError = false) }
                            if (_state.value.sendFailure == SendFailure.RECOVERABLE) {
                                retryFailedSends()
                            }
                        }
                        is ChatEventBus.BusEvent.Error -> {
                            _state.update { it.copy(busError = true) }
                        }
                    }
                }
            }
    }

    private fun handleLogs(entries: List<ChatLogEntry>) {
        var convoModified = false
        for (entry in entries) {
            when (entry) {
                is ChatLogEntry.MessageCreated -> {
                    val msg = entry.message
                    if (pastMessages.containsKey(msg.id)) {
                        pastMessages[msg.id] = msg
                    } else {
                        newMessages.remove(msg.id)
                        newMessages[msg.id] = msg
                    }
                }

                is ChatLogEntry.MessageDeleted -> {
                    pastMessages.remove(entry.messageId)
                    newMessages.remove(entry.messageId)
                    deletedMessages.add(entry.messageId)
                }

                is ChatLogEntry.ReactionChanged -> {
                    val msg = entry.message
                    if (pastMessages.containsKey(msg.id)) {
                        pastMessages[msg.id] = msg
                    } else if (newMessages.containsKey(msg.id)) {
                        newMessages[msg.id] = msg
                    }
                }

                is ChatLogEntry.ConvoMuteChanged -> {
                    _state.update { s -> s.copy(convo = s.convo?.copy(muted = entry.muted)) }
                    convoModified = true
                }

                is ChatLogEntry.ConvoAccepted -> {
                    _state.update { s -> s.copy(convo = s.convo?.copy(status = "accepted")) }
                    convoModified = true
                }

                is ChatLogEntry.ConvoLeft -> {
                    _state.update { s -> s.copy(convo = s.convo?.copy(status = null)) }
                    convoModified = true
                }

                is ChatLogEntry.ConvoRead,
                is ChatLogEntry.ConvoBegan,
                is ChatLogEntry.Ignored,
                -> Unit
            }
        }
        publishSnapshot()
    }

    fun resume() {
        pollIntervalHandle?.close()
        pollIntervalHandle = bus.requestPollInterval(ChatEventBus.ACTIVE_POLL_MS)
        scope.launch { repo.updateRead(convoId) }

        val now = System.currentTimeMillis()
        if (now - lastActiveAt > 5 * 60 * 1000L) {
            init(_state.value.convo)
        }
        lastActiveAt = now
    }

    fun background() {
        pollIntervalHandle?.close()
        pollIntervalHandle = null
        scope.launch { repo.updateRead(convoId) }
        lastActiveAt = System.currentTimeMillis()
    }

    fun send(
        text: String,
        replyToId: String? = null,
        embed: BlueskyEmbedInput? = null,
        knownMentionDids: Map<String, String> = emptyMap(),
    ) {
        if (text.isBlank() && embed == null) return

        val targetMessage =
            replyToId?.let { id ->
                pastMessages[id] ?: newMessages[id]
            }
        val replyPreview =
            targetMessage?.let {
                BlueskyRepliedTo(
                    id = it.id,
                    senderDid = it.senderDid,
                    textPreview = it.text,
                )
            }

        val tempId = "pending_${System.currentTimeMillis()}_${System.nanoTime() % 10000}"
        val pending =
            PendingSend(
                tempId = tempId,
                text = text,
                replyToId = replyToId,
                embed = embed,
                replyToPreview = replyPreview,
                knownMentionDids = knownMentionDids,
            )

        pendingSends.addLast(pending)
        // Optimistically mark request as accepted on send
        if (_state.value.convo?.status == "request") {
            markAccepted()
        }

        publishSnapshot()
        processSendQueue()
    }

    fun retryFailedSends() {
        _state.update { it.copy(sendFailure = SendFailure.NONE) }
        publishSnapshot()
        processSendQueue()
    }

    fun retryMessage(messageId: String) {
        retryFailedSends()
    }

    private fun processSendQueue() {
        if (isSending || pendingSends.isEmpty()) return
        if (_state.value.sendFailure == SendFailure.RECOVERABLE) return

        sendWorkerJob?.cancel()
        sendWorkerJob =
            scope.launch {
                isSending = true
                while (pendingSends.isNotEmpty()) {
                    val item = pendingSends.first()
                    val result =
                        if (item.knownMentionDids.isEmpty()) {
                            repo.sendMessage(
                                convoId = convoId,
                                text = item.text,
                                replyToMessageId = item.replyToId,
                                embed = item.embed,
                            )
                        } else {
                            repo.sendMessage(
                                convoId = convoId,
                                text = item.text,
                                replyToMessageId = item.replyToId,
                                embed = item.embed,
                                knownMentionDids = item.knownMentionDids,
                            )
                        }

                    if (result.isSuccess) {
                        val realMessage = result.getOrThrow()
                        pendingSends.removeFirst()
                        newMessages[realMessage.id] = realMessage
                        publishSnapshot()
                    } else {
                        val error = result.exceptionOrNull()
                        val isRecoverable = error is IOException || isRecoverableError(error)
                        val failureType = if (isRecoverable) SendFailure.RECOVERABLE else SendFailure.UNRECOVERABLE
                        _state.update { it.copy(sendFailure = failureType) }
                        publishSnapshot()
                        break
                    }
                }
                isSending = false
            }
    }

    private fun isRecoverableError(throwable: Throwable?): Boolean {
        val message = throwable?.message ?: return true
        return NETWORK_FAILURE_STATUSES.any { status -> message.contains("$status") }
    }

    fun deleteForSelf(messageId: String) {
        deletedMessages.add(messageId)
        pastMessages.remove(messageId)
        newMessages.remove(messageId)
        publishSnapshot()

        scope.launch {
            var success = false
            for (attempt in 0..2) {
                val result = repo.deleteMessage(convoId, messageId)
                if (result.isSuccess) {
                    success = true
                    break
                }
                if (attempt < 2) delay(1000L)
            }
            if (!success) {
                // Rollback
                deletedMessages.remove(messageId)
                _state.update { it.copy(snackbarMessage = "Failed to delete message") }
                publishSnapshot()
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.isLoadingMore || !s.hasMore || oldestCursor == null) return

        _state.update { it.copy(isLoadingMore = true, historyError = false) }
        scope.launch {
            val result = repo.getMessages(convoId, oldestCursor)
            result.fold(
                onSuccess = { page ->
                    oldestCursor = page.cursor
                    val newOldMessages = page.messages.reversed()
                    val updatedMap = LinkedHashMap<String, BlueskyMessage>()
                    newOldMessages.forEach { updatedMap[it.id] = it }
                    updatedMap.putAll(pastMessages)
                    pastMessages.clear()
                    pastMessages.putAll(updatedMap)

                    _state.update {
                        it.copy(
                            hasMore = page.hasMore,
                            isLoadingMore = false,
                            historyError = false,
                        )
                    }
                    publishSnapshot()
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to load more messages for $convoId")
                    _state.update { it.copy(isLoadingMore = false, historyError = true) }
                },
            )
        }
    }

    fun addReaction(
        messageId: String,
        value: String,
    ) {
        val currentMsg = pastMessages[messageId] ?: newMessages[messageId] ?: return
        val ownCount = currentMsg.reactions.count { it.senderDid == myDid }
        if (ownCount >= 5) {
            _state.update { it.copy(snackbarMessage = "Maximum of 5 reactions") }
            return
        }

        if (currentMsg.reactions.any { it.senderDid == myDid && it.value == value }) {
            return // Idempotent no-op
        }

        val priorMessage = currentMsg
        val optimisticReactions =
            currentMsg.reactions +
                BlueskyReaction(
                    value = value,
                    senderDid = myDid,
                    createdAt = Date(),
                )
        val optimisticMsg = currentMsg.copy(reactions = optimisticReactions)
        if (pastMessages.containsKey(messageId)) pastMessages[messageId] = optimisticMsg
        if (newMessages.containsKey(messageId)) newMessages[messageId] = optimisticMsg
        publishSnapshot()

        scope.launch {
            val result = repo.addReaction(convoId, messageId, value)
            result.fold(
                onSuccess = { serverMsg ->
                    if (pastMessages.containsKey(messageId)) pastMessages[messageId] = serverMsg
                    if (newMessages.containsKey(messageId)) newMessages[messageId] = serverMsg
                    publishSnapshot()
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to add reaction $value on $messageId")
                    if (pastMessages.containsKey(messageId)) pastMessages[messageId] = priorMessage
                    if (newMessages.containsKey(messageId)) newMessages[messageId] = priorMessage
                    _state.update { it.copy(snackbarMessage = "Failed to add reaction") }
                    publishSnapshot()
                },
            )
        }
    }

    fun removeReaction(
        messageId: String,
        value: String,
    ) {
        val currentMsg = pastMessages[messageId] ?: newMessages[messageId] ?: return
        val priorMessage = currentMsg
        val optimisticReactions = currentMsg.reactions.filterNot { it.senderDid == myDid && it.value == value }
        val optimisticMsg = currentMsg.copy(reactions = optimisticReactions)
        if (pastMessages.containsKey(messageId)) pastMessages[messageId] = optimisticMsg
        if (newMessages.containsKey(messageId)) newMessages[messageId] = optimisticMsg
        publishSnapshot()

        scope.launch {
            val result = repo.removeReaction(convoId, messageId, value)
            result.fold(
                onSuccess = { serverMsg ->
                    if (pastMessages.containsKey(messageId)) pastMessages[messageId] = serverMsg
                    if (newMessages.containsKey(messageId)) newMessages[messageId] = serverMsg
                    publishSnapshot()
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to remove reaction $value on $messageId")
                    if (pastMessages.containsKey(messageId)) pastMessages[messageId] = priorMessage
                    if (newMessages.containsKey(messageId)) newMessages[messageId] = priorMessage
                    _state.update { it.copy(snackbarMessage = "Failed to remove reaction") }
                    publishSnapshot()
                },
            )
        }
    }

    fun toggleReaction(
        messageId: String,
        value: String,
    ) {
        val currentMsg = pastMessages[messageId] ?: newMessages[messageId] ?: return
        val hasReacted = currentMsg.reactions.any { it.senderDid == myDid && it.value == value }
        if (hasReacted) {
            removeReaction(messageId, value)
        } else {
            addReaction(messageId, value)
        }
    }

    fun markAccepted() {
        _state.update { s -> s.copy(convo = s.convo?.copy(status = "accepted")) }
    }

    fun clearSnackbar() {
        _state.update { it.copy(snackbarMessage = null) }
    }

    private fun publishSnapshot() {
        val rawList = mutableListOf<BlueskyMessage>()
        pastMessages.values.forEach { rawList.add(it) }
        newMessages.values.forEach { rawList.add(it) }

        val currentSendFailure = _state.value.sendFailure
        pendingSends.forEach { p ->
            val isFailed = currentSendFailure == SendFailure.RECOVERABLE || currentSendFailure == SendFailure.UNRECOVERABLE
            val deliveryStatus =
                when (currentSendFailure) {
                    SendFailure.RECOVERABLE -> MessageDeliveryStatus.FAILED_RETRYABLE
                    SendFailure.UNRECOVERABLE -> MessageDeliveryStatus.FAILED_TERMINAL
                    SendFailure.NONE -> MessageDeliveryStatus.PENDING
                }
            val errorMessage =
                when (currentSendFailure) {
                    SendFailure.RECOVERABLE -> "Message failed to send — Tap to retry"
                    SendFailure.UNRECOVERABLE -> "Message failed to send"
                    SendFailure.NONE -> null
                }
            rawList.add(
                BlueskyMessage(
                    id = p.tempId,
                    rev = "",
                    senderDid = myDid,
                    text = p.text,
                    sentAt = p.createdAt,
                    isFromMe = true,
                    isPending = !isFailed,
                    deliveryStatus = deliveryStatus,
                    errorMessage = errorMessage,
                    repliedTo = p.replyToPreview,
                ),
            )
        }

        val filteredItems =
            rawList.mapNotNull { msg ->
                if (msg.id in deletedMessages) {
                    null
                } else {
                    val rt = msg.repliedTo
                    if (rt != null && rt.id in deletedMessages) {
                        msg.copy(repliedTo = rt.copy(isUnavailable = true, textPreview = ""))
                    } else {
                        msg
                    }
                }
            }

        _state.update { it.copy(items = filteredItems) }
    }

    fun dispose() {
        pollIntervalHandle?.close()
        pollIntervalHandle = null
        logJob?.cancel()
        sendWorkerJob?.cancel()
    }
}

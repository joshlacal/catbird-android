package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.MlsSdkManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * UI representation of current typing participants in a conversation.
 */
sealed interface TypingIndicatorState {
    data object None : TypingIndicatorState
    data class SingleUser(val userDid: String, val displayName: String) : TypingIndicatorState
    data class MultipleUsers(val userDids: List<String>, val displayNames: List<String>) : TypingIndicatorState

    val isTyping: Boolean
        get() = this !is None
}

/**
 * Manages outgoing throttled typing broadcasts and incoming peer typing tracking with auto-expiry.
 *
 * Outgoing:
 * - Debounces text input and throttles broadcasts to at most once per [BROADCAST_THROTTLE_MS] (3s).
 * - Schedules an idle timer of [IDLE_STOP_TYPING_MS] (3.5s) to broadcast `isTyping = false` when inactive.
 * - Cancels broadcast immediately when the message is sent or input cleared.
 *
 * Incoming:
 * - Tracks active peer DIDs per conversation.
 * - Automatically expires peer typing status after [PEER_EXPIRY_MS] (4s) unless refreshed.
 * - Removes peer typing status immediately when `isTyping = false` is received.
 */
@Singleton
class TypingIndicatorManager @Inject constructor(
    @ApplicationScope private val scope: CoroutineScope,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    companion object {
        const val BROADCAST_THROTTLE_MS = 3_000L // Throttle typing broadcasts to at most once every 3s
        const val IDLE_STOP_TYPING_MS = 3_500L   // Stop typing after 3.5s idle
        const val PEER_EXPIRY_MS = 4_000L        // Peer typing expires after 4s without update

        fun formatTypingState(
            dids: Set<String>,
            nameResolver: (String) -> String,
        ): TypingIndicatorState {
            if (dids.isEmpty()) return TypingIndicatorState.None
            val didList = dids.toList()
            val names = didList.map { nameResolver(it) }
            return if (didList.size == 1) {
                TypingIndicatorState.SingleUser(didList.first(), names.first())
            } else {
                TypingIndicatorState.MultipleUsers(didList, names)
            }
        }

        fun formatTypingText(typingState: TypingIndicatorState): String {
            return when (typingState) {
                is TypingIndicatorState.None -> ""
                is TypingIndicatorState.SingleUser -> "${typingState.displayName} is typing"
                is TypingIndicatorState.MultipleUsers -> {
                    when (typingState.displayNames.size) {
                        0 -> ""
                        1 -> "${typingState.displayNames[0]} is typing"
                        2 -> "${typingState.displayNames[0]} and ${typingState.displayNames[1]} are typing"
                        else -> "${typingState.displayNames[0]}, ${typingState.displayNames[1]} and ${typingState.displayNames.size - 2} others are typing"
                    }
                }
            }
        }
    }

    // conversationId -> (senderDid -> ExpiryJob)
    private val activePeers = ConcurrentHashMap<String, ConcurrentHashMap<String, Job>>()

    // conversationId -> MutableStateFlow<Set<String>>
    private val convoTypingStates = ConcurrentHashMap<String, MutableStateFlow<Set<String>>>()

    private var lastBroadcastTime = -1L
    private var idleTimeoutJob: Job? = null
    internal var timeProvider: () -> Long = { System.currentTimeMillis() }

    /**
     * Observes the set of active typing user DIDs for a given conversation.
     */
    fun observeTypingUsers(convoId: String): Flow<Set<String>> {
        return getOrCreateStateFlow(convoId).asStateFlow()
    }

    /**
     * Observes the formatted [TypingIndicatorState] for a given conversation.
     */
    fun observeTypingState(
        convoId: String,
        nameResolver: (String) -> String,
    ): Flow<TypingIndicatorState> {
        return observeTypingUsers(convoId).map { dids ->
            formatTypingState(dids, nameResolver)
        }
    }

    /**
     * Ingests an incoming peer typing event from SSE, WebSocket, or event bus.
     */
    fun onPeerTypingEvent(
        convoId: String = "",
        senderDid: String,
        isTyping: Boolean,
        currentViewerDid: String = "",
        conversationId: String = convoId,
    ) {
        val targetConvoId = convoId.ifEmpty { conversationId }
        val canonicalSender = MlsSdkManager.stripDidFragment(senderDid)
        val canonicalViewer = MlsSdkManager.stripDidFragment(currentViewerDid)
        if (
            canonicalSender.isBlank() ||
            (canonicalViewer.isNotEmpty() && MlsSdkManager.canonicalDidEquals(canonicalSender, canonicalViewer))
        ) {
            return // Ignore self/own-sibling or blank
        }

        val convoPeers = activePeers.getOrPut(targetConvoId) { ConcurrentHashMap() }
        val typingFlow = getOrCreateStateFlow(targetConvoId)

        if (isTyping) {
            convoPeers[canonicalSender]?.cancel()
            val expiryJob = scope.launch(ioDispatcher) {
                delay(PEER_EXPIRY_MS)
                convoPeers.remove(canonicalSender)
                typingFlow.update { convoPeers.keys.toSet() }
                Timber.v("Typing indicator expired for $canonicalSender in $targetConvoId")
            }
            convoPeers[canonicalSender] = expiryJob
            typingFlow.update { convoPeers.keys.toSet() }
        } else {
            convoPeers[canonicalSender]?.cancel()
            convoPeers.remove(canonicalSender)
            typingFlow.update { convoPeers.keys.toSet() }
        }
    }

    /**
     * Handles local user typing in the composer with throttling and idle detection.
     */
    fun onLocalUserTyping(
        convoId: String,
        text: String,
        sendBroadcast: suspend (Boolean) -> Unit,
    ) {
        idleTimeoutJob?.cancel()

        if (text.isBlank()) {
            lastBroadcastTime = -1L
            scope.launch(ioDispatcher) {
                try {
                    sendBroadcast(false)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to broadcast stop typing state for $convoId")
                }
            }
            return
        }

        val now = timeProvider()
        if (lastBroadcastTime == -1L || now - lastBroadcastTime >= BROADCAST_THROTTLE_MS) {
            lastBroadcastTime = now
            scope.launch(ioDispatcher) {
                try {
                    sendBroadcast(true)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to broadcast typing state for $convoId")
                }
            }
        }

        // Schedule idle timeout to automatically clear typing state
        idleTimeoutJob = scope.launch(ioDispatcher) {
            delay(IDLE_STOP_TYPING_MS)
            lastBroadcastTime = -1L
            try {
                sendBroadcast(false)
            } catch (e: Exception) {
                Timber.w(e, "Failed to broadcast stop typing state for $convoId on idle")
            }
        }
    }

    /**
     * Clears local typing state when message is sent or screen exited.
     */
    fun onLocalMessageSent(sendBroadcast: suspend (Boolean) -> Unit) {
        idleTimeoutJob?.cancel()
        idleTimeoutJob = null
        if (lastBroadcastTime != -1L) {
            lastBroadcastTime = -1L
            scope.launch(ioDispatcher) {
                try {
                    sendBroadcast(false)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to broadcast stop typing on message sent")
                }
            }
        }
    }

    /**
     * Clears active peers and typing state for a conversation.
     */
    fun clearConversation(convoId: String) {
        activePeers[convoId]?.values?.forEach { it.cancel() }
        activePeers.remove(convoId)
        convoTypingStates[convoId]?.update { emptySet() }
        convoTypingStates.remove(convoId)
    }

    private fun getOrCreateStateFlow(convoId: String): MutableStateFlow<Set<String>> {
        return convoTypingStates.getOrPut(convoId) { MutableStateFlow(emptySet()) }
    }
}

package blue.catbird.services.mls

import android.util.Log
import blue.catbird.petrel.client.MlsChatInfoEvent
import blue.catbird.petrel.client.MlsChatMessageEvent
import blue.catbird.petrel.client.MlsChatReactionEvent
import blue.catbird.petrel.client.MlsChatReadEvent
import blue.catbird.petrel.client.MlsChatRealtimeEvent
import blue.catbird.petrel.client.MlsChatRealtimeMessage
import blue.catbird.petrel.client.MlsChatTypingEvent
import blue.catbird.petrel.client.MlsChatNewDeviceEvent
import blue.catbird.petrel.client.MlsChatMembershipChangeEvent
import blue.catbird.petrel.client.MlsChatGroupInfoRefreshRequestedEvent
import blue.catbird.petrel.client.MlsChatReadditionRequestedEvent
import blue.catbird.petrel.client.MlsChatGroupResetEvent
import blue.catbird.data.local.db.dao.ConversationDao
import android.content.SharedPreferences
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * Manages a single global WebSocket subscription for MLS conversations.
 * Provides real-time message delivery, reactions, typing indicators, and info events.
 *
 * Uses petrel-kotlin's subscribeEvents() which connects via WebSocket to
 * blue.catbird.mlsChat.subscribeEvents with ticket-based auth.
 *
 * Architecture:
 * - One global WebSocket connection (convoIds = null) for all conversations
 * - Per-conversation EventHandler dispatch based on convoId in event payload
 * - Automatic reconnection with exponential backoff
 * - Rate limit aware: 30s minimum backoff on 429
 * - Cursor-based resumption for missed events
 */
class MLSEventStreamManager(
    private val apiClient: MLSAPIClient,
    private val httpClient: HttpClient
) {
    // Optional DAO for handling group reset events (set after DI wiring)
    var conversationDao: ConversationDao? = null

    // Optional callback to trigger a sync cycle (set by sync engine)
    var onSyncRequested: (suspend () -> Unit)? = null

    // Optional recovery manager to reset rejoin attempts on group reset
    var recoveryManager: MLSRecoveryManager? = null

    // Optional own-commit cache for dedup in WebSocket path (set after DI wiring)
    var ownCommitCache: OwnCommitCache? = null

    // SharedPreferences for persisting WebSocket cursor across restarts
    var cursorPrefs: SharedPreferences? = null
    var userDid: String? = null

    companion object {
        private const val TAG = "MLSEventStream"
        private const val MAX_RECONNECT_ATTEMPTS = 10
        private const val RECONNECT_BASE_DELAY_MS = 1500L
        private const val RECONNECT_MAX_DELAY_MS = 30_000L
        private const val RATE_LIMIT_MIN_DELAY_MS = 30_000L

        // A connection that lasted at least this long is considered stable.
        // When a stable connection drops (even via a normal WebSocket close),
        // we reset the backoff counter so the next attempt uses a short delay.
        // This prevents a brief Doze-mode interruption from exhausting all
        // reconnect attempts after a previously healthy session.
        private const val STABLE_CONNECTION_THRESHOLD_MS = 30_000L
    }

    // MARK: - Properties

    // Event handlers per conversation
    private val eventHandlers = mutableMapOf<String, EventHandler>()

    // Global WebSocket job
    private var globalSubscriptionJob: Job? = null
    private var globalScope: CoroutineScope? = null

    // Connection state per conversation (for UI binding)
    private val _connectionState = MutableStateFlow<Map<String, ConnectionState>>(emptyMap())
    val connectionState: StateFlow<Map<String, ConnectionState>> = _connectionState.asStateFlow()

    // Last cursor per conversation (for catch-up queries)
    private val _lastCursor = MutableStateFlow<Map<String, String>>(emptyMap())
    val lastCursor: StateFlow<Map<String, String>> = _lastCursor.asStateFlow()

    // Global seq for WebSocket resume (persisted to SharedPreferences)
    private var lastGlobalSeq: Long? = null
        set(value) {
            field = value
            // Persist cursor to SharedPreferences for cross-restart resumption
            if (value != null) {
                val did = userDid ?: return
                cursorPrefs?.edit()?.putLong("ws_cursor_$did", value)?.apply()
            }
        }

    // MARK: - Types

    sealed class ConnectionState {
        object Disconnected : ConnectionState()
        object Connecting : ConnectionState()
        object Connected : ConnectionState()
        object Reconnecting : ConnectionState()
        data class Error(val error: Throwable) : ConnectionState()

        override fun toString(): String = when (this) {
            is Disconnected -> "Disconnected"
            is Connecting -> "Connecting"
            is Connected -> "Connected"
            is Reconnecting -> "Reconnecting"
            is Error -> "Error(${error.message})"
        }
    }

    data class EventHandler(
        val onMessage: (suspend (MlsChatMessageEvent) -> Unit)? = null,
        val onReaction: (suspend (MlsChatReactionEvent) -> Unit)? = null,
        val onTyping: (suspend (MlsChatTypingEvent) -> Unit)? = null,
        val onInfo: (suspend (MlsChatInfoEvent) -> Unit)? = null,
        val onReadReceipt: (suspend (MlsChatReadEvent) -> Unit)? = null,
        val onGroupReset: (suspend (MlsChatGroupResetEvent) -> Unit)? = null,
        val onError: (suspend (Throwable) -> Unit)? = null,
        val onReconnected: (suspend () -> Unit)? = null
    )

    // MARK: - Public Methods

    /**
     * Subscribe to real-time events for a conversation.
     * Registers a handler and starts the global WebSocket if not already running.
     */
    fun subscribe(
        convoId: String,
        cursor: String? = null,
        handler: EventHandler,
        scope: CoroutineScope
    ) {
        Log.i(TAG, "Subscribing to conversation: $convoId")

        // Store handler
        eventHandlers[convoId] = handler

        // Store initial cursor if provided
        if (cursor != null) {
            updateLastCursor(convoId, cursor)
        }

        // Update state
        updateConnectionState(convoId, ConnectionState.Connecting)

        // Start global WebSocket if not running
        if (globalSubscriptionJob == null || globalSubscriptionJob?.isActive != true) {
            // Restore persisted cursor on first connection
            if (lastGlobalSeq == null) {
                val did = userDid
                if (did != null) {
                    val persisted = cursorPrefs?.getLong("ws_cursor_$did", -1L) ?: -1L
                    if (persisted >= 0) {
                        lastGlobalSeq = persisted
                        Log.i(TAG, "Restored persisted WebSocket cursor: $persisted for $did")
                    }
                }
            }
            globalScope = scope
            globalSubscriptionJob = scope.launch {
                runGlobalSubscription()
            }
        }
    }

    /**
     * Stop subscription for a specific conversation.
     * Removes the handler. Closes WebSocket if no handlers remain.
     */
    fun stop(convoId: String) {
        Log.i(TAG, "Stopping subscription for: $convoId")

        eventHandlers.remove(convoId)
        updateConnectionState(convoId, ConnectionState.Disconnected)

        // If no more handlers, close the global WebSocket
        if (eventHandlers.isEmpty()) {
            Log.i(TAG, "No handlers remaining — closing global WebSocket")
            globalSubscriptionJob?.cancel()
            globalSubscriptionJob = null
            globalScope = null
        }
    }

    /**
     * Stop all active subscriptions and close the global WebSocket.
     */
    fun stopAll() {
        Log.i(TAG, "Stopping all subscriptions")
        val convoIds = eventHandlers.keys.toList()
        eventHandlers.clear()
        convoIds.forEach { updateConnectionState(it, ConnectionState.Disconnected) }
        globalSubscriptionJob?.cancel()
        globalSubscriptionJob = null
        globalScope = null
    }

    /**
     * Clean up resources for a deleted conversation.
     */
    fun onConversationDeleted(conversationId: String) {
        Log.i(TAG, "Cleaning up deleted conversation: $conversationId")
        stop(conversationId)
        _lastCursor.value = _lastCursor.value.toMutableMap().apply { remove(conversationId) }
        _connectionState.value = _connectionState.value.toMutableMap().apply { remove(conversationId) }
    }

    /**
     * Full cleanup for logout.
     */
    fun cleanupAll() {
        Log.i(TAG, "Full cleanup (logout)")
        stopAll()
        _lastCursor.value = emptyMap()
        _connectionState.value = emptyMap()
        lastGlobalSeq = null
    }

    /**
     * Reconnect to a conversation (using last cursor).
     */
    fun reconnect(convoId: String, scope: CoroutineScope) {
        val handler = eventHandlers[convoId]
        if (handler == null) {
            Log.w(TAG, "No handler found for reconnection: $convoId")
            return
        }

        Log.i(TAG, "Reconnecting to conversation: $convoId")
        val cursor = _lastCursor.value[convoId]
        subscribe(convoId, cursor, handler, scope)
    }

    // MARK: - Private Methods

    /**
     * Main global WebSocket subscription loop with automatic reconnection.
     */
    private suspend fun runGlobalSubscription() {
        var reconnectAttempts = 0
        var wasRateLimited = false

        while (reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
            if (!currentCoroutineContext().isActive) {
                Log.i(TAG, "Global subscription cancelled")
                break
            }

            try {
                val resumeCursor = lastGlobalSeq?.toString()
                Log.i(TAG, "Connecting global WebSocket, cursor: ${resumeCursor ?: "nil"}")

                updateAllConnectionStates(ConnectionState.Connecting)

                // Don't pass httpClient — the Android engine doesn't support WebSocket.
                // petrel-kotlin creates its own CIO-based WebSocket client internally.
                val eventFlow = apiClient.subscribeRealtimeEvents(
                    cursor = resumeCursor
                )

                updateAllConnectionStates(ConnectionState.Connected)

                // If reconnection succeeded, notify all handlers
                if (reconnectAttempts > 0) {
                    Log.i(TAG, "Global WebSocket reconnected after $reconnectAttempts attempts")
                    eventHandlers.values.forEach { handler ->
                        handler.onReconnected?.invoke()
                    }
                }

                // Reset on successful connection
                reconnectAttempts = 0
                wasRateLimited = false

                // Record when the connection became active so we can detect stable sessions
                val connectionStartMs = System.currentTimeMillis()

                // Process events
                eventFlow.collect { message ->
                    handleRealtimeMessage(message)
                }

                // Stream ended without an exception — this is a normal WebSocket close
                // (Frame.Close received). On mobile this almost always means the server
                // dropped a missed-heartbeat connection, not an intentional shutdown.
                // Reconnect instead of breaking, but reset the attempt counter if the
                // session lasted long enough to be considered stable.
                val sessionDurationMs = System.currentTimeMillis() - connectionStartMs
                if (sessionDurationMs >= STABLE_CONNECTION_THRESHOLD_MS) {
                    Log.i(TAG, "Global WebSocket closed normally after stable session " +
                        "(${sessionDurationMs}ms) — reconnecting immediately")
                    reconnectAttempts = 0
                } else {
                    Log.i(TAG, "Global WebSocket closed normally after short session " +
                        "(${sessionDurationMs}ms) — reconnecting with backoff")
                    reconnectAttempts++
                }

                if (currentCoroutineContext().isActive && eventHandlers.isNotEmpty()) {
                    updateAllConnectionStates(ConnectionState.Reconnecting)
                } else {
                    updateAllConnectionStates(ConnectionState.Disconnected)
                    break
                }

            } catch (e: CancellationException) {
                Log.i(TAG, "Global subscription cancelled")
                updateAllConnectionStates(ConnectionState.Disconnected)
                throw e

            } catch (e: Exception) {
                Log.e(TAG, "Global WebSocket error: ${e.message}", e)

                // Notify all error handlers
                eventHandlers.values.forEach { handler ->
                    handler.onError?.invoke(e)
                }

                // Check for rate limiting
                wasRateLimited = e.message?.contains("Rate limit", ignoreCase = true) == true ||
                    e.message?.contains("429") == true

                if (currentCoroutineContext().isActive && eventHandlers.isNotEmpty()) {
                    reconnectAttempts++

                    if (reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
                        Log.i(TAG, "Attempting reconnect $reconnectAttempts/$MAX_RECONNECT_ATTEMPTS")
                        updateAllConnectionStates(ConnectionState.Reconnecting)

                        // Exponential backoff with rate limit awareness
                        val baseDelay = RECONNECT_BASE_DELAY_MS * (1L shl (reconnectAttempts - 1).coerceAtMost(5))
                        val jitter = (Math.random() * baseDelay * 0.3).toLong()
                        var delayMs = (baseDelay + jitter).coerceAtMost(RECONNECT_MAX_DELAY_MS)

                        // Rate limit: enforce minimum 30s backoff
                        if (wasRateLimited) {
                            delayMs = delayMs.coerceAtLeast(RATE_LIMIT_MIN_DELAY_MS)
                            Log.w(TAG, "Rate limited — backing off ${delayMs}ms")
                        }

                        delay(delayMs)
                    }
                } else {
                    break
                }
            }
        }

        if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            Log.e(TAG, "Max reconnect attempts reached for global WebSocket")
            updateAllConnectionStates(
                ConnectionState.Error(Exception("Connection failed after $MAX_RECONNECT_ATTEMPTS attempts"))
            )
        }
    }

    /**
     * Handle a realtime message from the global WebSocket.
     * Dispatches to the appropriate conversation handler.
     */
    private suspend fun handleRealtimeMessage(message: MlsChatRealtimeMessage) {
        when (message) {
            is MlsChatRealtimeMessage.Event -> {
                // Update global seq
                message.seq?.let { seq ->
                    lastGlobalSeq = seq
                }

                // Dispatch event to appropriate handler
                dispatchEvent(message.payload)
            }

            is MlsChatRealtimeMessage.Error -> {
                Log.e(TAG, "Server error: ${message.error} — ${message.message}")
                if (message.error == "RateLimited") {
                    throw Exception("Rate limited: ${message.message}")
                }
                // Notify all handlers
                eventHandlers.values.forEach { handler ->
                    handler.onError?.invoke(Exception("Server error: ${message.error}"))
                }
            }

            is MlsChatRealtimeMessage.Unknown -> {
                Log.d(TAG, "Unknown event type: ${message.type}, seq: ${message.seq}")
            }
        }
    }

    /**
     * Dispatch a typed event to the correct conversation handler.
     */
    private suspend fun dispatchEvent(event: MlsChatRealtimeEvent) {
        when (event) {
            is MlsChatMessageEvent -> {
                val convoId = event.message.convoId
                Log.d(TAG, "Message event: ${event.message.id} for $convoId")

                // Skip own commits echoed back via WebSocket (spec §5.4)
                if (event.message.messageType == "commit") {
                    val ciphertext = event.message.ciphertext?.data
                    if (ciphertext != null && ownCommitCache?.isOwnCommit(ciphertext) == true) {
                        Log.d(TAG, "Skipping own commit from WebSocket: ${event.message.id}")
                        updateLastCursor(convoId, event.cursor)
                        return
                    }
                }

                updateLastCursor(convoId, event.cursor)
                eventHandlers[convoId]?.onMessage?.invoke(event)
            }

            is MlsChatReactionEvent -> {
                Log.d(TAG, "Reaction event: ${event.action} for ${event.convoId}")
                updateLastCursor(event.convoId, event.cursor)
                eventHandlers[event.convoId]?.onReaction?.invoke(event)
            }

            is MlsChatTypingEvent -> {
                Log.d(TAG, "Typing event: ${event.did} in ${event.convoId}")
                updateLastCursor(event.convoId, event.cursor)
                eventHandlers[event.convoId]?.onTyping?.invoke(event)
            }

            is MlsChatInfoEvent -> {
                val convoId = event.convoId
                Log.d(TAG, "Info event: ${event.info} for $convoId")
                if (convoId != null) {
                    updateLastCursor(convoId, event.cursor)
                    eventHandlers[convoId]?.onInfo?.invoke(event)
                }
            }

            is MlsChatReadEvent -> {
                Log.d(TAG, "Read event: ${event.did} in ${event.convoId}")
                updateLastCursor(event.convoId, event.cursor)
                eventHandlers[event.convoId]?.onReadReceipt?.invoke(event)
            }

            is MlsChatNewDeviceEvent -> {
                Log.d(TAG, "New device event: ${event.userDid} in ${event.convoId}")
                updateLastCursor(event.convoId, event.cursor)
                eventHandlers[event.convoId]?.onInfo?.invoke(
                    MlsChatInfoEvent(
                        cursor = event.cursor,
                        info = "New device added: ${event.deviceName ?: event.deviceId}",
                        convoId = event.convoId
                    )
                )
            }

            is MlsChatMembershipChangeEvent -> {
                Log.d(TAG, "Membership change: ${event.action} for ${event.did} in ${event.convoId}")
                updateLastCursor(event.convoId, event.cursor)
                eventHandlers[event.convoId]?.onInfo?.invoke(
                    MlsChatInfoEvent(
                        cursor = event.cursor,
                        info = "Member ${event.action}: ${event.did}",
                        convoId = event.convoId
                    )
                )
            }

            is MlsChatGroupInfoRefreshRequestedEvent -> {
                Log.d(TAG, "GroupInfo refresh requested for ${event.convoId}")
                updateLastCursor(event.convoId, event.cursor)
                eventHandlers[event.convoId]?.onInfo?.invoke(
                    MlsChatInfoEvent(
                        cursor = event.cursor,
                        info = "GroupInfo refresh requested",
                        infoType = "groupInfoRefreshRequested",
                        convoId = event.convoId
                    )
                )
            }

            is MlsChatReadditionRequestedEvent -> {
                Log.d(TAG, "Readdition requested for ${event.userDid} in ${event.convoId}")
                updateLastCursor(event.convoId, event.cursor)
                eventHandlers[event.convoId]?.onInfo?.invoke(
                    MlsChatInfoEvent(
                        cursor = event.cursor,
                        info = "Readdition requested for ${event.userDid}",
                        infoType = "readditionRequested",
                        convoId = event.convoId
                    )
                )
            }

            is MlsChatGroupResetEvent -> {
                Log.i(TAG, "Group reset event for ${event.convoId} (reason: ${event.reason})")
                updateLastCursor(event.convoId, event.cursor)

                // 1. Set resetPending in Room DB
                try {
                    conversationDao?.setResetPending(event.convoId, true)
                    Log.i(TAG, "Marked conversation ${event.convoId} as resetPending")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to set resetPending for ${event.convoId}: ${e.message}")
                }

                // 2. Reset rejoin attempt counter for this conversation
                recoveryManager?.markHealthy(event.convoId)

                // 3. Notify handler
                eventHandlers[event.convoId]?.onGroupReset?.invoke(event)

                // 4. Trigger a sync cycle
                try {
                    onSyncRequested?.invoke()
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to trigger sync after group reset: ${e.message}")
                }
            }
        }
    }

    private fun updateConnectionState(convoId: String, state: ConnectionState) {
        _connectionState.value = _connectionState.value.toMutableMap().apply {
            put(convoId, state)
        }
        Log.d(TAG, "Connection state for $convoId: $state")
    }

    private fun updateAllConnectionStates(state: ConnectionState) {
        _connectionState.value = _connectionState.value.toMutableMap().apply {
            eventHandlers.keys.forEach { convoId -> put(convoId, state) }
        }
    }

    private fun updateLastCursor(convoId: String, cursor: String) {
        _lastCursor.value = _lastCursor.value.toMutableMap().apply {
            put(convoId, cursor)
        }
    }
}

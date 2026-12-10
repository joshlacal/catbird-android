package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.lifecycle.AppForegroundState
import blue.catbird.data.lifecycle.MutableAppForegroundState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.ChatLogEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Singleton event bus for Bluesky native chat logs (chat.bsky.convo.getLog).
 *
 * Uses adaptive polling cadence ref-counted across active screens, slowed to
 * [BACKGROUND_POLL_MS] while [AppForegroundState] reports the app backgrounded.
 * All polling runs in one loop coroutine; [retry] and foreground/interval changes only
 * wake it, so getLog calls never overlap and the cursor has a single writer.
 */
@Singleton
class ChatEventBus
    @Inject
    constructor(
        private val repo: BlueskyConversationRepository,
        private val sessionManager: SessionManager,
        @ApplicationScope private val scope: CoroutineScope,
        @IoDispatcher private val dispatcher: CoroutineDispatcher,
        private val foregroundState: AppForegroundState = MutableAppForegroundState(),
    ) {
        sealed interface BusEvent {
            data class Logs(
                val entries: List<ChatLogEntry>,
            ) : BusEvent

            data object Connected : BusEvent

            data class Error(
                val cause: Throwable,
            ) : BusEvent
        }

        companion object {
            const val DEFAULT_POLL_MS = 60_000L
            const val ACTIVE_POLL_MS = 4_000L
            const val LIST_SCREEN_POLL_MS = 30_000L
            const val BACKGROUND_POLL_MS = 300_000L
        }

        private val _events =
            MutableSharedFlow<BusEvent>(
                extraBufferCapacity = 64,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
        val events: SharedFlow<BusEvent> = _events.asSharedFlow()

        /** Guards [pollJob], [generation] and writes to [_latestRev]. */
        private val lock = Any()

        /**
         * Bumped by every [stop]. A poll loop captures the value it was started with and drops
         * any result (cursor or events) once it no longer matches, so a getLog response that
         * lands after an account reset can never write the old account's cursor or emit its logs.
         */
        private var generation = 0L
        private var pollJob: Job? = null

        @Volatile
        private var _latestRev: String? = null
        val latestRev: String?
            get() = _latestRev

        private val activeIntervalRequests = MutableStateFlow<Map<Long, Long>>(emptyMap())
        private val handleSequence = AtomicLong(0)

        /** Conflated: any number of retries while a tick is in flight collapse into one follow-up tick. */
        private val wake = Channel<Unit>(Channel.CONFLATED)

        fun eventsFor(convoId: String): Flow<BusEvent> =
            events.mapNotNull { event ->
                when (event) {
                    is BusEvent.Logs -> {
                        val filtered = event.entries.filter { it.convoId == convoId }
                        if (filtered.isNotEmpty()) BusEvent.Logs(filtered) else null
                    }
                    is BusEvent.Connected -> event
                    is BusEvent.Error -> event
                }
            }

        fun requestPollInterval(intervalMs: Long): AutoCloseable {
            val id = handleSequence.incrementAndGet()
            activeIntervalRequests.update { it + (id to intervalMs) }
            return AutoCloseable {
                activeIntervalRequests.update { it - id }
            }
        }

        fun computeEffectiveInterval(): Long {
            val minRequested = activeIntervalRequests.value.values.minOrNull()
            val base = if (foregroundState.isForegrounded.value) DEFAULT_POLL_MS else BACKGROUND_POLL_MS
            return if (minRequested != null) minOf(minRequested, base) else base
        }

        fun start() {
            synchronized(lock) {
                if (pollJob?.isActive == true) return
                val gen = generation
                pollJob = scope.launch(dispatcher) { pollLoop(gen) }
            }
        }

        fun stop() {
            synchronized(lock) {
                generation++
                pollJob?.cancel()
                pollJob = null
                _latestRev = null
                while (wake.tryReceive().isSuccess) Unit
            }
        }

        /**
         * Drops the previous account's log cursor. If polling was running it restarts and
         * re-seeds from the new account's log, so no stale cursor is sent to its server.
         */
        fun resetForAccountChange() {
            synchronized(lock) {
                val wasPolling = pollJob?.isActive == true
                stop()
                if (wasPolling) start()
            }
        }

        /** Polls now. Never runs a tick concurrently with the poll loop: it only wakes it. */
        fun retry() {
            synchronized(lock) {
                if (pollJob?.isActive != true) {
                    start()
                } else {
                    wake.trySend(Unit)
                }
            }
        }

        /** The single poll loop: seed (if needed), then wait → tick, strictly sequentially. */
        private suspend fun pollLoop(gen: Long) {
            if (_latestRev == null) {
                repo.getLog(null).fold(
                    onSuccess = { page ->
                        val seed =
                            page.entries
                                .map { it.rev }
                                .filter { it.isNotEmpty() }
                                .maxOrNull() ?: page.cursor
                        commit(gen) {
                            _latestRev = seed
                            _events.tryEmit(BusEvent.Connected)
                        }
                    },
                    onFailure = { error ->
                        Timber.e(error, "ChatEventBus: Seed failed")
                        commit(gen) { _events.tryEmit(BusEvent.Error(error)) }
                    },
                )
            } else {
                commit(gen) { _events.tryEmit(BusEvent.Connected) }
            }

            while (currentCoroutineContext().isActive) {
                awaitNextTick()
                if (!tick(gen)) return
            }
        }

        /**
         * Waits for the effective interval, or less: a retry, a screen asking for a shorter
         * interval, or the app returning to the foreground ends the wait early.
         */
        private suspend fun awaitNextTick() {
            val interval = computeEffectiveInterval()
            val foregroundedAtStart = foregroundState.isForegrounded.value
            withTimeoutOrNull(interval) {
                merge(
                    wake.receiveAsFlow(),
                    activeIntervalRequests.filter { computeEffectiveInterval() < interval }.map { },
                    foregroundState.isForegrounded.filter { it && !foregroundedAtStart }.map { },
                ).first()
            }
        }

        /** Runs [block] under [lock] only if this loop's generation is still current. */
        private inline fun commit(
            gen: Long,
            block: () -> Unit,
        ): Boolean =
            synchronized(lock) {
                if (gen != generation) return false
                block()
                true
            }

        /** One poll. Returns false when the loop has been superseded by [stop]. */
        private suspend fun tick(gen: Long): Boolean {
            val startRev = _latestRev
            var maxRev = startRev
            val allEntries = mutableListOf<ChatLogEntry>()
            var cursor = startRev
            var hasMore = true
            var error: Throwable? = null

            while (hasMore) {
                val result = repo.getLog(cursor)
                result.fold(
                    onSuccess = { page ->
                        if (page.entries.isEmpty() || page.cursor == cursor) {
                            hasMore = false
                        } else {
                            for (entry in page.entries) {
                                if (entry.rev.isNotEmpty()) {
                                    val currentMax = maxRev
                                    if (currentMax == null || entry.rev > currentMax) {
                                        maxRev = entry.rev
                                    }
                                }
                                allEntries.add(entry)
                            }
                            cursor = page.cursor
                            if (page.cursor == null) {
                                hasMore = false
                            }
                        }
                    },
                    onFailure = { err ->
                        error = err
                        hasMore = false
                    },
                )
            }

            val failure = error
            if (failure != null) Timber.w(failure, "ChatEventBus: Poll tick failed")
            // The events buffer is DROP_OLDEST, so tryEmit never fails or suspends; emitting under
            // the lock makes "still current → advance cursor → emit" atomic with respect to stop().
            return commit(gen) {
                _latestRev = maxRev
                when {
                    failure != null -> _events.tryEmit(BusEvent.Error(failure))
                    allEntries.isNotEmpty() -> _events.tryEmit(BusEvent.Logs(allEntries))
                }
            }
        }

        // Test helper
        internal fun setLatestRevForTest(rev: String?) {
            synchronized(lock) { _latestRev = rev }
        }
    }

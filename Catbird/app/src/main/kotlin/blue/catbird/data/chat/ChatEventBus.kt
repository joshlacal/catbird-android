package blue.catbird.data.chat

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.ChatLogEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Singleton event bus for Bluesky native chat logs (chat.bsky.convo.getLog).
 *
 * Uses adaptive polling cadence ref-counted across active screens.
 */
@Singleton
class ChatEventBus @Inject constructor(
  private val repo: BlueskyConversationRepository,
  private val sessionManager: SessionManager,
  @ApplicationScope private val scope: CoroutineScope,
  @IoDispatcher private val dispatcher: CoroutineDispatcher,
) {

  sealed interface BusEvent {
    data class Logs(val entries: List<ChatLogEntry>) : BusEvent
    data object Connected : BusEvent
    data class Error(val cause: Throwable) : BusEvent
  }

  companion object {
    const val DEFAULT_POLL_MS = 60_000L
    const val ACTIVE_POLL_MS = 4_000L
    const val LIST_SCREEN_POLL_MS = 30_000L
    const val BACKGROUND_POLL_MS = 300_000L
  }

  private val _events = MutableSharedFlow<BusEvent>(
    extraBufferCapacity = 64,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
  )
  val events: SharedFlow<BusEvent> = _events.asSharedFlow()

  private var _latestRev: String? = null
  val latestRev: String?
    get() = _latestRev

  private val activeIntervalRequests = MutableStateFlow<Map<Long, Long>>(emptyMap())
  private val handleSequence = AtomicLong(0)
  private val _appForegrounded = MutableStateFlow(true)
  private var pollJob: Job? = null

  init {
    try {
      scope.launch(dispatcher) {
        try {
          ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
              override fun onStart(owner: LifecycleOwner) {
                _appForegrounded.value = true
                retry()
              }

              override fun onStop(owner: LifecycleOwner) {
                _appForegrounded.value = false
              }
            }
          )
        } catch (_: Throwable) {
          // ProcessLifecycleOwner is not available in unit tests
        }
      }
    } catch (_: Throwable) {
      // Fallback if scope/dispatcher not set up
    }
  }

  fun eventsFor(convoId: String): Flow<BusEvent> = events.mapNotNull { event ->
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
    val base = if (_appForegrounded.value) DEFAULT_POLL_MS else BACKGROUND_POLL_MS
    return if (minRequested != null) minOf(minRequested, base) else base
  }

  fun start() {
    if (pollJob?.isActive == true) return
    pollJob = scope.launch(dispatcher) {
      if (_latestRev == null) {
        val seedResult = repo.getLog(null)
        seedResult.fold(
          onSuccess = { page ->
            _latestRev = page.entries.map { it.rev }.filter { it.isNotEmpty() }.maxOrNull() ?: page.cursor
            _events.emit(BusEvent.Connected)
          },
          onFailure = { error ->
            Timber.e(error, "ChatEventBus: Seed failed")
            _events.emit(BusEvent.Error(error))
          }
        )
      } else {
        _events.emit(BusEvent.Connected)
      }

      while (isActive) {
        val interval = computeEffectiveInterval()
        withTimeoutOrNull(interval) {
          activeIntervalRequests.first { computeEffectiveInterval() < interval }
        }
        if (!isActive) break
        tick()
      }
    }
  }

  fun stop() {
    pollJob?.cancel()
    pollJob = null
    _latestRev = null
  }

  /**
   * Drops the previous account's log cursor. If polling was running it restarts and
   * re-seeds from the new account's log, so no stale cursor is sent to its server.
   */
  fun resetForAccountChange() {
    val wasPolling = pollJob?.isActive == true
    stop()
    if (wasPolling) start()
  }

  fun retry() {
    if (pollJob == null || pollJob?.isActive != true) {
      start()
    } else {
      scope.launch(dispatcher) {
        tick()
      }
    }
  }

  private suspend fun tick() {
    val currentCursor = _latestRev
    val allEntries = mutableListOf<ChatLogEntry>()
    var cursor = currentCursor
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
                val currentMax = _latestRev
                if (currentMax == null || entry.rev > currentMax) {
                  _latestRev = entry.rev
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
        }
      )
    }

    if (error != null) {
      Timber.w(error, "ChatEventBus: Poll tick failed")
      _events.emit(BusEvent.Error(error!!))
    } else {
      if (allEntries.isNotEmpty()) {
        _events.emit(BusEvent.Logs(allEntries))
      }
    }
  }

  // Test helper
  internal fun setLatestRevForTest(rev: String?) {
    _latestRev = rev
  }

  internal fun setAppForegroundedForTest(foregrounded: Boolean) {
    _appForegrounded.value = foregrounded
  }
}

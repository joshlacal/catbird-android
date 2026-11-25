package blue.catbird.data.notifications

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

@Singleton
class UnreadNotificationsManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: NotificationRepository,
    private val notificationPrefsRepository: NotificationPrefsRepository,
    private val accountManager: AccountManager,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val mutex = Mutex()

    private val _badgeLabel = MutableStateFlow("")
    val badgeLabel: StateFlow<String> = _badgeLabel.asStateFlow()

    private val _hasUnread = MutableStateFlow(false)
    val hasUnread: StateFlow<Boolean> = _hasUnread.asStateFlow()

    private var cachedFirstPage: NotificationFeedPage? = null
    private var cachedSyncedAt: Instant? = null
    private var currentUnreadCount: Int = 0

    private val _feedInvalidations = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val feedInvalidations: SharedFlow<Unit> = _feedInvalidations.asSharedFlow()

    private var pollJob: Job? = null
    private val isForegrounded = MutableStateFlow(true)

    init {
        scope.launch {
            try {
                ProcessLifecycleOwner.get().lifecycle.addObserver(
                    object : DefaultLifecycleObserver {
                        override fun onStart(owner: LifecycleOwner) {
                            isForegrounded.value = true
                        }
                        override fun onStop(owner: LifecycleOwner) {
                            isForegrounded.value = false
                        }
                    }
                )
            } catch (_: Throwable) {
                // ProcessLifecycleOwner not available in unit tests
            }
        }

        scope.launch {
            accountManager.currentDid.collect { did ->
                mutex.withLock {
                    cachedFirstPage = null
                    cachedSyncedAt = null
                    currentUnreadCount = 0
                    _badgeLabel.value = ""
                    _hasUnread.value = false
                }
                restartPolling(did != null)
                if (did != null) {
                    checkUnread(invalidate = true)
                }
            }
        }
    }

    private fun restartPolling(hasSession: Boolean) {
        pollJob?.cancel()
        if (!hasSession) return
        pollJob = scope.launch {
            while (true) {
                delay(30_000L)
                if (!isForegrounded.value) continue
                if (currentUnreadCount >= 30) continue
                if (currentUnreadCount > 0 && Random.nextBoolean()) continue

                checkUnread(invalidate = false, isPoll = true)
            }
        }
    }

    suspend fun checkUnread(invalidate: Boolean = false, isPoll: Boolean = false) {
        if (accountManager.currentDid.value == null) return
        mutex.withLock {
            val isPriority = notificationPrefsRepository.isPriorityEnabled.value
            val shouldHydrate = !isPoll || invalidate
            val result = repository.getFeedPage(
                filter = NotificationFilter.ALL,
                cursor = null,
                limit = 40,
                hydrateSubjects = shouldHydrate,
                priority = if (isPriority) true else null,
            )
            result.onSuccess { page ->
                currentUnreadCount = page.unreadCountOnPage
                if (shouldHydrate) {
                    val hasUnhydratedPost = page.items.any { item ->
                        item.subjectPost == null && item.subjectUri?.contains("app.bsky.feed.post") == true
                    }
                    cachedFirstPage = if (hasUnhydratedPost) null else page
                } else if (
                    cachedFirstPage != null && (
                        page.items.firstOrNull()?.key != cachedFirstPage?.items?.firstOrNull()?.key ||
                            page.unreadCountOnPage != cachedFirstPage?.unreadCountOnPage ||
                            page.items.firstOrNull()?.additional?.size != cachedFirstPage?.items?.firstOrNull()?.additional?.size
                        )
                ) {
                    cachedFirstPage = null
                }
                val maxIndexedAt = page.items.maxOfOrNull { it.primary.indexedAtInstant }
                cachedSyncedAt = if (maxIndexedAt != null && maxIndexedAt.isAfter(page.seenAt)) {
                    maxIndexedAt
                } else {
                    page.seenAt
                }

                val formatted = when {
                    currentUnreadCount <= 0 -> ""
                    currentUnreadCount >= 30 -> "30+"
                    else -> currentUnreadCount.toString()
                }
                _badgeLabel.value = formatted
                _hasUnread.value = currentUnreadCount > 0
            }.onFailure {
                Timber.w(it, "Failed to check unread notifications")
            }
        }
    }

    suspend fun markAllRead() {
        mutex.withLock {
            val syncTime = cachedSyncedAt ?: Instant.now()
            repository.markAllSeen(syncTime)
            currentUnreadCount = 0
            _badgeLabel.value = ""
            _hasUnread.value = false
            try {
                NotificationManagerCompat.from(context).cancel(SOCIAL_NOTIFICATION_TAG, 0)
            } catch (_: Exception) {}
        }
    }

    fun consumeCachedFirstPage(): NotificationFeedPage? {
        val page = cachedFirstPage
        cachedFirstPage = null
        return page
    }

    fun invalidateCache() {
        cachedFirstPage = null
        _feedInvalidations.tryEmit(Unit)
    }

    companion object {
        const val SOCIAL_NOTIFICATION_TAG = "bsky-social"
    }
}

package blue.catbird.data.notifications

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.lifecycle.AppForegroundState
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

@Singleton
class UnreadNotificationsManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val repository: NotificationRepository,
        private val notificationPrefsRepository: NotificationPrefsRepository,
        private val accountManager: AccountManager,
        @ApplicationScope private val scope: CoroutineScope,
        appForegroundState: AppForegroundState,
    ) {
        /**
         * Short-lived lock protecting ONLY in-memory badge/cache/epoch fields.
         * Never held across suspending network calls.
         */
        private val stateLock = Any()

        private val _badgeLabel = MutableStateFlow("")
        val badgeLabel: StateFlow<String> = _badgeLabel.asStateFlow()

        private val _hasUnread = MutableStateFlow(false)
        val hasUnread: StateFlow<Boolean> = _hasUnread.asStateFlow()

        private var activeDid: String? = accountManager.currentDid.value
        private var stateGeneration: Long = 0L
        private var cacheGeneration: Long = 0L
        private var cachedFirstPage: NotificationFeedPage? = null
        private var cachedSyncedAt: Instant? = null
        private var currentUnreadCount: Int = 0

        private val _feedInvalidations = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val feedInvalidations: SharedFlow<Unit> = _feedInvalidations.asSharedFlow()

        private var pollJob: Job? = null

        /** Shared process state; registering a lifecycle observer here ran off the main thread. */
        private val isForegrounded = appForegroundState.isForegrounded

        private data class FetchSnapshot(
            val did: String,
            val stateGeneration: Long,
            val cacheGeneration: Long,
            val isPriority: Boolean,
            val shouldHydrate: Boolean,
        )

        init {
            scope.launch {
                accountManager.currentDid.collectLatest { did ->
                    synchronized(stateLock) {
                        activeDid = did
                        stateGeneration++
                        cacheGeneration++
                        cachedFirstPage = null
                        cachedSyncedAt = null
                        currentUnreadCount = 0
                        _badgeLabel.value = ""
                        _hasUnread.value = false
                    }
                    // Any notifications screen still observing must drop the previous account's list.
                    _feedInvalidations.tryEmit(Unit)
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
            pollJob =
                scope.launch {
                    while (true) {
                        delay(30_000L)
                        if (!isForegrounded.value) continue
                        val unread = synchronized(stateLock) { currentUnreadCount }
                        if (unread >= 30) continue
                        if (unread > 0 && Random.nextBoolean()) continue

                        checkUnread(invalidate = false, isPoll = true)
                    }
                }
        }

        suspend fun checkUnread(
            invalidate: Boolean = false,
            isPoll: Boolean = false,
        ) {
            val currentDid = accountManager.currentDid.value ?: return
            val snapshot =
                synchronized(stateLock) {
                    if (activeDid != currentDid) {
                        activeDid = currentDid
                    }
                    FetchSnapshot(
                        did = currentDid,
                        stateGeneration = stateGeneration,
                        cacheGeneration = cacheGeneration,
                        isPriority = notificationPrefsRepository.isPriorityEnabled.value,
                        shouldHydrate = !isPoll || invalidate,
                    )
                }

            val result =
                repository.getFeedPage(
                    filter = NotificationFilter.ALL,
                    cursor = null,
                    limit = 40,
                    hydrateSubjects = snapshot.shouldHydrate,
                    priority = if (snapshot.isPriority) true else null,
                )

            result
                .onSuccess { page ->
                    synchronized(stateLock) {
                        if (stateGeneration != snapshot.stateGeneration ||
                            activeDid != snapshot.did ||
                            accountManager.currentDid.value != snapshot.did
                        ) {
                            return@synchronized
                        }

                        currentUnreadCount = page.unreadCountOnPage
                        if (cacheGeneration == snapshot.cacheGeneration) {
                            if (snapshot.shouldHydrate) {
                                val hasUnhydratedPost =
                                    page.items.any { item ->
                                        item.subjectPost == null && item.subjectUri?.contains("app.bsky.feed.post") == true
                                    }
                                cachedFirstPage = if (hasUnhydratedPost) null else page
                            } else if (
                                cachedFirstPage != null &&
                                (
                                    page.items.firstOrNull()?.key != cachedFirstPage?.items?.firstOrNull()?.key ||
                                        page.unreadCountOnPage != cachedFirstPage?.unreadCountOnPage ||
                                        page.items
                                            .firstOrNull()
                                            ?.additional
                                            ?.size !=
                                        cachedFirstPage
                                            ?.items
                                            ?.firstOrNull()
                                            ?.additional
                                            ?.size
                                )
                            ) {
                                cachedFirstPage = null
                            }
                        }
                        val maxIndexedAt = page.items.maxOfOrNull { it.primary.indexedAtInstant }
                        cachedSyncedAt =
                            if (maxIndexedAt != null && maxIndexedAt.isAfter(page.seenAt)) {
                                maxIndexedAt
                            } else {
                                page.seenAt
                            }

                        val formatted =
                            when {
                                currentUnreadCount <= 0 -> ""
                                currentUnreadCount >= 30 -> "30+"
                                else -> currentUnreadCount.toString()
                            }
                        _badgeLabel.value = formatted
                        _hasUnread.value = currentUnreadCount > 0
                    }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Timber.w(e, "Failed to check unread notifications")
                }
        }

        suspend fun markAllRead() {
            val syncTime =
                synchronized(stateLock) {
                    stateGeneration++
                    cacheGeneration++
                    val ts = cachedSyncedAt ?: Instant.now()
                    currentUnreadCount = 0
                    _badgeLabel.value = ""
                    _hasUnread.value = false
                    ts
                }
            try {
                NotificationManagerCompat.from(context).cancel(SOCIAL_NOTIFICATION_TAG, 0)
            } catch (_: Exception) {
            }
            repository.markAllSeen(syncTime)
        }

        fun consumeCachedFirstPage(): NotificationFeedPage? =
            synchronized(stateLock) {
                val page = cachedFirstPage
                cachedFirstPage = null
                page
            }

        fun invalidateCache() {
            synchronized(stateLock) {
                cacheGeneration++
                cachedFirstPage = null
            }
            _feedInvalidations.tryEmit(Unit)
        }

        companion object {
            const val SOCIAL_NOTIFICATION_TAG = "bsky-social"
        }
    }

package blue.catbird.feature.notifications

import android.content.Context
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsPriorityFilterStressTest {
    private val context = mockk<Context>(relaxed = true)
    private val repository = mockk<NotificationRepository>(relaxed = true)
    private val notificationPrefsRepository = mockk<NotificationPrefsRepository>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val isPriorityEnabledFlow = MutableStateFlow(false)
    private val currentDidFlow = MutableStateFlow<String?>("did:plc:me")
    private val testDispatcher = StandardTestDispatcher()

    private fun mockPage(unreadCount: Int): NotificationFeedPage {
        val now = Instant.parse("2026-08-24T12:00:00Z")
        val items =
            if (unreadCount == 0) {
                emptyList()
            } else {
                (1..unreadCount).map { i ->
                    NotificationItem(
                        key = "item_$i",
                        type = NotificationType.POST_LIKE,
                        primary =
                            AppNotification(
                                uri = "at://did:plc:user$i/like/$i",
                                cid = "cid-$i",
                                author = NotificationAuthor("did:plc:user$i", "user$i", "User $i", null),
                                reason = NotificationReason.LIKE,
                                reasonSubject = "at://did:plc:me/post/1",
                                record = null,
                                isRead = false,
                                indexedAt = now.toString(),
                            ),
                        additional = emptyList(),
                    )
                }
            }

        return NotificationFeedPage(
            items = items,
            cursor = "cursor_1",
            seenAt = now,
            unreadCountOnPage = unreadCount,
        )
    }

    private fun createUnreadManager(scope: CoroutineScope): UnreadNotificationsManager {
        return UnreadNotificationsManager(
            context = context,
            repository = repository,
            notificationPrefsRepository = notificationPrefsRepository,
            accountManager = accountManager,
            scope = scope,
            appForegroundState =
                blue.catbird.data.lifecycle
                    .MutableAppForegroundState(),
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { notificationPrefsRepository.isPriorityEnabled } returns isPriorityEnabledFlow
        every { accountManager.currentDid } returns currentDidFlow
        coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(mockPage(0))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `unread badge calculation formats counts from 0 to 100 correctly under priority filter`() =
        runTest(testDispatcher) {
            val manager = createUnreadManager(backgroundScope)
            runCurrent()

            // Case 1: 0 unread
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(mockPage(0))
            manager.checkUnread(invalidate = true)
            runCurrent()
            assertEquals("", manager.badgeLabel.value)
            assertFalse(manager.hasUnread.value)

            // Case 2: 1 unread with priority = false (passes priority = null)
            isPriorityEnabledFlow.value = false
            coEvery {
                repository.getFeedPage(
                    filter = NotificationFilter.ALL,
                    cursor = null,
                    limit = 40,
                    hydrateSubjects = true,
                    priority = null,
                )
            } returns Result.success(mockPage(1))

            manager.checkUnread(invalidate = true)
            runCurrent()
            assertEquals("1", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
            coVerify {
                repository.getFeedPage(
                    filter = NotificationFilter.ALL,
                    cursor = null,
                    limit = 40,
                    hydrateSubjects = true,
                    priority = null,
                )
            }

            // Case 3: 29 unread with priority = true (passes priority = true)
            isPriorityEnabledFlow.value = true
            coEvery {
                repository.getFeedPage(
                    filter = NotificationFilter.ALL,
                    cursor = null,
                    limit = 40,
                    hydrateSubjects = true,
                    priority = true,
                )
            } returns Result.success(mockPage(29))

            manager.checkUnread(invalidate = true)
            runCurrent()
            assertEquals("29", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
            coVerify {
                repository.getFeedPage(
                    filter = NotificationFilter.ALL,
                    cursor = null,
                    limit = 40,
                    hydrateSubjects = true,
                    priority = true,
                )
            }

            // Case 4: 30 unread -> displays "30+"
            coEvery {
                repository.getFeedPage(
                    NotificationFilter.ALL,
                    cursor = null,
                    limit = 40,
                    hydrateSubjects = true,
                    priority = any(),
                )
            } returns
                Result.success(mockPage(30))
            manager.checkUnread(invalidate = true)
            runCurrent()
            assertEquals("30+", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)

            // Case 5: 100 unread -> displays "30+"
            coEvery {
                repository.getFeedPage(
                    NotificationFilter.ALL,
                    cursor = null,
                    limit = 40,
                    hydrateSubjects = true,
                    priority = any(),
                )
            } returns
                Result.success(mockPage(100))
            manager.checkUnread(invalidate = true)
            runCurrent()
            assertEquals("30+", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
        }

    @Test
    fun `markAllRead clears badge and unread state completely`() =
        runTest(testDispatcher) {
            val manager = createUnreadManager(backgroundScope)
            runCurrent()

            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(mockPage(15))
            manager.checkUnread(invalidate = true)
            runCurrent()
            assertEquals("15", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)

            manager.markAllRead()
            runCurrent()
            assertEquals("", manager.badgeLabel.value)
            assertFalse(manager.hasUnread.value)
            coVerify { repository.markAllSeen(any()) }
        }

    @Test
    fun `cached first page consumption is single use`() =
        runTest(testDispatcher) {
            val manager = createUnreadManager(backgroundScope)
            runCurrent()

            val sample = mockPage(5)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(sample)
            manager.checkUnread(invalidate = true)
            runCurrent()

            val consumedFirst = manager.consumeCachedFirstPage()
            assertEquals(sample.items.size, consumedFirst?.items?.size)

            val consumedSecond = manager.consumeCachedFirstPage()
            assertNull(consumedSecond)
        }
}

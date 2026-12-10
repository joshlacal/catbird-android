package blue.catbird.data.notifications

import android.content.Context
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class UnreadNotificationsManagerTest {
    private val context = mockk<Context>(relaxed = true)
    private val repository = mockk<NotificationRepository>(relaxed = true)
    private val notificationPrefsRepository = mockk<NotificationPrefsRepository>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)
    private val currentDidFlow = MutableStateFlow<String?>("did:plc:me")
    private val isPriorityEnabledFlow = MutableStateFlow(false)

    private val testDispatcher = StandardTestDispatcher()

    private fun createManager(scope: CoroutineScope): UnreadNotificationsManager {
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
        every { accountManager.currentDid } returns currentDidFlow
        every { notificationPrefsRepository.isPriorityEnabled } returns isPriorityEnabledFlow
        coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(samplePage(0))
    }

    private fun samplePage(unreadCount: Int): NotificationFeedPage {
        val now = Instant.parse("2026-08-24T12:00:00Z")
        val items =
            (1..unreadCount).map { i ->
                NotificationItem(
                    key = "notif-$i",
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
        return NotificationFeedPage(
            items = items,
            cursor = "cursor-1",
            seenAt = now.minusSeconds(60),
            unreadCountOnPage = unreadCount,
        )
    }

    @Test
    fun `badge caps at 30 plus`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns
                Result.success(samplePage(34))

            manager.checkUnread()
            runCurrent()

            assertEquals("30+", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
        }

    @Test
    fun `badge shows exact count below 30`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns
                Result.success(samplePage(7))

            manager.checkUnread()
            runCurrent()

            assertEquals("7", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
        }

    @Test
    fun `badge is empty when unread count is 0`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns
                Result.success(samplePage(0))

            manager.checkUnread()
            runCurrent()

            assertEquals("", manager.badgeLabel.value)
            assertEquals(false, manager.hasUnread.value)
        }

    @Test
    fun `markAllRead clears badge and updates repository`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns
                Result.success(samplePage(5))
            coEvery { repository.markAllSeen(any()) } returns Result.success(Unit)

            manager.checkUnread()
            runCurrent()
            assertEquals("5", manager.badgeLabel.value)

            manager.markAllRead()
            runCurrent()

            assertEquals("", manager.badgeLabel.value)
            assertEquals(false, manager.hasUnread.value)
            coVerify(atLeast = 1) { repository.markAllSeen(any()) }
        }

    @Test
    fun `cached first page is consumed exactly once`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            val page = samplePage(3)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(page)

            manager.checkUnread()
            runCurrent()

            val consumed = manager.consumeCachedFirstPage()
            assertNotNull(consumed)
            assertEquals(3, consumed?.items?.size)

            val secondConsume = manager.consumeCachedFirstPage()
            assertNull(secondConsume)
        }

    @Test
    fun `account switch resets badge and cached page`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns
                Result.success(samplePage(12))

            manager.checkUnread()
            runCurrent()
            assertEquals("12", manager.badgeLabel.value)

            // Switch to null
            currentDidFlow.value = null
            runCurrent()

            // Cache was cleared on switch
            assertNull(manager.consumeCachedFirstPage())
            assertEquals("", manager.badgeLabel.value)
        }

    @Test
    fun `checkUnread passes priority true when priority mode enabled`() =
        runTest(testDispatcher) {
            isPriorityEnabledFlow.value = true
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), priority = true) } returns
                Result.success(samplePage(4))

            manager.checkUnread()
            runCurrent()

            assertEquals("4", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
            coVerify { repository.getFeedPage(any(), any(), any(), any(), priority = true) }
        }

    @Test
    fun `background poll does not overwrite hydrated cachedFirstPage with unhydrated page`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            val hydratedPage = samplePage(2)
            val unhydratedPollPage = samplePage(2).copy(cursor = "unhydrated-cursor")

            coEvery { repository.getFeedPage(any(), any(), any(), hydrateSubjects = true, any()) } returns
                Result.success(hydratedPage)
            coEvery { repository.getFeedPage(any(), any(), any(), hydrateSubjects = false, any()) } returns
                Result.success(unhydratedPollPage)

            manager.checkUnread(invalidate = true, isPoll = false)
            runCurrent()

            manager.checkUnread(invalidate = false, isPoll = true)
            runCurrent()

            val consumed = manager.consumeCachedFirstPage()
            assertNotNull(consumed)
            assertEquals("cursor-1", consumed?.cursor)
        }

    @Test
    fun `background poll invalidates cachedFirstPage when unreadCountOnPage changes`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            val hydratedPage = samplePage(2)
            val pollPageMarkedRead = samplePage(2).copy(unreadCountOnPage = 0)

            coEvery { repository.getFeedPage(any(), any(), any(), hydrateSubjects = true, any()) } returns
                Result.success(hydratedPage)
            coEvery { repository.getFeedPage(any(), any(), any(), hydrateSubjects = false, any()) } returns
                Result.success(pollPageMarkedRead)

            manager.checkUnread(invalidate = true, isPoll = false)
            runCurrent()

            manager.checkUnread(invalidate = false, isPoll = true)
            runCurrent()

            assertNull(manager.consumeCachedFirstPage())
        }

    @Test
    fun `checkUnread does not cache page with unhydrated post subjects`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            val basePage = samplePage(1)
            val unhydratedPostPage =
                basePage.copy(
                    items =
                        basePage.items.map {
                            it.copy(
                                subjectUri = "at://did:plc:me/app.bsky.feed.post/1",
                                subjectPost = null,
                            )
                        },
                )

            coEvery { repository.getFeedPage(any(), any(), any(), hydrateSubjects = true, any()) } returns
                Result.success(unhydratedPostPage)

            manager.checkUnread(invalidate = true, isPoll = false)
            runCurrent()

            assertNull(manager.consumeCachedFirstPage())
        }

    @Test
    fun `markAllRead clears badge immediately during in-flight getFeedPage and stale poll cannot resurrect it`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(samplePage(6))
            coEvery { repository.markAllSeen(any()) } returns Result.success(Unit)
            runCurrent()
            assertEquals("6", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
            manager.consumeCachedFirstPage()

            // Start a slow poll suspended on pollGate
            val pollGate = CompletableDeferred<Unit>()
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } coAnswers {
                pollGate.await()
                Result.success(samplePage(9))
            }
            val pollJob = launch { manager.checkUnread(invalidate = true, isPoll = false) }
            runCurrent()

            // markAllRead clears badge immediately while getFeedPage is still suspended
            val markStart = currentTime
            manager.markAllRead()
            val clearElapsed = currentTime - markStart

            assertEquals("", manager.badgeLabel.value)
            assertFalse(manager.hasUnread.value)
            assertTrue("Badge clear must complete immediately (<5ms virtual time), took ${clearElapsed}ms", clearElapsed < 5L)

            // Complete the stale in-flight poll; it must NOT restore badge or cachedFirstPage
            pollGate.complete(Unit)
            pollJob.join()
            runCurrent()

            assertEquals("", manager.badgeLabel.value)
            assertFalse(manager.hasUnread.value)
            assertNull(manager.consumeCachedFirstPage())
        }

    @Test
    fun `account switch during in-flight getFeedPage resets state immediately and discards previous account response`() =
        runTest(testDispatcher) {
            val accountAGate = CompletableDeferred<Unit>()
            val accountBPage = samplePage(2)
            var callIndex = 0
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } coAnswers {
                when (callIndex++) {
                    0 -> Result.success(samplePage(10)) // initial Account A load
                    1 -> {
                        accountAGate.await()
                        Result.success(samplePage(15)) // slow Account A poll
                    }
                    else -> Result.success(accountBPage) // Account B load
                }
            }

            val manager = createManager(backgroundScope)
            runCurrent()
            assertEquals("10", manager.badgeLabel.value)

            // Start slow poll for Account A
            val slowAccountAPoll = launch { manager.checkUnread(invalidate = true, isPoll = false) }
            runCurrent()

            // Switch to Account B while Account A poll is suspended
            currentDidFlow.value = "did:plc:accountB"
            runCurrent()
            assertEquals("2", manager.badgeLabel.value)

            // Now release Account A's delayed response; Account B's state must not be overwritten
            accountAGate.complete(Unit)
            slowAccountAPoll.join()
            runCurrent()

            assertEquals("2", manager.badgeLabel.value)
            assertTrue(manager.hasUnread.value)
            assertEquals(2, manager.consumeCachedFirstPage()?.unreadCountOnPage)
        }

    @Test
    fun `markAllRead clears local badge in under 5ms virtual time even when background poll takes 2000ms`() =
        runTest(testDispatcher) {
            val manager = createManager(backgroundScope)
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } returns Result.success(samplePage(8))
            coEvery { repository.markAllSeen(any()) } returns Result.success(Unit)
            runCurrent()
            assertEquals("8", manager.badgeLabel.value)

            // Kick off a 2000ms slow background poll
            coEvery { repository.getFeedPage(any(), any(), any(), any(), any()) } coAnswers {
                delay(2_000L)
                Result.success(samplePage(12))
            }
            val slowPoll = launch { manager.checkUnread(invalidate = false, isPoll = true) }
            runCurrent()

            // markAllRead clears local badge immediately without waiting 2000ms
            val t0 = currentTime
            val markJob = launch { manager.markAllRead() }
            runCurrent()
            val elapsedMs = currentTime - t0

            assertEquals("", manager.badgeLabel.value)
            assertFalse(manager.hasUnread.value)
            assertTrue("Expected < 5ms virtual time, got ${elapsedMs}ms", elapsedMs < 5L)

            // Advance past the 2000ms slow poll and confirm stale response stays discarded
            advanceTimeBy(2_500L)
            runCurrent()
            slowPoll.join()
            markJob.join()
            assertEquals("", manager.badgeLabel.value)
            assertFalse(manager.hasUnread.value)
        }
}

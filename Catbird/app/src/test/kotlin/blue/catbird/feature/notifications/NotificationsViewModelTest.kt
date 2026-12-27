package blue.catbird.feature.notifications

import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPref
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.data.repository.PrefCategory
import blue.catbird.data.repository.PrefInclude
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {
    private val repository = mockk<NotificationRepository>(relaxed = true)
    private val unreadManager = mockk<UnreadNotificationsManager>(relaxed = true)
    private val prefsRepo = mockk<NotificationPrefsRepository>(relaxed = true)
    private val postInteractionService = mockk<PostInteractionService>(relaxed = true)

    private val testDispatcher = StandardTestDispatcher()
    private val feedInvalidationsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val hasUnreadFlow = MutableStateFlow(false)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        NotificationsViewModel.lastActiveTab = NotificationFilter.ALL

        every { unreadManager.feedInvalidations } returns feedInvalidationsFlow
        every { unreadManager.hasUnread } returns hasUnreadFlow
        every { unreadManager.consumeCachedFirstPage() } returns null
        every { prefsRepo.preferences } returns MutableStateFlow(emptyMap())
        every { prefsRepo.isPriorityEnabled } returns MutableStateFlow(false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun samplePage(
        count: Int,
        filter: NotificationFilter,
    ): NotificationFeedPage {
        val now = Instant.parse("2026-08-24T12:00:00Z")
        val items =
            (1..count).map { i ->
                NotificationItem(
                    key = "notif-$i",
                    type = if (filter == NotificationFilter.MENTIONS) NotificationType.MENTION else NotificationType.POST_LIKE,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user$i/post/$i",
                            cid = "cid-$i",
                            author = NotificationAuthor("did:plc:user$i", "user$i", "User $i", null),
                            reason = if (filter == NotificationFilter.MENTIONS) NotificationReason.MENTION else NotificationReason.LIKE,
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
            seenAt = now,
            unreadCountOnPage = count,
        )
    }

    @Test
    fun `in-app preference changes reproject grouped members and preserve the raw page`() =
        runTest {
            val preferences = MutableStateFlow<Map<PrefCategory, NotificationPref>?>(emptyMap())
            every { prefsRepo.preferences } returns preferences
            val page = samplePage(2, NotificationFilter.ALL)
            val first = page.items.first()
            val followed =
                page.items
                    .last()
                    .primary
                    .let { it.copy(author = it.author.copy(isFollowedByViewer = true)) }
            val grouped = first.copy(additional = listOf(followed))
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(page.copy(items = listOf(grouped)))

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()
            preferences.value = mapOf(PrefCategory.LIKE to NotificationPref(false, true, PrefInclude.FOLLOWS))
            advanceUntilIdle()
            val visible =
                vm.uiState.value.items
                    .single()
            assertEquals(grouped.key, visible.key)
            assertEquals(listOf(followed.author), visible.authors)
            preferences.value = mapOf(PrefCategory.LIKE to NotificationPref(true, false))
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.items
                    .isEmpty(),
            )
            assertEquals(page.cursor, vm.uiState.value.cursor)
            preferences.value = emptyMap()
            advanceUntilIdle()
            assertEquals(listOf(grouped), vm.uiState.value.items)
        }

    @Test
    fun `mentions tab never marks notifications read`() =
        runTest {
            NotificationsViewModel.lastActiveTab = NotificationFilter.MENTIONS
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(samplePage(5, NotificationFilter.ALL))
            coEvery { repository.getFeedPage(NotificationFilter.MENTIONS, any(), any(), any(), any()) } returns
                Result.success(samplePage(3, NotificationFilter.MENTIONS))

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()

            coVerify(exactly = 0) { unreadManager.markAllRead() }
            assertEquals(NotificationFilter.MENTIONS, vm.uiState.value.filter)
            assertEquals(3, vm.uiState.value.items.size)
        }

    @Test
    fun `all tab marks read on initial load`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(5, NotificationFilter.ALL))

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()

            coVerify(atLeast = 1) { unreadManager.markAllRead() }
            assertEquals(5, vm.uiState.value.items.size)
        }

    @Test
    fun `tabs maintain isolated items and cursor state`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(10, NotificationFilter.ALL))
            coEvery { repository.getFeedPage(NotificationFilter.MENTIONS, any(), any(), any()) } returns
                Result.success(samplePage(4, NotificationFilter.MENTIONS))

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()
            assertEquals(10, vm.uiState.value.items.size)

            vm.selectTab(NotificationFilter.MENTIONS)
            advanceUntilIdle()
            assertEquals(4, vm.uiState.value.items.size)

            vm.selectTab(NotificationFilter.ALL)
            advanceUntilIdle()
            assertEquals(10, vm.uiState.value.items.size)
        }

    @Test
    fun `feed invalidation refreshes ALL tab`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(5, NotificationFilter.ALL))

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()

            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any()) } returns
                Result.success(samplePage(8, NotificationFilter.ALL))

            feedInvalidationsFlow.tryEmit(Unit)
            advanceUntilIdle()

            assertEquals(8, vm.uiState.value.items.size)
        }

    @Test
    fun `unhydrated cached first page triggers immediate hydrated reload`() =
        runTest {
            val now = Instant.parse("2026-08-24T12:00:00Z")
            val unhydratedItem =
                NotificationItem(
                    key = "notif-unhydrated",
                    type = NotificationType.POST_LIKE,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user1/app.bsky.feed.like/1",
                            cid = "cid-1",
                            author = NotificationAuthor("did:plc:user1", "user1", "User 1", null),
                            reason = NotificationReason.LIKE,
                            reasonSubject = "at://did:plc:me/app.bsky.feed.post/1",
                            record = null,
                            isRead = false,
                            indexedAt = now.toString(),
                        ),
                    subjectUri = "at://did:plc:me/app.bsky.feed.post/1",
                    subjectPost = null,
                )
            val unhydratedPage =
                NotificationFeedPage(
                    items = listOf(unhydratedItem),
                    cursor = "c1",
                    seenAt = now,
                    unreadCountOnPage = 1,
                )
            every { unreadManager.consumeCachedFirstPage() } returns unhydratedPage
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), hydrateSubjects = true, any()) } returns
                Result.success(samplePage(4, NotificationFilter.ALL))

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()

            coVerify(atLeast = 1) { repository.getFeedPage(NotificationFilter.ALL, any(), any(), hydrateSubjects = true, any()) }
            assertEquals(4, vm.uiState.value.items.size)
        }

    @Test
    fun `initial load failure maps through UiErrorMapper without leaking raw exception and recovers on refresh`() =
        runTest {
            val rawException = SocketTimeoutException("Read timed out after 30000ms internal-ip=10.0.0.5")
            val expected = UiErrorMapper.map(rawException)
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returnsMany
                listOf(
                    Result.failure(rawException),
                    Result.success(samplePage(3, NotificationFilter.ALL)),
                )

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()

            val error = vm.uiState.value.error
            assertNotNull(error)
            assertEquals(expected.message, error)
            assertEquals(expected.title, vm.uiState.value.errorTitle)
            assertFalse(error!!.contains("SocketTimeoutException"))
            assertFalse(error.contains("10.0.0.5"))

            vm.refresh()
            advanceUntilIdle()

            assertNull(vm.uiState.value.error)
            assertNull(vm.uiState.value.errorTitle)
            assertEquals(3, vm.uiState.value.items.size)
        }

    @Test
    fun `hasUnreadMentions reflects unread mention items while viewing ALL tab`() =
        runTest {
            val now = Instant.parse("2026-08-24T12:00:00Z")
            val unreadMention =
                NotificationItem(
                    key = "mention-1",
                    type = NotificationType.MENTION,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user1/app.bsky.feed.post/1",
                            cid = "cid-m1",
                            author = NotificationAuthor("did:plc:user1", "user1", "User 1", null),
                            reason = NotificationReason.MENTION,
                            reasonSubject = null,
                            record = null,
                            isRead = false,
                            indexedAt = now.toString(),
                        ),
                )
            val readLike =
                NotificationItem(
                    key = "like-1",
                    type = NotificationType.POST_LIKE,
                    primary =
                        AppNotification(
                            uri = "at://did:plc:user2/app.bsky.feed.like/1",
                            cid = "cid-l1",
                            author = NotificationAuthor("did:plc:user2", "user2", "User 2", null),
                            reason = NotificationReason.LIKE,
                            reasonSubject = "at://did:plc:me/app.bsky.feed.post/1",
                            record = null,
                            isRead = true,
                            indexedAt = now.toString(),
                        ),
                )
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(
                    NotificationFeedPage(
                        items = listOf(unreadMention, readLike),
                        cursor = null,
                        seenAt = now,
                        unreadCountOnPage = 1,
                    ),
                )

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()

            assertEquals(NotificationFilter.ALL, vm.uiState.value.filter)
            assertTrue(vm.uiState.value.hasUnreadMentions)
        }

    @Test
    fun `hasUnreadMentions is false when ALL tab only has unread non-mention items`() =
        runTest {
            coEvery { repository.getFeedPage(NotificationFilter.ALL, any(), any(), any(), any()) } returns
                Result.success(samplePage(3, NotificationFilter.ALL))

            val vm = NotificationsViewModel(repository, unreadManager, prefsRepo, postInteractionService)
            advanceUntilIdle()

            assertEquals(NotificationFilter.ALL, vm.uiState.value.filter)
            assertEquals(false, vm.uiState.value.hasUnreadMentions)
        }
}

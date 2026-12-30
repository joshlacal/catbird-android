package blue.catbird.feature.notifications

import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.repository.NotificationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationFeedPage
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsLoadMoreTest {
    private val repository = mockk<NotificationRepository>(relaxed = true)
    private val unread = mockk<UnreadNotificationsManager>(relaxed = true)
    private val prefs = mockk<NotificationPrefsRepository>(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()
    private val now = Instant.parse("2026-12-10T12:00:00Z")

    private fun item(id: String) =
        NotificationItem(
            key = id,
            type = NotificationType.POST_LIKE,
            primary =
                AppNotification(
                    uri = "at://did:plc:u/like/$id",
                    cid = "cid-$id",
                    author = NotificationAuthor("did:plc:u", "u", "U", null),
                    reason = NotificationReason.LIKE,
                    reasonSubject = "at://did:plc:me/post/$id",
                    record = null,
                    isRead = true,
                    indexedAt = now.toString(),
                ),
            additional = emptyList(),
        )

    private fun page(
        ids: List<String>,
        cursor: String?,
    ) = NotificationFeedPage(items = ids.map(::item), cursor = cursor, seenAt = now, unreadCountOnPage = 0)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { prefs.isPriorityEnabled } returns MutableStateFlow(false)
        every { prefs.preferences } returns MutableStateFlow(emptyMap())
        every { unread.hasUnread } returns MutableStateFlow(false)
        every { unread.feedInvalidations } returns MutableStateFlow(Unit)
        every { unread.consumeCachedFirstPage() } returns null
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun loadMoreRequestsFullPagesAndShowsEachPageBeforeTheBatchFinishes() =
        runTest(testDispatcher) {
            val secondPageGate = CompletableDeferred<Unit>()
            coEvery { repository.getFeedPage(NotificationFilter.ALL, null, any(), any(), any()) } returns
                Result.success(page(listOf("a"), cursor = "c1"))
            // Heavy grouping: each 100-item page yields few rows, so loadMore chains pages.
            coEvery { repository.getFeedPage(NotificationFilter.ALL, "c1", any(), any(), any()) } returns
                Result.success(page(listOf("b", "c"), cursor = "c2"))
            coEvery { repository.getFeedPage(NotificationFilter.ALL, "c2", any(), any(), any()) } coAnswers {
                secondPageGate.await()
                Result.success(page(listOf("d"), cursor = null))
            }

            val vm =
                NotificationsViewModel(
                    repository,
                    unread,
                    prefs,
                    mockk<PostInteractionService>(relaxed = true),
                    mockk<ProfileRepository>(relaxed = true),
                    ProfileShadowManager(),
                )
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()

            // First chained page is already visible while the second is still loading.
            assertEquals(
                listOf("a", "b", "c"),
                vm.uiState.value.items
                    .map { it.key },
            )
            assertTrue(vm.uiState.value.isLoadingMore)

            secondPageGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                listOf("a", "b", "c", "d"),
                vm.uiState.value.items
                    .map { it.key },
            )
            assertFalse(vm.uiState.value.isLoadingMore)
            assertFalse(vm.uiState.value.hasMore)
            coVerify(exactly = 2) {
                repository.getFeedPage(
                    NotificationFilter.ALL,
                    match { it != null },
                    NotificationsViewModel.LOAD_MORE_PAGE_SIZE,
                    true,
                    any(),
                )
            }
        }

    @Test
    fun loadMoreStopsAtThePageCap() =
        runTest(testDispatcher) {
            var n = 0
            coEvery { repository.getFeedPage(NotificationFilter.ALL, null, any(), any(), any()) } returns
                Result.success(page(listOf("first"), cursor = "c0"))
            coEvery { repository.getFeedPage(NotificationFilter.ALL, match { it != null }, any(), any(), any()) } answers {
                n++
                Result.success(page(emptyList(), cursor = "c$n")) // everything grouped/filtered away
            }
            val vm =
                NotificationsViewModel(
                    repository,
                    unread,
                    prefs,
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    ProfileShadowManager(),
                )
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()

            assertEquals(NotificationsViewModel.MAX_LOAD_MORE_PAGES, n)
            assertTrue(vm.uiState.value.hasMore)
            assertFalse(vm.uiState.value.isLoadingMore)
        }

    @Test
    fun refreshRetiresInFlightLoadMoreRejectsNewLoadMoreAndIgnoresStaleCompletion() =
        runTest(testDispatcher) {
            val loadMoreStarted = CompletableDeferred<Unit>()
            val staleLoadMoreGate = CompletableDeferred<Unit>()
            val refreshGate = CompletableDeferred<Unit>()
            var initialCalls = 0

            coEvery { repository.getFeedPage(NotificationFilter.ALL, null, any(), any(), any()) } coAnswers {
                initialCalls++
                if (initialCalls == 1) {
                    Result.success(page(listOf("a"), cursor = "c1"))
                } else {
                    refreshGate.await()
                    Result.success(page(listOf("fresh-1", "fresh-2"), cursor = "c-fresh"))
                }
            }
            coEvery { repository.getFeedPage(NotificationFilter.ALL, "c1", any(), any(), any()) } coAnswers {
                loadMoreStarted.complete(Unit)
                withContext(NonCancellable) {
                    staleLoadMoreGate.await()
                }
                Result.success(page(listOf("stale-b"), cursor = "c2"))
            }

            val vm =
                NotificationsViewModel(
                    repository,
                    unread,
                    prefs,
                    mockk<PostInteractionService>(relaxed = true),
                    mockk<ProfileRepository>(relaxed = true),
                    ProfileShadowManager(),
                )
            advanceUntilIdle()

            vm.loadMore()
            runCurrent()
            loadMoreStarted.await()
            assertTrue(vm.uiState.value.isLoadingMore)

            vm.refresh()
            runCurrent()
            assertTrue(vm.uiState.value.isRefreshing)
            assertFalse(vm.uiState.value.isLoadingMore)

            // Rejects new loadMore() calls while a refresh is in progress.
            vm.loadMore()
            runCurrent()
            assertFalse(vm.uiState.value.isLoadingMore)

            refreshGate.complete(Unit)
            runCurrent()
            assertFalse(vm.uiState.value.isRefreshing)
            assertEquals(listOf("fresh-1", "fresh-2"), vm.itemKeys())
            assertEquals("c-fresh", vm.uiState.value.cursor)

            // Stale loadMore completion after refresh finishes must not overwrite refreshed items.
            staleLoadMoreGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf("fresh-1", "fresh-2"), vm.itemKeys())
            assertEquals("c-fresh", vm.uiState.value.cursor)
            assertFalse(vm.uiState.value.isLoadingMore)
            assertFalse(vm.uiState.value.isRefreshing)
            coVerify(exactly = 1) {
                repository.getFeedPage(NotificationFilter.ALL, match { it != null }, any(), true, any())
            }
        }

    private fun NotificationsViewModel.itemKeys(): List<String> = uiState.value.items.map { it.key }
}

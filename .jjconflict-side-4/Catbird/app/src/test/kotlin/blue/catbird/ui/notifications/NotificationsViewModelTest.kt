package blue.catbird.ui.notifications

import blue.catbird.data.repository.NotificationRepository
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationPage
import blue.catbird.domain.model.NotificationReason
import blue.catbird.feature.notifications.NotificationsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests for [blue.catbird.feature.notifications.NotificationsViewModel].
 *
 * Repaired for the Apr 2026 M3 Expressive rebuild (N12): the pre-rebuild
 * sealed NotificationsUiState (Loading/Success/Error) became a single data
 * class, and the standalone unreadCount StateFlow + markSeen() were folded
 * into the load path (markAllSeen fires after a successful reset load).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var fakeRepository: FakeNotificationRepository
  private lateinit var viewModel: NotificationsViewModel

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    fakeRepository = FakeNotificationRepository()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): NotificationsViewModel {
    return NotificationsViewModel(fakeRepository).also { viewModel = it }
  }

  // ── Loading state ──────────────────────────────────────────────

  @Test
  fun `initial state is loading then transitions to loaded`() = runTest {
    fakeRepository.notificationsResult = Result.success(
      NotificationPage(notifications = emptyList(), cursor = null, hasMore = false)
    )
    val vm = createViewModel()
    // Before advancing, the state should be loading
    assertTrue(vm.uiState.value.isLoading)
    advanceUntilIdle()
    assertFalse(vm.uiState.value.isLoading)
    assertNull(vm.uiState.value.error)
  }

  // ── Error state ────────────────────────────────────────────────

  @Test
  fun `error from repository shows error state`() = runTest {
    fakeRepository.notificationsResult = Result.failure(Exception("Network error"))
    val vm = createViewModel()
    advanceUntilIdle()
    val state = vm.uiState.value
    assertFalse(state.isLoading)
    assertEquals("Network error", state.error)
  }

  // ── Grouping ───────────────────────────────────────────────────

  @Test
  fun `notifications are grouped in loaded state`() = runTest {
    val subject = "at://did:plc:me/app.bsky.feed.post/abc"
    fakeRepository.notificationsResult = Result.success(
      NotificationPage(
        notifications = listOf(
          makeNotification("did:plc:a", NotificationReason.LIKE, subject),
          makeNotification("did:plc:b", NotificationReason.LIKE, subject),
          makeNotification("did:plc:c", NotificationReason.FOLLOW, null),
        ),
        cursor = null,
        hasMore = false,
      )
    )
    val vm = createViewModel()
    advanceUntilIdle()

    val state = vm.uiState.value
    assertEquals(2, state.groups.size)
    assertEquals(2, state.groups[0].count)
    assertEquals(NotificationReason.LIKE, state.groups[0].reason)
    assertEquals(NotificationReason.FOLLOW, state.groups[1].reason)
  }

  // ── Mark seen ──────────────────────────────────────────────────
  // Pre-rebuild the VM exposed markSeen() + an unreadCount StateFlow; the
  // rebuilt VM marks all notifications seen automatically after a successful
  // reset load. The unreadCount flow has no current counterpart.

  @Test
  fun `successful initial load marks notifications seen`() = runTest {
    fakeRepository.notificationsResult = Result.success(
      NotificationPage(notifications = emptyList(), cursor = null, hasMore = false)
    )
    val vm = createViewModel()
    assertFalse(fakeRepository.markSeenCalled)
    advanceUntilIdle()

    assertTrue(fakeRepository.markSeenCalled)
    assertFalse(vm.uiState.value.isLoading)
  }

  @Test
  fun `failed load does not mark notifications seen`() = runTest {
    fakeRepository.notificationsResult = Result.failure(Exception("Network error"))
    createViewModel()
    advanceUntilIdle()

    assertFalse(fakeRepository.markSeenCalled)
  }

  // ── Load more ──────────────────────────────────────────────────

  @Test
  fun `loadMore appends notifications`() = runTest {
    fakeRepository.notificationsResult = Result.success(
      NotificationPage(
        notifications = listOf(makeNotification("did:plc:a", NotificationReason.LIKE, "at://p1")),
        cursor = "cursor1",
        hasMore = true,
      )
    )
    val vm = createViewModel()
    advanceUntilIdle()

    // Set up next page
    fakeRepository.notificationsResult = Result.success(
      NotificationPage(
        notifications = listOf(makeNotification("did:plc:b", NotificationReason.FOLLOW, null)),
        cursor = null,
        hasMore = false,
      )
    )
    vm.loadMore()
    advanceUntilIdle()

    val state = vm.uiState.value
    assertEquals(2, state.groups.size)
    assertEquals(false, state.hasMore)
  }

  @Test
  fun `loadMore is a no-op when there are no more pages`() = runTest {
    fakeRepository.notificationsResult = Result.success(
      NotificationPage(
        notifications = listOf(makeNotification("did:plc:a", NotificationReason.LIKE, "at://p1")),
        cursor = null,
        hasMore = false,
      )
    )
    val vm = createViewModel()
    advanceUntilIdle()

    vm.loadMore()
    advanceUntilIdle()

    assertEquals(1, vm.uiState.value.groups.size)
  }

  // ── Helpers ────────────────────────────────────────────────────

  private fun makeNotification(
    authorDid: String,
    reason: NotificationReason,
    reasonSubject: String?,
  ) = AppNotification(
    uri = "at://$authorDid/notification",
    cid = "cid-$authorDid",
    author = NotificationAuthor(
      did = authorDid,
      handle = "$authorDid.bsky.social",
      displayName = authorDid,
      avatarUrl = null,
    ),
    reason = reason,
    reasonSubject = reasonSubject,
    record = null,
    isRead = false,
    indexedAt = "2024-01-01T00:00:00.000Z",
  )
}

/**
 * Fake [NotificationRepository] for unit tests.
 */
class FakeNotificationRepository : NotificationRepository {

  var notificationsResult: Result<NotificationPage> = Result.success(
    NotificationPage(emptyList(), null, false)
  )
  var unreadCountResult: Result<Int> = Result.success(0)
  var markSeenCalled = false

  override suspend fun getNotifications(cursor: String?, limit: Int): Result<NotificationPage> =
    notificationsResult

  override suspend fun getUnreadCount(): Result<Int> =
    unreadCountResult

  override suspend fun markAllSeen(): Result<Unit> {
    markSeenCalled = true
    return Result.success(Unit)
  }
}

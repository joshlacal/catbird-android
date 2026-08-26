package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.UnreadCounts
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnreadCountsHolderTest {

  private lateinit var fakeRepo: FakeBlueskyConversationRepository
  private lateinit var sessionManager: SessionManager

  @Before
  fun setUp() {
    fakeRepo = FakeBlueskyConversationRepository()
    sessionManager = mockk(relaxed = true)
  }

  private fun createHolder(scope: kotlinx.coroutines.CoroutineScope, scheduler: kotlinx.coroutines.test.TestCoroutineScheduler): UnreadCountsHolder {
    val bus = ChatEventBus(
      repo = fakeRepo,
      sessionManager = sessionManager,
      scope = scope,
      dispatcher = StandardTestDispatcher(scheduler),
    )
    return UnreadCountsHolder(
      repo = fakeRepo,
      bus = bus,
      scope = scope,
    )
  }

  @Test
  fun `refresh updates unread counts from repo`() = runTest {
    val holder = createHolder(backgroundScope, testScheduler)
    fakeRepo.unreadCounts = UnreadCounts(accepted = 7, requests = 3)
    holder.refresh()
    runCurrent()

    assertEquals(7, holder.counts.value.accepted)
    assertEquals(3, holder.counts.value.requests)
  }

  @Test
  fun `optimistic decrement never touches capped counter`() = runTest {
    val holder = createHolder(backgroundScope, testScheduler)
    holder.setForTest(UnreadCounts(accepted = 100, requests = 2))

    holder.optimisticConvoRead(status = "accepted")
    assertEquals(100, holder.counts.value.accepted)

    holder.optimisticConvoRead(status = "request")
    assertEquals(1, holder.counts.value.requests)
  }

  @Test
  fun `optimistic decrement reduces count when below cap`() = runTest {
    val holder = createHolder(backgroundScope, testScheduler)
    holder.setForTest(UnreadCounts(accepted = 5, requests = 3))

    holder.optimisticConvoRead(status = "accepted")
    assertEquals(4, holder.counts.value.accepted)
    assertEquals(3, holder.counts.value.requests)
  }
}

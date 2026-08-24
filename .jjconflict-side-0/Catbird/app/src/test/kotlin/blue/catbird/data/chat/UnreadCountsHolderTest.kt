package blue.catbird.data.chat

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.domain.model.UnreadCounts
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnreadCountsHolderTest {

  private lateinit var fakeRepo: FakeBlueskyConversationRepository
  private lateinit var sessionManager: SessionManager
  private val testDispatcher = StandardTestDispatcher()
  private val testScope = TestScope(testDispatcher)
  private lateinit var bus: ChatEventBus
  private lateinit var holder: UnreadCountsHolder

  @Before
  fun setUp() {
    fakeRepo = FakeBlueskyConversationRepository()
    sessionManager = mockk(relaxed = true)
    bus = ChatEventBus(
      repo = fakeRepo,
      sessionManager = sessionManager,
      scope = testScope,
      dispatcher = testDispatcher,
    )
    holder = UnreadCountsHolder(
      repo = fakeRepo,
      bus = bus,
      scope = testScope,
    )
  }

  @Test
  fun `refresh updates unread counts from repo`() = testScope.runTest {
    fakeRepo.unreadCounts = UnreadCounts(accepted = 7, requests = 3)
    holder.refresh()
    advanceUntilIdle()

    assertEquals(7, holder.counts.value.accepted)
    assertEquals(3, holder.counts.value.requests)
  }

  @Test
  fun `optimistic decrement never touches capped counter`() {
    holder.setForTest(UnreadCounts(accepted = 100, requests = 2))

    holder.optimisticConvoRead(status = "accepted")
    assertEquals(100, holder.counts.value.accepted)

    holder.optimisticConvoRead(status = "request")
    assertEquals(1, holder.counts.value.requests)
  }

  @Test
  fun `optimistic decrement reduces count when below cap`() {
    holder.setForTest(UnreadCounts(accepted = 5, requests = 3))

    holder.optimisticConvoRead(status = "accepted")
    assertEquals(4, holder.counts.value.accepted)
    assertEquals(3, holder.counts.value.requests)
  }
}

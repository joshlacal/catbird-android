package blue.catbird.feature.chat.requests

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatRequestsViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val testScope = TestScope(testDispatcher)

  private lateinit var fakeRepo: FakeBlueskyConversationRepository
  private lateinit var profileRepo: ProfileRepository
  private lateinit var moderationRepo: ModerationRepository
  private lateinit var unreadCountsHolder: UnreadCountsHolder
  private lateinit var sessionManager: SessionManager
  private lateinit var bus: ChatEventBus
  private lateinit var vm: ChatRequestsViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    fakeRepo = FakeBlueskyConversationRepository()
    profileRepo = mockk(relaxed = true)
    moderationRepo = mockk(relaxed = true)
    sessionManager = mockk(relaxed = true)
    bus = ChatEventBus(
      repo = fakeRepo,
      sessionManager = sessionManager,
      scope = testScope,
      dispatcher = testDispatcher,
    )
    unreadCountsHolder = UnreadCountsHolder(
      repo = fakeRepo,
      bus = bus,
      scope = testScope,
    )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): ChatRequestsViewModel {
    return ChatRequestsViewModel(
      repository = fakeRepo,
      profileRepository = profileRepo,
      moderationRepository = moderationRepo,
      unreadCountsHolder = unreadCountsHolder,
      chatEventBus = bus,
    )
  }

  @Test
  fun `refresh loads requests into state`() = runTest {
    fakeRepo.requests = listOf(
      BlueskyConvo(
        id = "r1",
        rev = "1",
        members = emptyList(),
        lastMessage = null,
        unreadCount = 1,
        muted = false,
        status = "request",
      )
    )

    vm = createViewModel()
    advanceUntilIdle()

    assertEquals(1, vm.uiState.value.requests.size)
    assertEquals("r1", vm.uiState.value.requests[0].id)
    assertTrue(vm.uiState.value.hasUnread)
  }

  @Test
  fun `accept optimistically removes request and sets snackbar`() = runTest {
    fakeRepo.requests = listOf(
      BlueskyConvo(
        id = "r1",
        rev = "1",
        members = emptyList(),
        lastMessage = null,
        unreadCount = 1,
        muted = false,
        status = "request",
      )
    )

    vm = createViewModel()
    advanceUntilIdle()

    vm.accept("r1")
    assertTrue(vm.uiState.value.requests.isEmpty())

    advanceUntilIdle()
    assertNotNull(vm.uiState.value.snackbarMessage)
  }

  @Test
  fun `reject optimistically removes request`() = runTest {
    fakeRepo.requests = listOf(
      BlueskyConvo(
        id = "r1",
        rev = "1",
        members = emptyList(),
        lastMessage = null,
        unreadCount = 1,
        muted = false,
        status = "request",
      )
    )

    vm = createViewModel()
    advanceUntilIdle()

    vm.reject("r1")
    assertTrue(vm.uiState.value.requests.isEmpty())

    advanceUntilIdle()
    assertNotNull(vm.uiState.value.snackbarMessage)
  }
}

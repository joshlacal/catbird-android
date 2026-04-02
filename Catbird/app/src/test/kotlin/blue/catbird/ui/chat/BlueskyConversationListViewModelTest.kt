package blue.catbird.ui.chat

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.BlueskyMessage
import blue.catbird.domain.model.BlueskyProfile
import blue.catbird.domain.model.ConvoPage
import blue.catbird.domain.model.MessagePage
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class BlueskyConversationListViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var fakeRepository: FakeBlueskyConversationRepository
  private lateinit var fakeAuth: FakeAuthRepository

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    fakeRepository = FakeBlueskyConversationRepository()
    fakeAuth = FakeAuthRepository()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): BlueskyConversationListViewModel =
    BlueskyConversationListViewModel(fakeRepository, fakeAuth.mockAuthRepository)

  // ── Loading → Success ──────────────────────────────────────────────

  @Test
  fun `initial state is Loading then transitions to Success`() = runTest {
    fakeRepository.listConvosResult = Result.success(
      ConvoPage(conversations = emptyList(), cursor = null)
    )
    fakeAuth.emitAuthenticated("did:plc:me")

    val vm = createViewModel()
    assertTrue(vm.uiState.value is BlueskyConvoListUiState.Loading)
    advanceUntilIdle()
    assertTrue(vm.uiState.value is BlueskyConvoListUiState.Success)
  }

  // ── Error ──────────────────────────────────────────────────────────

  @Test
  fun `error from repository shows Error state`() = runTest {
    fakeRepository.listConvosResult = Result.failure(Exception("Network error"))
    fakeAuth.emitAuthenticated("did:plc:me")

    val vm = createViewModel()
    advanceUntilIdle()
    val state = vm.uiState.value
    assertTrue(state is BlueskyConvoListUiState.Error)
    assertEquals("Network error", (state as BlueskyConvoListUiState.Error).message)
  }

  // ── Refresh ────────────────────────────────────────────────────────

  @Test
  fun `refresh replaces conversation list`() = runTest {
    val convo1 = makeConvo("1", "Alice")
    val convo2 = makeConvo("2", "Bob")
    fakeRepository.listConvosResult = Result.success(
      ConvoPage(conversations = listOf(convo1), cursor = null)
    )
    fakeAuth.emitAuthenticated("did:plc:me")

    val vm = createViewModel()
    advanceUntilIdle()
    assertEquals(1, (vm.uiState.value as BlueskyConvoListUiState.Success).conversations.size)

    // Refresh with new data
    fakeRepository.listConvosResult = Result.success(
      ConvoPage(conversations = listOf(convo1, convo2), cursor = null)
    )
    vm.refreshConversations()
    advanceUntilIdle()
    assertEquals(2, (vm.uiState.value as BlueskyConvoListUiState.Success).conversations.size)
  }

  // ── Delete ─────────────────────────────────────────────────────────

  @Test
  fun `deleteConversation removes it from list`() = runTest {
    val convo = makeConvo("1", "Alice")
    fakeRepository.listConvosResult = Result.success(
      ConvoPage(conversations = listOf(convo), cursor = null)
    )
    fakeRepository.leaveResult = Result.success(Unit)
    fakeAuth.emitAuthenticated("did:plc:me")

    val vm = createViewModel()
    advanceUntilIdle()
    assertEquals(1, (vm.uiState.value as BlueskyConvoListUiState.Success).conversations.size)

    vm.deleteConversation("1")
    advanceUntilIdle()
    assertEquals(0, (vm.uiState.value as BlueskyConvoListUiState.Success).conversations.size)
  }

  // ── Helpers ────────────────────────────────────────────────────────

  private fun makeConvo(id: String, memberName: String) = BlueskyConvo(
    id = id,
    rev = "1",
    members = listOf(
      BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
      BlueskyProfile("did:plc:$memberName", "$memberName.bsky.social", memberName, null),
    ),
    lastMessage = null,
    unreadCount = 0,
    muted = false,
    status = null,
  )
}

// ── Fakes ──────────────────────────────────────────────────────────────

internal class FakeBlueskyConversationRepository : BlueskyConversationRepository {
  var listConvosResult: Result<ConvoPage> = Result.success(ConvoPage(emptyList(), null))
  var getConvoResult: Result<BlueskyConvo> = Result.failure(NotImplementedError())
  var getMessagesResult: Result<MessagePage> = Result.success(MessagePage(emptyList(), null))
  var sendMessageResult: Result<BlueskyMessage> = Result.failure(NotImplementedError())
  var deleteMessageResult: Result<Unit> = Result.success(Unit)
  var leaveResult: Result<Unit> = Result.success(Unit)
  var muteResult: Result<Unit> = Result.success(Unit)
  var unmuteResult: Result<Unit> = Result.success(Unit)
  var getOrCreateResult: Result<BlueskyConvo> = Result.failure(NotImplementedError())
  var searchUsersResult: Result<List<BlueskyProfile>> = Result.success(emptyList())

  override suspend fun listConversations(cursor: String?) = listConvosResult
  override suspend fun getConversation(convoId: String) = getConvoResult
  override suspend fun getMessages(convoId: String, cursor: String?) = getMessagesResult
  override suspend fun sendMessage(convoId: String, text: String) = sendMessageResult
  override suspend fun deleteMessage(convoId: String, messageId: String) = deleteMessageResult
  override suspend fun leaveConversation(convoId: String) = leaveResult
  override suspend fun muteConversation(convoId: String) = muteResult
  override suspend fun unmuteConversation(convoId: String) = unmuteResult
  override suspend fun getOrCreateConversation(memberDids: List<String>) = getOrCreateResult
  override suspend fun searchUsers(query: String, limit: Int) = searchUsersResult
}

internal class FakeAuthRepository {
  private val _authState = MutableStateFlow<AuthState>(AuthState.Unauthenticated)
  val authState: StateFlow<AuthState> = _authState

  val mockAuthRepository: AuthRepository by lazy {
    mockk<AuthRepository>(relaxed = true).also { mock ->
      every { mock.authState } returns _authState
    }
  }

  fun emitAuthenticated(did: String) {
    _authState.value = AuthState.Authenticated(did)
  }
}

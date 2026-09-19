package blue.catbird.ui.chat

import org.junit.Ignore
import org.junit.Test

/**
 * BlueskyConversationViewModel was moved to _trash/ui_old/ in the April 2026 M3 Expressive rebuild. BlueskyConversationRepository survives (covered by data/repository/BlueskyConversationRepositoryTest); the DM conversation UI/ViewModel has not been rebuilt on main.
 *
 * The original test class is preserved verbatim in the comment block at the
 * bottom of this file so it can be revived when the feature is rebuilt.
 * Do not delete; see backlog item N12.
 */
@Ignore("BlueskyConversationViewModel moved to _trash/ui_old in Apr 2026 rebuild; Bluesky DM UI not rebuilt (parity work on codex/android-chat-parity-core) — 2026-06-09, N12")
class BlueskyConversationViewModelTest {
    @Test
    fun placeholderUntilFeatureIsRebuilt() {
        // Intentionally empty: class-level @Ignore keeps this suite skipped.
    }
}

/* ───────────────────── Original pre-rebuild tests (commented) ───────────────────── */
// package blue.catbird.ui.chat
// 
// import androidx.lifecycle.SavedStateHandle
// import blue.catbird.domain.model.BlueskyConvo
// import blue.catbird.domain.model.BlueskyMessage
// import blue.catbird.domain.model.BlueskyProfile
// import blue.catbird.domain.model.MessagePage
// import kotlinx.coroutines.Dispatchers
// import kotlinx.coroutines.ExperimentalCoroutinesApi
// import kotlinx.coroutines.test.StandardTestDispatcher
// import kotlinx.coroutines.test.advanceTimeBy
// import kotlinx.coroutines.test.advanceUntilIdle
// import kotlinx.coroutines.test.resetMain
// import kotlinx.coroutines.test.runTest
// import kotlinx.coroutines.test.setMain
// import org.junit.After
// import org.junit.Assert.assertEquals
// import org.junit.Assert.assertTrue
// import org.junit.Before
// import org.junit.Test
// import java.util.Date
// 
// @OptIn(ExperimentalCoroutinesApi::class)
// class BlueskyConversationViewModelTest {
// 
//   private val testDispatcher = StandardTestDispatcher()
//   private lateinit var fakeRepository: FakeBlueskyConversationRepository
//   private lateinit var fakeAuth: FakeAuthRepository
// 
//   @Before
//   fun setup() {
//     Dispatchers.setMain(testDispatcher)
//     fakeRepository = FakeBlueskyConversationRepository()
//     fakeAuth = FakeAuthRepository()
//   }
// 
//   @After
//   fun tearDown() {
//     Dispatchers.resetMain()
//   }
// 
//   private fun createViewModel(convoId: String = "convo-1"): BlueskyConversationViewModel {
//     val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
//     return BlueskyConversationViewModel(fakeRepository, fakeAuth.mockAuthRepository, savedState)
//   }
// 
//   // ── Loading → Success ──────────────────────────────────────────────
// 
//   @Test
//   fun `loads messages on auth`() = runTest {
//     val convo = makeConvo("convo-1")
//     val messages = listOf(
//       makeMessage("m1", "Hello", isFromMe = false),
//       makeMessage("m2", "Hi there", isFromMe = true),
//     )
//     fakeRepository.getConvoResult = Result.success(convo)
//     fakeRepository.getMessagesResult = Result.success(
//       MessagePage(messages = messages, cursor = null)
//     )
//     fakeAuth.emitAuthenticated("did:plc:me")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
// 
//     val state = vm.uiState.value
//     assertTrue(state is BlueskyConvoUiState.Success)
//     assertEquals(2, (state as BlueskyConvoUiState.Success).messages.size)
//   }
// 
//   // ── Send message ───────────────────────────────────────────────────
// 
//   @Test
//   fun `sendMessage adds optimistic message then confirms`() = runTest {
//     val convo = makeConvo("convo-1")
//     fakeRepository.getConvoResult = Result.success(convo)
//     fakeRepository.getMessagesResult = Result.success(MessagePage(emptyList(), null))
// 
//     val confirmed = makeMessage("confirmed-id", "Test message", isFromMe = true)
//     fakeRepository.sendMessageResult = Result.success(confirmed)
//     fakeAuth.emitAuthenticated("did:plc:me")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
// 
//     vm.updateInputText("Test message")
//     vm.sendMessage()
// 
//     // After send, optimistic message should appear immediately
//     val afterSend = vm.uiState.value as BlueskyConvoUiState.Success
//     assertEquals(1, afterSend.messages.size)
//     assertTrue(afterSend.messages.first().isPending)
// 
//     advanceUntilIdle()
// 
//     // After confirmation, message should no longer be pending
//     val afterConfirm = vm.uiState.value as BlueskyConvoUiState.Success
//     assertEquals(1, afterConfirm.messages.size)
//     assertEquals("confirmed-id", afterConfirm.messages.first().id)
//     assertTrue(!afterConfirm.messages.first().isPending)
//   }
// 
//   // ── Polling ────────────────────────────────────────────────────────
// 
//   @Test
//   fun `polling picks up new messages`() = runTest {
//     val convo = makeConvo("convo-1")
//     val initialMessages = listOf(makeMessage("m1", "Hello", isFromMe = false))
//     fakeRepository.getConvoResult = Result.success(convo)
//     fakeRepository.getMessagesResult = Result.success(
//       MessagePage(messages = initialMessages, cursor = null)
//     )
//     fakeAuth.emitAuthenticated("did:plc:me")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
// 
//     assertEquals(1, (vm.uiState.value as BlueskyConvoUiState.Success).messages.size)
// 
//     // New message arrives via poll
//     val newMessages = listOf(
//       makeMessage("m2", "New message!", isFromMe = false),
//       makeMessage("m1", "Hello", isFromMe = false),
//     )
//     fakeRepository.getMessagesResult = Result.success(
//       MessagePage(messages = newMessages, cursor = null)
//     )
// 
//     advanceTimeBy(6_000) // past poll interval
//     advanceUntilIdle()
// 
//     assertEquals(2, (vm.uiState.value as BlueskyConvoUiState.Success).messages.size)
//   }
// 
//   // ── Error state ────────────────────────────────────────────────────
// 
//   @Test
//   fun `error loading conversation shows Error state`() = runTest {
//     fakeRepository.getConvoResult = Result.failure(Exception("Connection error"))
//     fakeAuth.emitAuthenticated("did:plc:me")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
// 
//     val state = vm.uiState.value
//     assertTrue(state is BlueskyConvoUiState.Error)
//     assertEquals("Connection error", (state as BlueskyConvoUiState.Error).message)
//   }
// 
//   // ── Helpers ────────────────────────────────────────────────────────
// 
//   private fun makeConvo(id: String) = BlueskyConvo(
//     id = id,
//     rev = "1",
//     members = listOf(
//       BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
//       BlueskyProfile("did:plc:other", "other.bsky.social", "Other", null),
//     ),
//     lastMessage = null,
//     unreadCount = 0,
//     muted = false,
//     status = null,
//   )
// 
//   private fun makeMessage(id: String, text: String, isFromMe: Boolean) = BlueskyMessage(
//     id = id,
//     rev = "1",
//     senderDid = if (isFromMe) "did:plc:me" else "did:plc:other",
//     text = text,
//     sentAt = Date(),
//     isFromMe = isFromMe,
//   )
// }

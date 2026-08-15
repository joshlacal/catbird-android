package blue.catbird.ui.chat

import org.junit.Ignore
import org.junit.Test

/**
 * UnifiedChatViewModel (which merged Bluesky-DM and MLS unread counts) was moved to _trash/ui_old/ in the April 2026 M3 Expressive rebuild. The rebuilt chat feature exposes only feature.chat.ConversationListViewModel (MLS).
 *
 * The original test class is preserved verbatim in the comment block at the
 * bottom of this file so it can be revived when the feature is rebuilt.
 * Do not delete; see backlog item N12.
 */
@Ignore("UnifiedChatViewModel (unified DM+MLS unread counts) moved to _trash/ui_old in Apr 2026 rebuild; no current counterpart — 2026-06-09, N12")
class UnifiedChatViewModelTest {
    @Test
    fun placeholderUntilFeatureIsRebuilt() {
        // Intentionally empty: class-level @Ignore keeps this suite skipped.
    }
}

/* ───────────────────── Original pre-rebuild tests (commented) ───────────────────── */
// package blue.catbird.ui.chat
// 
// import blue.catbird.data.auth.AuthState
// import blue.catbird.domain.model.BlueskyConvo
// import blue.catbird.domain.model.BlueskyProfile
// import blue.catbird.domain.model.ConvoPage
// import kotlinx.coroutines.Dispatchers
// import kotlinx.coroutines.ExperimentalCoroutinesApi
// import kotlinx.coroutines.test.StandardTestDispatcher
// import kotlinx.coroutines.test.advanceUntilIdle
// import kotlinx.coroutines.test.resetMain
// import kotlinx.coroutines.test.runTest
// import kotlinx.coroutines.test.setMain
// import org.junit.After
// import org.junit.Assert.assertEquals
// import org.junit.Before
// import org.junit.Test
// 
// @OptIn(ExperimentalCoroutinesApi::class)
// class UnifiedChatViewModelTest {
// 
//   private val testDispatcher = StandardTestDispatcher()
//   private lateinit var fakeRepository: FakeBlueskyConversationRepository
//   private lateinit var fakeAuth: FakeAuthRepository
//   private var fakeMlsUnreadCount = 0
// 
//   @Before
//   fun setup() {
//     Dispatchers.setMain(testDispatcher)
//     fakeRepository = FakeBlueskyConversationRepository()
//     fakeAuth = FakeAuthRepository()
//     fakeMlsUnreadCount = 0
//   }
// 
//   @After
//   fun tearDown() {
//     Dispatchers.resetMain()
//   }
// 
//   /**
//    * Creates a testable subclass that overrides [fetchMlsUnreadCount]
//    * to return [fakeMlsUnreadCount] without needing DatabaseProvider.
//    */
//   private fun createViewModel(): UnifiedChatViewModel {
//     // The existing FakeAuthRepository pattern uses `throw` for constructor
//     // args that are stored but never accessed during tests. We follow the
//     // same pattern here: fetchMlsUnreadCount is overridden so
//     // DatabaseProvider.getDatabase() is never called.
//     @Suppress("UNREACHABLE_CODE")
//     return object : UnifiedChatViewModel(
//       blueskyRepository = fakeRepository,
//       authRepository = fakeAuth.mockAuthRepository,
//       databaseProvider = blue.catbird.di.DatabaseProvider(
//         context = throw IllegalStateException("test stub"),
//       ),
//     ) {
//       override suspend fun fetchMlsUnreadCount(userDid: String): Int = fakeMlsUnreadCount
//     }
//   }
// 
//   // ── Initial state ─────────────────────────────────────────────────
// 
//   @Test
//   fun `initial state defaults to Messages tab with zero counts`() = runTest {
//     val vm = createViewModel()
//     val state = vm.uiState.value
//     assertEquals(ChatTab.MESSAGES, state.activeTab)
//     assertEquals(0, state.dmUnreadCount)
//     assertEquals(0, state.mlsUnreadCount)
//     assertEquals(0, state.totalUnreadCount)
//   }
// 
//   // ── Tab switching ─────────────────────────────────────────────────
// 
//   @Test
//   fun `selectTab changes active tab`() = runTest {
//     val vm = createViewModel()
//     assertEquals(ChatTab.MESSAGES, vm.uiState.value.activeTab)
// 
//     vm.selectTab(ChatTab.GROUPS)
//     assertEquals(ChatTab.GROUPS, vm.uiState.value.activeTab)
// 
//     vm.selectTab(ChatTab.MESSAGES)
//     assertEquals(ChatTab.MESSAGES, vm.uiState.value.activeTab)
//   }
// 
//   // ── DM unread count ───────────────────────────────────────────────
// 
//   @Test
//   fun `refreshDmUnreadCount sums unread from all conversations`() = runTest {
//     fakeRepository.listConvosResult = Result.success(
//       ConvoPage(
//         conversations = listOf(
//           makeConvo("1", "Alice", unread = 3),
//           makeConvo("2", "Bob", unread = 5),
//           makeConvo("3", "Carol", unread = 0),
//         ),
//         cursor = null,
//       )
//     )
// 
//     val vm = createViewModel()
//     vm.refreshDmUnreadCount()
//     advanceUntilIdle()
// 
//     assertEquals(8, vm.uiState.value.dmUnreadCount)
//   }
// 
//   // ── MLS unread count ──────────────────────────────────────────────
// 
//   @Test
//   fun `refreshMlsUnreadCount reads from provider`() = runTest {
//     fakeMlsUnreadCount = 12
//     fakeAuth.emitAuthenticated("did:plc:test")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
//     vm.refreshMlsUnreadCount()
//     advanceUntilIdle()
// 
//     assertEquals(12, vm.uiState.value.mlsUnreadCount)
//   }
// 
//   // ── Total count aggregation ───────────────────────────────────────
// 
//   @Test
//   fun `totalUnreadCount combines DM and MLS counts`() = runTest {
//     fakeRepository.listConvosResult = Result.success(
//       ConvoPage(
//         conversations = listOf(
//           makeConvo("1", "Alice", unread = 2),
//         ),
//         cursor = null,
//       )
//     )
//     fakeMlsUnreadCount = 7
//     fakeAuth.emitAuthenticated("did:plc:test")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
// 
//     assertEquals(2, vm.uiState.value.dmUnreadCount)
//     assertEquals(7, vm.uiState.value.mlsUnreadCount)
//     assertEquals(9, vm.uiState.value.totalUnreadCount)
//   }
// 
//   // ── Refresh updates counts ────────────────────────────────────────
// 
//   @Test
//   fun `refreshAll updates both counts`() = runTest {
//     fakeRepository.listConvosResult = Result.success(
//       ConvoPage(conversations = listOf(makeConvo("1", "A", unread = 1)), cursor = null)
//     )
//     fakeMlsUnreadCount = 3
//     fakeAuth.emitAuthenticated("did:plc:test")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
//     assertEquals(1, vm.uiState.value.dmUnreadCount)
//     assertEquals(3, vm.uiState.value.mlsUnreadCount)
// 
//     // New data
//     fakeRepository.listConvosResult = Result.success(
//       ConvoPage(
//         conversations = listOf(
//           makeConvo("1", "A", unread = 4),
//           makeConvo("2", "B", unread = 2),
//         ),
//         cursor = null,
//       )
//     )
//     fakeMlsUnreadCount = 10
// 
//     vm.refreshAll()
//     advanceUntilIdle()
// 
//     assertEquals(6, vm.uiState.value.dmUnreadCount)
//     assertEquals(10, vm.uiState.value.mlsUnreadCount)
//     assertEquals(16, vm.uiState.value.totalUnreadCount)
//   }
// 
//   // ── Auth state triggers load ──────────────────────────────────────
// 
//   @Test
//   fun `authentication triggers initial count load`() = runTest {
//     fakeRepository.listConvosResult = Result.success(
//       ConvoPage(conversations = listOf(makeConvo("1", "Alice", unread = 5)), cursor = null)
//     )
//     fakeMlsUnreadCount = 2
// 
//     val vm = createViewModel()
//     // Not authenticated yet — counts should be zero
//     advanceUntilIdle()
// 
//     // Now authenticate
//     fakeAuth.emitAuthenticated("did:plc:user")
//     advanceUntilIdle()
// 
//     assertEquals(5, vm.uiState.value.dmUnreadCount)
//     assertEquals(2, vm.uiState.value.mlsUnreadCount)
//   }
// 
//   // ── Error handling ────────────────────────────────────────────────
// 
//   @Test
//   fun `DM error keeps previous count unchanged`() = runTest {
//     fakeRepository.listConvosResult = Result.success(
//       ConvoPage(conversations = listOf(makeConvo("1", "A", unread = 3)), cursor = null)
//     )
//     fakeAuth.emitAuthenticated("did:plc:test")
// 
//     val vm = createViewModel()
//     advanceUntilIdle()
//     assertEquals(3, vm.uiState.value.dmUnreadCount)
// 
//     // Now make DM refresh fail
//     fakeRepository.listConvosResult = Result.failure(Exception("Network error"))
//     vm.refreshDmUnreadCount()
//     advanceUntilIdle()
// 
//     // Previous count preserved
//     assertEquals(3, vm.uiState.value.dmUnreadCount)
//   }
// 
//   @Test
//   fun `MLS refresh without auth keeps count at zero`() = runTest {
//     val vm = createViewModel()
//     vm.refreshMlsUnreadCount()
//     advanceUntilIdle()
// 
//     assertEquals(0, vm.uiState.value.mlsUnreadCount)
//   }
// 
//   // ── Helpers ───────────────────────────────────────────────────────
// 
//   private fun makeConvo(id: String, memberName: String, unread: Int = 0) = BlueskyConvo(
//     id = id,
//     rev = "1",
//     members = listOf(
//       BlueskyProfile("did:plc:me", "me.bsky.social", "Me", null),
//       BlueskyProfile("did:plc:$memberName", "$memberName.bsky.social", memberName, null),
//     ),
//     lastMessage = null,
//     unreadCount = unread,
//     muted = false,
//     status = null,
//   )
// }

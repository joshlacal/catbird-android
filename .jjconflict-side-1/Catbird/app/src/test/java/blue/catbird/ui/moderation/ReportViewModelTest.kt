package blue.catbird.ui.moderation

import org.junit.Ignore
import org.junit.Test

/**
 * ReportViewModel and ReportUiEvent were moved to _trash/ui_old/ during the April 2026 M3 Expressive rebuild (commit 2226ce4). ModerationRepository survives in data/repository, but the report flow UI/ViewModel has not been rebuilt.
 *
 * The original test class is preserved verbatim in the comment block at the
 * bottom of this file so it can be revived when the feature is rebuilt.
 * Do not delete; see backlog item N12.
 */
@Ignore("ReportViewModel/ReportUiEvent moved to _trash/ui_old in Apr 2026 M3 Expressive rebuild (2226ce4); no report UI rebuilt yet — 2026-06-09, N12")
class ReportViewModelTest {
    @Test
    fun placeholderUntilFeatureIsRebuilt() {
        // Intentionally empty: class-level @Ignore keeps this suite skipped.
    }
}

/* ───────────────────── Original pre-rebuild tests (commented) ───────────────────── */
// package blue.catbird.ui.moderation
// 
// import blue.catbird.data.repository.ModerationRepository
// import blue.catbird.domain.model.ProfilePage
// import blue.catbird.domain.model.ReportSubject
// import blue.catbird.domain.model.ReportType
// import kotlinx.coroutines.Dispatchers
// import kotlinx.coroutines.ExperimentalCoroutinesApi
// import kotlinx.coroutines.flow.first
// import kotlinx.coroutines.test.StandardTestDispatcher
// import kotlinx.coroutines.test.advanceUntilIdle
// import kotlinx.coroutines.test.resetMain
// import kotlinx.coroutines.test.runTest
// import kotlinx.coroutines.test.setMain
// import org.junit.After
// import org.junit.Assert.assertEquals
// import org.junit.Assert.assertFalse
// import org.junit.Assert.assertNull
// import org.junit.Assert.assertTrue
// import org.junit.Before
// import org.junit.Test
// 
// @OptIn(ExperimentalCoroutinesApi::class)
// class ReportViewModelTest {
// 
//     private val testDispatcher = StandardTestDispatcher()
//     private lateinit var fakeRepository: FakeModerationRepository
//     private lateinit var viewModel: ReportViewModel
// 
//     @Before
//     fun setUp() {
//         Dispatchers.setMain(testDispatcher)
//         fakeRepository = FakeModerationRepository()
//     }
// 
//     @After
//     fun tearDown() {
//         Dispatchers.resetMain()
//     }
// 
//     private fun createViewModel(
//         subjectType: String? = "post",
//         subjectUri: String? = "at://did:plc:test/app.bsky.feed.post/abc",
//         subjectCid: String? = "bafytest",
//         subjectDid: String? = null,
//         previewTitle: String? = "Test Post",
//         previewSubtitle: String? = "Post content preview"
//     ): ReportViewModel {
//         val savedStateHandle = androidx.lifecycle.SavedStateHandle(
//             buildMap {
//                 subjectType?.let { put("subjectType", it) }
//                 subjectUri?.let { put("subjectUri", it) }
//                 subjectCid?.let { put("subjectCid", it) }
//                 subjectDid?.let { put("subjectDid", it) }
//                 previewTitle?.let { put("previewTitle", it) }
//                 previewSubtitle?.let { put("previewSubtitle", it) }
//             }
//         )
//         return ReportViewModel(savedStateHandle, fakeRepository)
//     }
// 
//     @Test
//     fun `initial state has post subject from savedStateHandle`() = runTest {
//         viewModel = createViewModel()
//         val state = viewModel.uiState.first()
// 
//         assertTrue(state.subject is ReportSubject.Post)
//         val post = state.subject as ReportSubject.Post
//         assertEquals("at://did:plc:test/app.bsky.feed.post/abc", post.uri)
//         assertEquals("bafytest", post.cid)
//     }
// 
//     @Test
//     fun `initial state has account subject from savedStateHandle`() = runTest {
//         viewModel = createViewModel(
//             subjectType = "account",
//             subjectUri = null,
//             subjectCid = null,
//             subjectDid = "did:plc:testuser"
//         )
//         val state = viewModel.uiState.first()
// 
//         assertTrue(state.subject is ReportSubject.Account)
//         assertEquals("did:plc:testuser", (state.subject as ReportSubject.Account).did)
//     }
// 
//     @Test
//     fun `initial state has subject preview`() = runTest {
//         viewModel = createViewModel()
//         val state = viewModel.uiState.first()
// 
//         assertEquals("Test Post", state.subjectPreview?.title)
//         assertEquals("Post content preview", state.subjectPreview?.subtitle)
//     }
// 
//     @Test
//     fun `canSubmit is false initially`() = runTest {
//         viewModel = createViewModel()
//         assertFalse(viewModel.uiState.first().canSubmit)
//     }
// 
//     @Test
//     fun `selecting reason makes canSubmit true`() = runTest {
//         viewModel = createViewModel()
//         viewModel.onEvent(ReportUiEvent.SelectReason(ReportType.SPAM))
// 
//         assertTrue(viewModel.uiState.first().canSubmit)
//         assertEquals(ReportType.SPAM, viewModel.uiState.first().selectedReasonType)
//     }
// 
//     @Test
//     fun `updating description updates state`() = runTest {
//         viewModel = createViewModel()
//         viewModel.onEvent(ReportUiEvent.UpdateDescription("This is spam"))
// 
//         assertEquals("This is spam", viewModel.uiState.first().description)
//     }
// 
//     @Test
//     fun `submit report calls repository and sets success`() = runTest {
//         fakeRepository.createReportResult = Result.success(Unit)
// 
//         viewModel = createViewModel()
//         viewModel.onEvent(ReportUiEvent.SelectReason(ReportType.SPAM))
//         viewModel.onEvent(ReportUiEvent.UpdateDescription("Obvious spam"))
//         viewModel.onEvent(ReportUiEvent.Submit)
// 
//         advanceUntilIdle()
// 
//         assertTrue(fakeRepository.createReportCalled)
//         assertEquals(ReportType.SPAM.apiValue, fakeRepository.lastReasonType)
//         assertEquals("Obvious spam", fakeRepository.lastReason)
//         assertTrue(viewModel.uiState.first().isSuccess)
//         assertFalse(viewModel.uiState.first().isSubmitting)
//     }
// 
//     @Test
//     fun `submit report handles failure`() = runTest {
//         fakeRepository.createReportResult = Result.failure(RuntimeException("Network error"))
// 
//         viewModel = createViewModel()
//         viewModel.onEvent(ReportUiEvent.SelectReason(ReportType.VIOLATION))
//         viewModel.onEvent(ReportUiEvent.Submit)
// 
//         advanceUntilIdle()
// 
//         assertFalse(viewModel.uiState.first().isSuccess)
//         assertFalse(viewModel.uiState.first().isSubmitting)
//         assertEquals("Network error", viewModel.uiState.first().error)
//     }
// 
//     @Test
//     fun `submit report with empty description sends null reason`() = runTest {
//         fakeRepository.createReportResult = Result.success(Unit)
// 
//         viewModel = createViewModel()
//         viewModel.onEvent(ReportUiEvent.SelectReason(ReportType.RUDE))
//         viewModel.onEvent(ReportUiEvent.Submit)
// 
//         advanceUntilIdle()
// 
//         assertTrue(fakeRepository.createReportCalled)
//         assertEquals(ReportType.RUDE.apiValue, fakeRepository.lastReasonType)
//         assertNull(fakeRepository.lastReason)
//     }
// 
//     @Test
//     fun `dismissError clears error`() = runTest {
//         fakeRepository.createReportResult = Result.failure(RuntimeException("fail"))
// 
//         viewModel = createViewModel()
//         viewModel.onEvent(ReportUiEvent.SelectReason(ReportType.SPAM))
//         viewModel.onEvent(ReportUiEvent.Submit)
//         advanceUntilIdle()
// 
//         assertTrue(viewModel.uiState.first().error != null)
// 
//         viewModel.onEvent(ReportUiEvent.DismissError)
//         assertNull(viewModel.uiState.first().error)
//     }
// 
//     // --- Fake repository ---
// 
//     private class FakeModerationRepository : ModerationRepository {
//         var createReportResult: Result<Unit> = Result.success(Unit)
//         var createReportCalled = false
//         var lastReasonType: String? = null
//         var lastSubject: ReportSubject? = null
//         var lastReason: String? = null
// 
//         override suspend fun createReport(
//             reasonType: String,
//             subject: ReportSubject,
//             reason: String?
//         ): Result<Unit> {
//             createReportCalled = true
//             lastReasonType = reasonType
//             lastSubject = subject
//             lastReason = reason
//             return createReportResult
//         }
// 
//         override suspend fun getMutedAccounts(cursor: String?) =
//             Result.success(ProfilePage(emptyList(), null))
// 
//         override suspend fun getBlockedAccounts(cursor: String?) =
//             Result.success(ProfilePage(emptyList(), null))
// 
//         override suspend fun muteActor(did: String) = Result.success(Unit)
//         override suspend fun unmuteActor(did: String) = Result.success(Unit)
//     }
// }

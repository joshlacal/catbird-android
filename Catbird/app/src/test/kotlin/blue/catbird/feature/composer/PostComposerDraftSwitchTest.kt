package blue.catbird.feature.composer

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.outbox.NoOpOutboxManager
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.repository.DraftSummary
import blue.catbird.data.repository.GifRepository
import blue.catbird.data.repository.LinkResolver
import blue.catbird.data.repository.SearchRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPost
import blue.catbird.services.posting.PostingService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerDraftSwitchTest {
    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>()
    private val searchRepository = mockk<SearchRepository>(relaxed = true)
    private val linkResolver = mockk<LinkResolver>(relaxed = true)
    private val gifRepository = mockk<GifRepository>(relaxed = true)
    private val draftRepository = mockk<DraftRepository>(relaxed = true)
    private val settingsRepository = mockk<blue.catbird.data.settings.SettingsRepository>(relaxed = true)
    private val preferencesRepository = mockk<blue.catbird.data.prefs.PreferencesRepository>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false
        coEvery { draftRepository.list(any()) } returns Result.success(DraftRepository.DraftPage(emptyList(), null))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): PostComposerViewModel =
        PostComposerViewModel(
            savedStateHandle = SavedStateHandle(),
            outboxManager = NoOpOutboxManager,
            postingService = postingService,
            searchRepository = searchRepository,
            linkResolver = linkResolver,
            gifRepository = gifRepository,
            draftRepository = draftRepository,
            settingsRepository = settingsRepository,
            preferencesRepository = preferencesRepository,
            languageSuggester = mockk(relaxed = true),
            atProtoClient = atProtoClient,
            sessionManager = mockk(relaxed = true),
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )

    private fun draftSummary(
        id: String = "srv-other",
        text: String = "Other draft",
    ) = DraftSummary(
        id = id,
        createdAt = "2026-12-09T00:00:00Z",
        updatedAt = "2026-12-09T00:00:00Z",
        draft = AppBskyDraftDefsDraft(posts = listOf(AppBskyDraftDefsDraftPost(text = text))),
        postCount = 1,
        mediaCount = 0,
        hasMissingMedia = false,
        isOriginatingDevice = true,
        previewText = text,
        localRefs = emptySet(),
    )

    @Test
    fun `selectDraft with unsaved edits sets pendingDraftSelection without overwriting composer`() =
        runTest {
            val summary = draftSummary()
            val vm = createViewModel()
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Unsaved work"))
            vm.openDrafts()
            vm.selectDraft(summary)

            assertEquals(summary, vm.uiState.value.pendingDraftSelection)
            assertEquals("Unsaved work", vm.uiState.value.activePost.text)
            assertTrue(vm.uiState.value.showDraftsSheet)
            coVerify(exactly = 0) { draftRepository.loadDraftState(any()) }
        }

    @Test
    fun `selectDraft on clean or empty composer loads draft immediately without confirmation`() =
        runTest {
            val summary = draftSummary(id = "srv-clean", text = "Clean target")
            coEvery { draftRepository.loadDraftState(summary) } returns
                ComposerThreadState(
                    posts = listOf(ComposerPostDraft(id = "restored", text = "Clean target")),
                    draftId = "srv-clean",
                    isDirty = false,
                )

            val vm = createViewModel()
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Temp"))
            vm.dispatch(ComposerAction.UpdateText(postId, ""))
            assertTrue(vm.uiState.value.threadState.isDirty)
            assertFalse(vm.uiState.value.hasUnsavedDraftEdits)

            vm.selectDraft(summary)
            advanceUntilIdle()

            assertNull(vm.uiState.value.pendingDraftSelection)
            assertEquals("Clean target", vm.uiState.value.activePost.text)
            assertEquals("srv-clean", vm.uiState.value.threadState.draftId)
        }

    @Test
    fun `saveAndSwitchDraft saves current post first then restores selected draft`() =
        runTest {
            val summary = draftSummary(id = "srv-next", text = "Next draft")
            val saveDeferred = CompletableDeferred<Result<String>>()
            coEvery { draftRepository.save(any(), null) } coAnswers { saveDeferred.await() }
            coEvery { draftRepository.loadDraftState(summary) } returns
                ComposerThreadState(
                    posts = listOf(ComposerPostDraft(id = "next-1", text = "Next draft")),
                    draftId = "srv-next",
                    isDirty = false,
                )

            val vm = createViewModel()
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Current unsaved"))
            vm.openDrafts()
            vm.selectDraft(summary)
            assertEquals(summary, vm.uiState.value.pendingDraftSelection)

            vm.saveAndSwitchDraft()
            vm.saveAndSwitchDraft()
            advanceTimeBy(1)

            assertTrue(vm.uiState.value.isSavingDraft)
            coVerify(exactly = 1) { draftRepository.save(any(), null) }
            coVerify(exactly = 0) { draftRepository.loadDraftState(any()) }

            saveDeferred.complete(Result.success("saved-current"))
            advanceUntilIdle()

            assertNull(vm.uiState.value.pendingDraftSelection)
            assertFalse(vm.uiState.value.showDraftsSheet)
            assertEquals("Next draft", vm.uiState.value.activePost.text)
            assertEquals("srv-next", vm.uiState.value.threadState.draftId)
            assertFalse(vm.uiState.value.threadState.isDirty)
            coVerify(exactly = 1) { draftRepository.loadDraftState(summary) }
        }

    @Test
    fun `saveAndSwitchDraft failure keeps current post intact and emits error toast`() =
        runTest {
            val summary = draftSummary(id = "srv-next", text = "Next draft")
            coEvery { draftRepository.save(any(), any()) } returns Result.failure(Exception("Network error"))

            val vm = createViewModel()
            advanceUntilIdle()

            val events = mutableListOf<ComposerEvent>()
            val collectJob = launch { vm.events.collect { events.add(it) } }

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Keep me safe"))
            vm.openDrafts()
            vm.selectDraft(summary)
            vm.saveAndSwitchDraft()
            advanceUntilIdle()

            assertNull(vm.uiState.value.pendingDraftSelection)
            assertFalse(vm.uiState.value.showDraftsSheet)
            assertEquals("Keep me safe", vm.uiState.value.activePost.text)
            assertTrue(vm.uiState.value.threadState.isDirty)
            assertTrue(
                events.contains(
                    ComposerEvent.ShowToast("We couldn't save your draft right now. Please try again."),
                ),
            )
            coVerify(exactly = 0) { draftRepository.loadDraftState(any()) }

            collectJob.cancel()
        }

    @Test
    fun `discardAndSwitchDraft cancels pending autosave and restores selected draft`() =
        runTest {
            val summary = draftSummary(id = "srv-discard-target", text = "Target draft")
            coEvery { draftRepository.loadDraftState(summary) } returns
                ComposerThreadState(
                    posts = listOf(ComposerPostDraft(id = "target-1", text = "Target draft")),
                    draftId = "srv-discard-target",
                    isDirty = true,
                )

            val vm = createViewModel()
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Throw away"))
            vm.openDrafts()
            vm.selectDraft(summary)
            assertEquals(summary, vm.uiState.value.pendingDraftSelection)

            vm.discardAndSwitchDraft()
            advanceTimeBy(PostComposerViewModel.AUTOSAVE_DEBOUNCE_MS + 500)
            advanceUntilIdle()

            assertNull(vm.uiState.value.pendingDraftSelection)
            assertFalse(vm.uiState.value.showDraftsSheet)
            assertEquals("Target draft", vm.uiState.value.activePost.text)
            assertEquals("srv-discard-target", vm.uiState.value.threadState.draftId)
            assertFalse(vm.uiState.value.threadState.isDirty)
            coVerify(exactly = 0) { draftRepository.save(any(), any()) }
        }

    @Test
    fun `cancelPendingDraftSwitch clears pending selection and preserves unsaved edits`() =
        runTest {
            val summary = draftSummary()
            val vm = createViewModel()
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Still editing"))
            vm.openDrafts()
            vm.selectDraft(summary)
            assertEquals(summary, vm.uiState.value.pendingDraftSelection)

            vm.cancelPendingDraftSwitch()

            assertNull(vm.uiState.value.pendingDraftSelection)
            assertEquals("Still editing", vm.uiState.value.activePost.text)
            assertTrue(vm.uiState.value.threadState.isDirty)
            coVerify(exactly = 0) { draftRepository.loadDraftState(any()) }
        }
}

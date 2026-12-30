package blue.catbird.feature.composer

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.services.posting.PostingService
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerLanguageAndPersistTest {
    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>(relaxed = true)
    private val draftRepository = mockk<DraftRepository>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns
            MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        languageIdentifierProvider: LanguageIdentifierProvider,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ): PostComposerViewModel =
        PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = draftRepository,
            settingsRepository = settingsRepository,
            preferencesRepository = preferencesRepository,
            languageSuggester = LanguageSuggester(languageIdentifierProvider),
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = context,
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )

    @Test
    fun `50 rapid text edits trigger only one language identification after 400ms`() =
        runTest(testDispatcher) {
            var identifyCalls = 0
            val fakeProvider =
                object : LanguageIdentifierProvider {
                    override suspend fun identifyLanguage(text: String): Pair<String, Float>? {
                        identifyCalls++
                        return Pair("fr", 0.95f)
                    }
                }
            val vm = createViewModel(fakeProvider)
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            val fullText = "bonjour tout le monde comment allez vous aujourdhui!"
            assertTrue(fullText.length >= 50)
            for (i in 1..50) {
                val slice = fullText.substring(0, i)
                vm.onTextChanged(postId, slice, slice.length)
            }

            runCurrent()
            assertEquals("no language call immediately after typing", 0, identifyCalls)

            advanceTimeBy(399)
            runCurrent()
            assertEquals("no language call before 400ms debounce expires", 0, identifyCalls)

            advanceTimeBy(1)
            runCurrent()
            assertEquals("exactly one language call after 400ms", 1, identifyCalls)
            assertEquals(
                "fr",
                vm.uiState.value.suggestedLanguage
                    ?.languageCode,
            )
        }

    @Test
    fun `stale language suggestion is discarded if text changes while inference runs`() =
        runTest(testDispatcher) {
            val inferenceStarted = CompletableDeferred<Unit>()
            val inferenceResult = CompletableDeferred<Pair<String, Float>?>()
            var callCount = 0
            val fakeProvider =
                object : LanguageIdentifierProvider {
                    override suspend fun identifyLanguage(text: String): Pair<String, Float>? {
                        callCount++
                        return if (callCount == 1) {
                            inferenceStarted.complete(Unit)
                            withContext(NonCancellable) {
                                inferenceResult.await()
                            }
                        } else {
                            Pair("en", 0.99f)
                        }
                    }
                }
            val vm = createViewModel(fakeProvider)
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.onTextChanged(postId, "bonjour tout le monde", "bonjour tout le monde".length)
            advanceTimeBy(400)
            runCurrent()
            assertTrue(inferenceStarted.isCompleted)

            // User edits the text while the first inference is still in flight
            vm.onTextChanged(postId, "hello world english", "hello world english".length)
            inferenceResult.complete(Pair("fr", 0.96f))
            runCurrent()

            assertNull(
                "stale French suggestion should be discarded after text changed",
                vm.uiState.value.suggestedLanguage,
            )

            advanceTimeBy(400)
            runCurrent()
            // "en" is already selected, so no suggestion is surfaced
            assertNull(vm.uiState.value.suggestedLanguage)
        }

    @Test
    fun `onCleared cancels pending language job and flushes debounced state persistence`() =
        runTest(testDispatcher) {
            var identifyCalls = 0
            val fakeProvider =
                object : LanguageIdentifierProvider {
                    override suspend fun identifyLanguage(text: String): Pair<String, Float>? {
                        identifyCalls++
                        return Pair("fr", 0.95f)
                    }
                }
            val savedStateHandle = SavedStateHandle()
            val store = ViewModelStore()
            val vm =
                ViewModelProvider(
                    store,
                    object : ViewModelProvider.Factory {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T : ViewModel> create(modelClass: Class<T>): T = createViewModel(fakeProvider, savedStateHandle) as T
                    },
                )[PostComposerViewModel::class.java]
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.onTextChanged(postId, "bonjour tout le monde", "bonjour tout le monde".length)
            advanceTimeBy(100)
            runCurrent()

            val persistedBeforeClear = savedStateHandle.get<String>("composerState") ?: ""
            assertFalse(
                "text edit should still be debounced before 300ms",
                persistedBeforeClear.contains("bonjour tout le monde"),
            )
            assertEquals(0, identifyCalls)

            // Trigger real ViewModel.onCleared()
            store.clear()
            advanceUntilIdle()

            assertEquals("pending language job must be cancelled in onCleared", 0, identifyCalls)
            val persistedAfterClear = savedStateHandle.get<String>("composerState") ?: ""
            assertTrue(
                "debounced draft text must be flushed in onCleared",
                persistedAfterClear.contains("bonjour tout le monde"),
            )
        }

    @Test
    fun `persistState is debounced on UpdateText and flushes immediately on non-text action`() =
        runTest(testDispatcher) {
            val savedStateHandle = SavedStateHandle()
            val fakeProvider =
                object : LanguageIdentifierProvider {
                    override suspend fun identifyLanguage(text: String): Pair<String, Float>? = null
                }
            val vm = createViewModel(fakeProvider, savedStateHandle)
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.onTextChanged(postId, "first debounced draft", "first debounced draft".length)
            runCurrent()
            val beforeFlush = savedStateHandle.get<String>("composerState") ?: ""
            assertFalse(
                "UpdateText should not encode SavedStateHandle synchronously",
                beforeFlush.contains("first debounced draft"),
            )

            // Non-text action must flush immediately
            vm.dispatch(ComposerAction.AddPost)
            val afterNonTextAction = savedStateHandle.get<String>("composerState") ?: ""
            assertTrue(
                "non-text action must flush pending draft state immediately",
                afterNonTextAction.contains("first debounced draft"),
            )

            // Second text edit persists after debounce window elapses
            val secondPostId = vm.uiState.value.activePost.id
            vm.onTextChanged(secondPostId, "second debounced draft", "second debounced draft".length)
            advanceTimeBy(299)
            runCurrent()
            val beforeDebounce = savedStateHandle.get<String>("composerState") ?: ""
            assertFalse(beforeDebounce.contains("second debounced draft"))

            advanceTimeBy(1)
            runCurrent()
            val afterDebounce = savedStateHandle.get<String>("composerState") ?: ""
            assertTrue(afterDebounce.contains("second debounced draft"))
        }

    @Test
    fun `Clear clears existing language suggestion and cancels pending inference`() =
        runTest(testDispatcher) {
            var identifyCalls = 0
            val fakeProvider =
                object : LanguageIdentifierProvider {
                    override suspend fun identifyLanguage(text: String): Pair<String, Float>? {
                        identifyCalls++
                        return Pair("fr", 0.95f)
                    }
                }
            val vm = createViewModel(fakeProvider)
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.onTextChanged(postId, "bonjour tout le monde", "bonjour tout le monde".length)
            advanceTimeBy(400)
            runCurrent()
            assertEquals(
                "fr",
                vm.uiState.value.suggestedLanguage
                    ?.languageCode,
            )
            assertEquals(1, identifyCalls)

            // Queue another debounced inference, then clear the draft before it fires
            vm.onTextChanged(postId, "bonjour tout le monde encore", "bonjour tout le monde encore".length)
            advanceTimeBy(100)
            runCurrent()

            vm.dispatch(ComposerAction.Clear)
            assertNull(
                "Clear must immediately clear any existing language suggestion",
                vm.uiState.value.suggestedLanguage,
            )

            advanceTimeBy(400)
            runCurrent()
            assertEquals("Clear must cancel pending language inference", 1, identifyCalls)
            assertNull(vm.uiState.value.suggestedLanguage)
        }

    @Test
    fun `RestoreFromDraft clears existing language suggestion and cancels pending inference`() =
        runTest(testDispatcher) {
            var identifyCalls = 0
            val fakeProvider =
                object : LanguageIdentifierProvider {
                    override suspend fun identifyLanguage(text: String): Pair<String, Float>? {
                        identifyCalls++
                        return Pair("fr", 0.95f)
                    }
                }
            val vm = createViewModel(fakeProvider)
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.onTextChanged(postId, "bonjour tout le monde", "bonjour tout le monde".length)
            advanceTimeBy(400)
            runCurrent()
            assertEquals(
                "fr",
                vm.uiState.value.suggestedLanguage
                    ?.languageCode,
            )
            assertEquals(1, identifyCalls)

            // Queue another debounced inference, then restore a different draft before it fires
            vm.onTextChanged(postId, "bonjour tout le monde encore", "bonjour tout le monde encore".length)
            advanceTimeBy(100)
            runCurrent()

            vm.dispatch(ComposerAction.RestoreFromDraft(ComposerThreadState()))
            assertNull(
                "RestoreFromDraft must immediately clear any existing language suggestion",
                vm.uiState.value.suggestedLanguage,
            )

            advanceTimeBy(400)
            runCurrent()
            assertEquals("RestoreFromDraft must cancel pending language inference", 1, identifyCalls)
            assertNull(vm.uiState.value.suggestedLanguage)
        }

    @Test
    fun `dismissing during a late inference does not allow delayed result to overwrite dismissal`() =
        runTest(testDispatcher) {
            val inferenceStarted = CompletableDeferred<Unit>()
            val inferenceResult = CompletableDeferred<Pair<String, Float>?>()
            val fakeProvider =
                object : LanguageIdentifierProvider {
                    override suspend fun identifyLanguage(text: String): Pair<String, Float>? {
                        inferenceStarted.complete(Unit)
                        return withContext(NonCancellable) {
                            inferenceResult.await()
                        }
                    }
                }
            val vm = createViewModel(fakeProvider)
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            val text = "bonjour tout le monde"
            vm.onTextChanged(postId, text, text.length)
            advanceTimeBy(400)
            runCurrent()
            assertTrue("inference should be in flight", inferenceStarted.isCompleted)

            // User dismisses while inference is in flight without changing text
            vm.dismissSuggestedLanguage()
            assertNull(vm.uiState.value.suggestedLanguage)

            // Late inference completes after dismissal
            inferenceResult.complete(Pair("fr", 0.96f))
            advanceUntilIdle()

            assertNull(
                "late inference result must not overwrite dismissal",
                vm.uiState.value.suggestedLanguage,
            )
        }
}

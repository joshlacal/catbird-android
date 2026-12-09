package blue.catbird.feature.composer

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.navigation.ShareIntentParser
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PostComposerSharedMediaTest {

    private val testDispatcher = StandardTestDispatcher()
    private val context = mockk<Context>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>(relaxed = true)
    private val videoMetadataExtractor = mockk<VideoMetadataExtractor>()
    private val videoUploadManager = mockk<VideoUploadManager>(relaxed = true)
    private val settingsRepository = mockk<blue.catbird.data.settings.SettingsRepository>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { context.contentResolver } returns contentResolver
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(savedStateHandle: SavedStateHandle): PostComposerViewModel {
        return PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = mockk<PostingService>(relaxed = true),
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = mockk(relaxed = true),
            settingsRepository = settingsRepository,
            preferencesRepository = mockk(relaxed = true),
            languageSuggester = mockk(relaxed = true),
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = context,
            ioDispatcher = testDispatcher,
            videoMetadataExtractor = videoMetadataExtractor,
            videoUploadManager = videoUploadManager,
        )
    }

    @Test
    fun `sharedVideoUri nav arg attaches video automatically on fresh launch`() = runTest {
        val videoUri = Uri.parse("content://media/external/video/77")
        coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns ExtractedVideoMetadata(
            durationMs = 15_000L,
            width = 1280,
            height = 720,
            sizeBytes = 5 * 1024 * 1024L,
            mimeType = "video/mp4",
            thumbnailUri = null,
        )
        every { videoUploadManager.processAndUploadVideo(videoUri, any()) } returns flowOf(
            ComposerVideoState.Done(uri = videoUri.toString(), jobId = "j1", blobJson = "{}", width = 1280, height = 720)
        )

        val handle = SavedStateHandle(
            mapOf(
                "initialText" to "Check this clip",
                "sharedVideoUri" to ShareIntentParser.encodeSingleUri(videoUri.toString()),
            )
        )
        val vm = createViewModel(handle)
        advanceUntilIdle()

        assertEquals("Check this clip", vm.uiState.value.activePost.text)
        assertNotNull(vm.uiState.value.activePost.video)
        assertTrue(vm.uiState.value.activePost.video is ComposerVideoState.Done)
        coVerify(exactly = 1) { videoMetadataExtractor.extract(videoUri, contentResolver) }
    }

    @Test
    fun `restored composerState does not re-attach sharedVideoUri on process death`() = runTest {
        val videoUri = Uri.parse("content://media/external/video/88")
        val savedState = ComposerThreadState(
            posts = listOf(ComposerPostDraft(id = "p1", text = "Restored text"))
        )
        val handle = SavedStateHandle(
            mapOf(
                "composerState" to json.encodeToString(savedState),
                "sharedVideoUri" to ShareIntentParser.encodeSingleUri(videoUri.toString()),
            )
        )

        val vm = createViewModel(handle)
        advanceUntilIdle()

        assertEquals("Restored text", vm.uiState.value.activePost.text)
        assertNull(vm.uiState.value.activePost.video)
        coVerify(exactly = 0) { videoMetadataExtractor.extract(any(), any()) }
    }

    @Test
    fun `unreadable shared image URI emits toast without crashing`() = runTest {
        val badUri = Uri.parse("content://restricted.provider/image/1")
        every { contentResolver.openInputStream(badUri) } throws SecurityException("No URI permission")

        val handle = SavedStateHandle(
            mapOf(
                "sharedImageUris" to ShareIntentParser.encodeUriList(listOf(badUri.toString())),
            )
        )
        val vm = createViewModel(handle)
        val events = mutableListOf<ComposerEvent>()
        val collectJob = launch { vm.events.collect { events.add(it) } }

        advanceUntilIdle()

        assertTrue(vm.uiState.value.activePost.images.isEmpty())
        assertTrue(events.any { it is ComposerEvent.ShowToast })

        collectJob.cancel()
    }
}

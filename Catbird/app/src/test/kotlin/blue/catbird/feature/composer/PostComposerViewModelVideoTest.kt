package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.PostVideo
import blue.catbird.services.posting.PostingService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerViewModelVideoTest {

    private val testDispatcher = StandardTestDispatcher()
    private val threadRepository = mockk<ThreadRepository>(relaxed = true)
    private val postingService = mockk<PostingService>(relaxed = true)
    private val searchRepository = mockk<SearchRepository>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>(relaxed = true)
    private val videoMetadataExtractor = mockk<VideoMetadataExtractor>()

    private lateinit var viewModel: PostComposerViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        viewModel = PostComposerViewModel(
            savedStateHandle = SavedStateHandle(),
            threadRepository = threadRepository,
            postingService = postingService,
            searchRepository = searchRepository,
            context = context,
            ioDispatcher = testDispatcher,
            videoMetadataExtractor = videoMetadataExtractor,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `addVideo successfully sets video state and clears images`() = runTest {
        val videoUri = mockk<Uri>()
        val thumbUri = mockk<Uri>()
        val metadata = ExtractedVideoMetadata(
            durationMs = 45_000L,
            width = 1920,
            height = 1080,
            sizeBytes = 25 * 1024 * 1024L,
            mimeType = "video/mp4",
            thumbnailUri = thumbUri,
        )
        coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns metadata

        // Pre-populate an image
        val sampleImage = ComposerImage(
            id = "img-1",
            bytes = byteArrayOf(1, 2, 3),
            altText = "Sample image"
        )
        val field = PostComposerViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val uiStateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ComposerUiState>
        uiStateFlow.value = uiStateFlow.value.copy(images = listOf(sampleImage))

        assertEquals(1, viewModel.uiState.value.images.size)

        // Add video
        viewModel.addVideo(videoUri, contentResolver)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.error)
        assertNotNull(state.video)
        assertEquals(videoUri, state.video?.uri)
        assertEquals(45_000L, state.video?.durationMs)
        assertEquals(1920, state.video?.width)
        assertEquals(1080, state.video?.height)
        assertEquals(thumbUri, state.video?.thumbnailUri)
        assertEquals(25 * 1024 * 1024L, state.video?.sizeBytes)

        // Mutual exclusivity: images cleared
        assertTrue(state.images.isEmpty())
        assertTrue(state.canPost)
    }

    @Test
    fun `addVideo rejects video exceeding 60 seconds duration`() = runTest {
        val videoUri = mockk<Uri>()
        val metadata = ExtractedVideoMetadata(
            durationMs = 65_000L, // 65 seconds
            width = 1280,
            height = 720,
            sizeBytes = 15 * 1024 * 1024L,
            mimeType = "video/mp4",
            thumbnailUri = null,
        )
        coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns metadata

        viewModel.addVideo(videoUri, contentResolver)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.video)
        assertEquals("Video duration exceeds 60 second limit", state.error)
        assertFalse(state.canPost)
    }

    @Test
    fun `addVideo rejects video exceeding 100MB file size`() = runTest {
        val videoUri = mockk<Uri>()
        val metadata = ExtractedVideoMetadata(
            durationMs = 30_000L,
            width = 1920,
            height = 1080,
            sizeBytes = 105 * 1024 * 1024L, // 105 MB
            mimeType = "video/mp4",
            thumbnailUri = null,
        )
        coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns metadata

        viewModel.addVideo(videoUri, contentResolver)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.video)
        assertEquals("Video size exceeds 100MB limit", state.error)
        assertFalse(state.canPost)
    }

    @Test
    fun `addVideo rejects non-video MIME type`() = runTest {
        val videoUri = mockk<Uri>()
        val metadata = ExtractedVideoMetadata(
            durationMs = 10_000L,
            width = 800,
            height = 600,
            sizeBytes = 2 * 1024 * 1024L,
            mimeType = "image/png",
            thumbnailUri = null,
        )
        coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns metadata

        viewModel.addVideo(videoUri, contentResolver)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.video)
        assertEquals("Selected file is not a supported video format", state.error)
    }

    @Test
    fun `updateVideoAltText and removeVideo correctly update state`() = runTest {
        val videoUri = mockk<Uri>()
        val postVideo = PostVideo(
            uri = videoUri,
            durationMs = 30_000L,
            width = 1080,
            height = 1920,
            altText = "Initial alt",
            sizeBytes = 5_000_000L
        )

        val field = PostComposerViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val uiStateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ComposerUiState>
        uiStateFlow.value = uiStateFlow.value.copy(video = postVideo)

        assertEquals("Initial alt", viewModel.uiState.value.video?.altText)

        // Update alt text
        viewModel.updateVideoAltText("Updated video alt description")
        assertEquals("Updated video alt description", viewModel.uiState.value.video?.altText)

        // Remove video
        viewModel.removeVideo()
        assertNull(viewModel.uiState.value.video)
    }

    @Test
    fun `post with video passes DraftPost containing video to PostingService`() = runTest {
        val videoUri = mockk<Uri>()
        val postVideo = PostVideo(
            uri = videoUri,
            durationMs = 20_000L,
            width = 1280,
            height = 720,
            altText = "Cute cat video",
            sizeBytes = 10_000_000L
        )

        val field = PostComposerViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val uiStateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ComposerUiState>
        uiStateFlow.value = uiStateFlow.value.copy(
            text = "Check out this video!",
            video = postVideo
        )

        val draftSlot = slot<DraftPost>()
        coEvery {
            postingService.createPost(
                draft = capture(draftSlot),
                facets = any(),
                onProgress = any()
            )
        } returns Result.success("at://did:plc:test/app.bsky.feed.post/video-post-1")

        viewModel.post()
        advanceUntilIdle()

        val captured = draftSlot.captured
        assertEquals("Check out this video!", captured.text)
        assertNotNull(captured.video)
        assertEquals(videoUri, captured.video?.uri)
        assertEquals("Cute cat video", captured.video?.altText)
        assertTrue(captured.images.isEmpty())

        val finalState = viewModel.uiState.value
        assertEquals("at://did:plc:test/app.bsky.feed.post/video-post-1", finalState.postedUri)
        assertFalse(finalState.isPosting)
        assertNull(finalState.error)
    }
}

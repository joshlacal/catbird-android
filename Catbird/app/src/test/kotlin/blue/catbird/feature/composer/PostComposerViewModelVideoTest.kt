package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.domain.model.DraftPost
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.Blob
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.ThreadPublishRequest
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.coEvery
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PostComposerViewModelVideoTest {
    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>(relaxed = true)
    private val videoMetadataExtractor = mockk<VideoMetadataExtractor>()
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)

    private val videoUploadManager = mockk<VideoUploadManager>(relaxed = true)

    private lateinit var viewModel: PostComposerViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        coEvery { postingService.uploadVideo(any(), any()) } returns
            Blob(
                cid = "bafyblobcid",
                mimeType = "video/mp4",
                size = 1024,
            )
        every { videoUploadManager.processAndUploadVideo(any(), any()) } returns
            kotlinx.coroutines.flow.flowOf(
                ComposerVideoState.Done(
                    uri = "content://video/1",
                    jobId = "",
                    blobJson = "bafyblobcid",
                    width = 1920,
                    height = 1080,
                ),
            )
        viewModel =
            PostComposerViewModel(
                savedStateHandle = SavedStateHandle(),
                postingService = postingService,
                searchRepository = mockk(relaxed = true),
                linkResolver = mockk(relaxed = true),
                gifRepository = mockk(relaxed = true),
                draftRepository = mockk(relaxed = true),
                settingsRepository = mockk(relaxed = true),
                preferencesRepository = mockk(relaxed = true),
                languageSuggester = mockk(relaxed = true),
                atProtoClient = atProtoClient,
                sessionManager = mockk(relaxed = true),
                context = context,
                ioDispatcher = testDispatcher,
                videoMetadataExtractor = videoMetadataExtractor,
                videoUploadManager = videoUploadManager,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `addVideo successfully sets video state and clears images`() =
        runTest {
            val videoUri = Uri.parse("content://video/1")
            val thumbUri = Uri.parse("content://video/1/thumb")
            val metadata =
                ExtractedVideoMetadata(
                    durationMs = 45_000L,
                    width = 1920,
                    height = 1080,
                    sizeBytes = 25 * 1024 * 1024L,
                    mimeType = "video/mp4",
                    thumbnailUri = thumbUri,
                )
            coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns metadata

            // Pre-populate an image
            val sampleImage =
                ComposerImageRef(
                    id = "img-1",
                    uri = "content://img/1",
                    altText = "Sample image",
                )
            val activeId = viewModel.uiState.value.activePost.id
            viewModel.dispatch(ComposerAction.AddImages(activeId, listOf(sampleImage)))

            assertEquals(1, viewModel.uiState.value.activePost.images.size)

            // Add video
            viewModel.addVideo(videoUri, contentResolver)
            advanceUntilIdle()

            val activePost = viewModel.uiState.value.activePost
            assertNull(viewModel.uiState.value.error)
            assertNotNull(activePost.video)
            assertTrue(activePost.video is ComposerVideoState.Done)
            val doneVideo = activePost.video as ComposerVideoState.Done
            assertEquals("content://video/1", doneVideo.uri)
            assertEquals(thumbUri.toString(), doneVideo.thumbnailUri)
            assertEquals(45_000L, doneVideo.durationMs)
            assertEquals(1920, doneVideo.width)
            assertEquals(1080, doneVideo.height)

            // Mutual exclusivity: images cleared
            assertTrue(activePost.images.isEmpty())
            assertTrue(viewModel.uiState.value.canPost)
        }

    @Test
    fun `addVideo rejects video exceeding the duration limit`() =
        runTest {
            val videoUri = Uri.parse("content://video/long")
            val metadata =
                ExtractedVideoMetadata(
                    durationMs = DraftPost.MAX_VIDEO_DURATION_MS + 1,
                    width = 1280,
                    height = 720,
                    sizeBytes = 15 * 1024 * 1024L,
                    mimeType = "video/mp4",
                    thumbnailUri = null,
                )
            coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns metadata

            viewModel.addVideo(videoUri, contentResolver)
            advanceUntilIdle()

            val activePost = viewModel.uiState.value.activePost
            assertNull(activePost.video)
            assertEquals("Videos must be 10 minutes or shorter.", viewModel.uiState.value.error)
        }

    @Test
    fun `addVideo rejects video exceeding the size limit`() =
        runTest {
            val videoUri = Uri.parse("content://video/heavy")
            val metadata =
                ExtractedVideoMetadata(
                    durationMs = 30_000L,
                    width = 1920,
                    height = 1080,
                    sizeBytes = DraftPost.MAX_VIDEO_SIZE_BYTES + 1,
                    mimeType = "video/mp4",
                    thumbnailUri = null,
                )
            coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns metadata

            viewModel.addVideo(videoUri, contentResolver)
            advanceUntilIdle()

            val activePost = viewModel.uiState.value.activePost
            assertNull(activePost.video)
            assertEquals("Videos must be 300 MB or smaller.", viewModel.uiState.value.error)
        }

    @Test
    fun `removeVideo correctly clears video state`() =
        runTest {
            val activeId = viewModel.uiState.value.activePost.id
            viewModel.dispatch(ComposerAction.SetVideo(activeId, ComposerVideoState.Idle("content://video/1")))

            assertNotNull(viewModel.uiState.value.activePost.video)

            viewModel.removeVideo(activeId)
            assertNull(viewModel.uiState.value.activePost.video)
        }

    @Test
    fun `publish with video passes ThreadPublishRequest containing video to PostingService`() =
        runTest {
            val videoUri = Uri.parse("content://video/cat")
            val activeId = viewModel.uiState.value.activePost.id
            val doneVideo =
                ComposerVideoState.Done(
                    uri = "content://video/cat",
                    jobId = "job-1",
                    blobJson = "bafyblobcid",
                    width = 1280,
                    height = 720,
                    altText = "Cute cat video",
                )
            viewModel.dispatch(ComposerAction.UpdateText(activeId, "Check out this video!"))
            viewModel.dispatch(ComposerAction.SetVideo(activeId, doneVideo))

            val requestSlot = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(requestSlot)) } returns
                Result.success(listOf("at://did:plc:test/app.bsky.feed.post/video-post-1"))

            viewModel.publish()
            advanceUntilIdle()

            val captured = requestSlot.captured
            assertEquals(1, captured.posts.size)
            assertEquals("Check out this video!", captured.posts[0].text)
            assertNotNull(captured.posts[0].video)
            assertEquals("Cute cat video", captured.posts[0].video?.altText)
            assertTrue(captured.posts[0].images.isEmpty())
        }
}

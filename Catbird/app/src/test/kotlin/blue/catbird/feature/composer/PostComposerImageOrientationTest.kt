package blue.catbird.feature.composer

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.petrel.core.types.Blob
import blue.catbird.services.media.ExifTestFixtures
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.ThreadPublishRequest
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostComposerImageOrientationTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `processAndSaveImage emits upright portrait JPEG and post-rotation dimensions`() {
        val sourceFile = File(context.cacheDir, "composer_direct_rot90.jpg")
        ExifTestFixtures.writeJpegWithExif(
            file = sourceFile,
            width = 160,
            height = 80,
            orientation = ExifInterface.ORIENTATION_ROTATE_90,
        )

        val (savedFile, savedW, savedH) = context.processAndSaveImage(Uri.fromFile(sourceFile), context.contentResolver)
        try {
            assertEquals(80, savedW)
            assertEquals(160, savedH)
            val decoded = ExifTestFixtures.decodeJpeg(savedFile.readBytes())
            try {
                assertEquals(80, decoded.width)
                assertEquals(160, decoded.height)
                val rot90Spec =
                    ExifTestFixtures.allEightOrientations.first {
                        it.exifTag == ExifInterface.ORIENTATION_ROTATE_90
                    }
                ExifTestFixtures.assertQuadrants(decoded, rot90Spec)
            } finally {
                decoded.recycle()
            }
        } finally {
            savedFile.delete()
        }
    }

    @Test
    fun `buildDraftPost and buildImageEmbed emit matching portrait AspectRatio for rotated photos`() =
        runTest(testDispatcher) {
            val sourceFile = File(context.cacheDir, "composer_portrait_rot90.jpg")
            ExifTestFixtures.writeJpegWithExif(
                file = sourceFile,
                width = 160,
                height = 80,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )

            val postingService = mockk<PostingService>(relaxed = true)
            val publishSlot = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(publishSlot)) } returns
                Result.success(listOf("at://did:plc:alice/app.bsky.feed.post/1"))

            val vm = createViewModel(postingService)

            vm.addImages(listOf(Uri.fromFile(sourceFile)), context.contentResolver)
            advanceUntilIdle()

            val imageRef =
                vm.uiState.value.activePost.images
                    .single()
            assertEquals(80, imageRef.width)
            assertEquals(160, imageRef.height)

            vm.publish()
            advanceUntilIdle()

            coVerify(exactly = 1) { postingService.publishThread(any()) }
            val draftPost = publishSlot.captured.posts.single()
            val postImage = draftPost.images.single()
            assertNotNull(postImage.aspectRatio)
            assertEquals(80, postImage.aspectRatio!!.width)
            assertEquals(160, postImage.aspectRatio!!.height)

            val realPostingService =
                PostingService(
                    atProtoClient = mockk(relaxed = true),
                    facetDetector = mockk(relaxed = true),
                    sessionManager = mockk(relaxed = true),
                    json = Json { ignoreUnknownKeys = true },
                    httpClient = mockk<OkHttpClient>(relaxed = true),
                    context = context,
                )
            val embed =
                realPostingService.buildImageEmbed(
                    draft = draftPost,
                    imageBlobs = listOf(Blob(cid = "bafytest", mimeType = "image/jpeg", size = 1024)),
                )
            val embedRatio = embed.images.single().aspectRatio
            assertNotNull(embedRatio)
            assertEquals(80L, embedRatio!!.width)
            assertEquals(160L, embedRatio.height)
            assertTrue(embedRatio.height > embedRatio.width)
        }

    private fun createViewModel(postingService: PostingService): PostComposerViewModel {
        val settingsRepository =
            mockk<SettingsRepository>(relaxed = true).apply {
                every { observePostLanguage() } returns emptyFlow()
                every { observeRequireAltText() } returns emptyFlow()
                every { postLanguage } returns "en"
                every { requireAltText } returns false
            }
        return PostComposerViewModel(
            savedStateHandle = SavedStateHandle(),
            postingService = postingService,
            outboxManager = mockk<OutboxManager>(relaxed = true),
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = mockk<DraftRepository>(relaxed = true),
            settingsRepository = settingsRepository,
            preferencesRepository = mockk(relaxed = true),
            languageSuggester = mockk(relaxed = true),
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = context,
            ioDispatcher = testDispatcher,
            videoMetadataExtractor = mockk(relaxed = true),
            videoUploadManager = mockk<VideoUploadManager>(relaxed = true),
        )
    }
}

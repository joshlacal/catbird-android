package blue.catbird.feature.composer

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES
import blue.catbird.services.media.ExifTestFixtures
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ComposerCameraCaptureTest {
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
    fun `successful camera capture imports rotated photo and deletes temporary staging file`() =
        runTest(testDispatcher) {
            val stagingFile = createStagedJpeg("camera_success_rot90.jpg")
            val vm = createViewModel()
            vm.onTextChanged(vm.uiState.value.activePost.id, "Live photo", 10, 10)

            vm.beginCameraCapture(Uri.fromFile(stagingFile), stagingFile.absolutePath)
            vm.finishCameraCapture(success = true)
            advanceUntilIdle()

            val post = vm.uiState.value.activePost
            assertEquals("Live photo", post.text)
            assertEquals(1, post.images.size)
            assertEquals(80, post.images.single().width)
            assertEquals(160, post.images.single().height)
            assertFalse("Temporary staging file should be deleted", stagingFile.exists())
        }

    @Test
    fun `camera capture survives process death and attaches to pinned target post`() =
        runTest(testDispatcher) {
            val handle = SavedStateHandle()
            val stagingFile = createStagedJpeg("camera_process_death.jpg")
            val originalVm = createViewModel(handle)
            val firstPostId = originalVm.uiState.value.activePost.id
            originalVm.onTextChanged(firstPostId, "First post", 10, 10)
            originalVm.dispatch(ComposerAction.AddPost)
            val secondPostId = originalVm.uiState.value.activePost.id
            originalVm.onTextChanged(secondPostId, "Second post", 11, 11)

            originalVm.beginCameraCapture(Uri.fromFile(stagingFile), stagingFile.absolutePath)
            assertTrue(
                "Debounced draft text should be persisted before leaving the app",
                (handle.get<String>("composerState") ?: "").contains("Second post"),
            )

            // Simulate process death by constructing a fresh ViewModel with the same SavedStateHandle.
            val recreatedVm = createViewModel(handle)
            recreatedVm.finishCameraCapture(success = true)
            advanceUntilIdle()

            val posts = recreatedVm.uiState.value.threadState.posts
            assertEquals(2, posts.size)
            assertEquals("First post", posts[0].text)
            assertTrue(posts[0].images.isEmpty())
            assertEquals("Second post", posts[1].text)
            assertEquals(1, posts[1].images.size)
            assertFalse(stagingFile.exists())
        }

    @Test
    fun `cancelled camera capture deletes staging file and keeps draft intact`() =
        runTest(testDispatcher) {
            val stagingDir = File(context.cacheDir, CAMERA_CAPTURES_DIR).apply { mkdirs() }
            val stagingFile = File(stagingDir, "camera_cancel.jpg").apply { createNewFile() }
            val vm = createViewModel()
            vm.onTextChanged(vm.uiState.value.activePost.id, "Keep this draft", 15, 15)

            vm.beginCameraCapture(Uri.fromFile(stagingFile), stagingFile.absolutePath)
            vm.finishCameraCapture(success = false)
            advanceUntilIdle()

            assertEquals("Keep this draft", vm.uiState.value.activePost.text)
            assertTrue(
                vm.uiState.value.activePost.images
                    .isEmpty(),
            )
            assertFalse("Cancelled staging file should be deleted", stagingFile.exists())
        }

    @Test
    fun `empty captured file deletes staging file and emits snackbar message`() =
        runTest(testDispatcher) {
            val stagingDir = File(context.cacheDir, CAMERA_CAPTURES_DIR).apply { mkdirs() }
            val emptyFile = File(stagingDir, "camera_empty.jpg").apply { createNewFile() }
            val vm = createViewModel()
            val events = mutableListOf<ComposerEvent>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }

            vm.beginCameraCapture(Uri.fromFile(emptyFile), emptyFile.absolutePath)
            vm.finishCameraCapture(success = true)
            advanceUntilIdle()
            collector.cancel()

            assertTrue(
                vm.uiState.value.activePost.images
                    .isEmpty(),
            )
            assertFalse("Empty staging file should be deleted", emptyFile.exists())
            assertEquals(
                listOf(ComposerEvent.ShowToast(context.getString(R.string.composer_camera_capture_failed))),
                events,
            )
        }

    @Test
    fun `camera capture respects 10 image cap and cleans up staging file`() =
        runTest(testDispatcher) {
            val stagingFile = createStagedJpeg("camera_cap.jpg")
            val vm = createViewModel()
            val postId = vm.uiState.value.activePost.id
            val fullImages =
                List(MAX_GALLERY_IMAGES) { index ->
                    ComposerImageRef(id = "img-$index", uri = "file:///img_$index.jpg")
                }
            vm.dispatch(ComposerAction.AddImages(postId, fullImages))
            val events = mutableListOf<ComposerEvent>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }

            vm.beginCameraCapture(Uri.fromFile(stagingFile), stagingFile.absolutePath)
            vm.finishCameraCapture(success = true)
            advanceUntilIdle()
            collector.cancel()

            assertEquals(MAX_GALLERY_IMAGES, vm.uiState.value.activePost.images.size)
            assertFalse("Rejected staging file should be deleted", stagingFile.exists())
            assertTrue(events.any { it is ComposerEvent.ShowToast && it.message.contains("10") })
        }

    @Test
    fun `permission denied and camera unavailable emit localized snackbar events`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            vm.onTextChanged(vm.uiState.value.activePost.id, "Draft stays safe", 16, 16)
            val events = mutableListOf<ComposerEvent>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }

            vm.onCameraPermissionDenied()
            vm.onCameraUnavailable()
            advanceUntilIdle()
            collector.cancel()

            assertEquals("Draft stays safe", vm.uiState.value.activePost.text)
            assertEquals(
                listOf(
                    ComposerEvent.ShowToast(context.getString(R.string.composer_camera_permission_denied)),
                    ComposerEvent.ShowToast(context.getString(R.string.composer_camera_unavailable)),
                ),
                events,
            )
        }

    @Test
    fun `cancelCameraCapture clears saved state and deletes staging file`() =
        runTest(testDispatcher) {
            val handle = SavedStateHandle()
            val stagingDir = File(context.cacheDir, CAMERA_CAPTURES_DIR).apply { mkdirs() }
            val stagingFile = File(stagingDir, "camera_abort.jpg").apply { createNewFile() }
            val vm = createViewModel(handle)

            vm.beginCameraCapture(Uri.fromFile(stagingFile), stagingFile.absolutePath)
            vm.cancelCameraCapture()

            assertFalse(stagingFile.exists())
            assertFalse(handle.contains(PostComposerViewModel.KEY_CAMERA_CAPTURE_OWNER))
            assertFalse(handle.contains(PostComposerViewModel.KEY_CAMERA_CAPTURE_URI))
            assertFalse(handle.contains(PostComposerViewModel.KEY_CAMERA_CAPTURE_PATH))
        }

    @Test
    fun `FileProvider is non-exported and resolves only camera_captures, shares, and shared_media`() {
        val authority = "${context.packageName}.fileprovider"
        val providerInfo = requireNotNull(context.packageManager.resolveContentProvider(authority, 0))
        assertFalse(providerInfo.exported)
        assertTrue(providerInfo.grantUriPermissions)

        val cameraTarget = context.createCameraCaptureTarget()
        try {
            assertEquals("content", cameraTarget.uri.scheme)
            assertEquals(authority, cameraTarget.uri.authority)
            assertTrue(cameraTarget.file.exists())
        } finally {
            deleteCameraCaptureFile(cameraTarget.file.absolutePath)
        }

        val shareDir = File(context.cacheDir, "shares").apply { mkdirs() }
        val shareFile = File(shareDir, "starter_pack_qr.png").apply { createNewFile() }
        val mediaShareDir = File(context.cacheDir, "shared_media").apply { mkdirs() }
        val mediaShareFile = File(mediaShareDir, "m.jpg").apply { createNewFile() }
        val unconfiguredDir = File(context.cacheDir, "media_share").apply { mkdirs() }
        val unconfiguredFile = File(unconfiguredDir, "unused.jpg").apply { createNewFile() }
        try {
            val shareUri = FileProvider.getUriForFile(context, authority, shareFile)
            val mediaUri = FileProvider.getUriForFile(context, authority, mediaShareFile)
            assertEquals("content", shareUri.scheme)
            assertEquals(authority, shareUri.authority)
            assertEquals("content", mediaUri.scheme)
            assertEquals(authority, mediaUri.authority)

            val rejected = runCatching { FileProvider.getUriForFile(context, authority, unconfiguredFile) }
            assertTrue(rejected.exceptionOrNull() is IllegalArgumentException)
        } finally {
            shareFile.delete()
            mediaShareFile.delete()
            unconfiguredFile.delete()
        }
    }

    private fun createStagedJpeg(name: String): File {
        val dir = File(context.cacheDir, CAMERA_CAPTURES_DIR).apply { mkdirs() }
        return File(dir, name).also { file ->
            ExifTestFixtures.writeJpegWithExif(
                file = file,
                width = 160,
                height = 80,
                orientation = ExifInterface.ORIENTATION_ROTATE_90,
            )
        }
    }

    private fun createViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()): PostComposerViewModel {
        val settingsRepository =
            mockk<SettingsRepository>(relaxed = true).apply {
                every { observePostLanguage() } returns emptyFlow()
                every { observeRequireAltText() } returns emptyFlow()
                every { postLanguage } returns "en"
                every { requireAltText } returns false
            }
        return PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = mockk<PostingService>(relaxed = true),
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

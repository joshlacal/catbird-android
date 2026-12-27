package blue.catbird.feature.composer

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ComposerCropTargetingTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `composerReduce SetImageCrop updates non-active thread post and leaves active post unchanged`() {
        val post1Img = ComposerImageRef(id = "img-1", uri = "file:///post1_orig.jpg", width = 800, height = 600)
        val post2Img = ComposerImageRef(id = "img-2", uri = "file:///post2_orig.jpg", width = 1000, height = 1000)
        val initial =
            ComposerThreadState(
                posts =
                    listOf(
                        ComposerPostDraft(id = "post-1", text = "First", images = listOf(post1Img)),
                        ComposerPostDraft(id = "post-2", text = "Second", images = listOf(post2Img)),
                    ),
                activePostIndex = 1,
            )

        val updated =
            composerReduce(
                initial,
                ComposerAction.SetImageCrop(
                    postId = "post-1",
                    imageId = "img-1",
                    newUri = "file:///post1_cropped.jpg",
                    width = 400,
                    height = 400,
                ),
            )

        assertEquals("post-2", updated.activePost.id)
        assertEquals(
            "file:///post1_cropped.jpg",
            updated.posts[0]
                .images
                .single()
                .uri,
        )
        assertEquals(
            400,
            updated.posts[0]
                .images
                .single()
                .width,
        )
        assertEquals(
            400,
            updated.posts[0]
                .images
                .single()
                .height,
        )
        assertEquals(post2Img, updated.posts[1].images.single())
    }

    @Test
    fun `PostComposerViewModel onImageCropped updates non-active thread post while leaving active post unchanged`() =
        runTest(testDispatcher) {
            val context = RuntimeEnvironment.getApplication()
            val vm =
                PostComposerViewModel(
                    savedStateHandle = SavedStateHandle(),
                    postingService = mockk(relaxed = true),
                    searchRepository = mockk(relaxed = true),
                    linkResolver = mockk(relaxed = true),
                    gifRepository = mockk(relaxed = true),
                    draftRepository = mockk(relaxed = true),
                    settingsRepository = mockk(relaxed = true),
                    preferencesRepository = mockk(relaxed = true),
                    languageSuggester = mockk(relaxed = true),
                    atProtoClient = mockk(relaxed = true),
                    sessionManager = mockk(relaxed = true),
                    context = context,
                    ioDispatcher = testDispatcher,
                    videoUploadManager = mockk(relaxed = true),
                )

            val post1Id = vm.uiState.value.activePost.id
            val post1OrigUri = "file:///post1_orig.jpg"
            vm.dispatch(
                ComposerAction.AddImages(
                    post1Id,
                    listOf(ComposerImageRef(id = "img-1", uri = post1OrigUri, width = 800, height = 600)),
                ),
            )

            // Add and focus post 2 so post 1 is no longer active.
            vm.dispatch(ComposerAction.AddPost)
            val post2Id = vm.uiState.value.activePost.id
            val post2OrigImage = ComposerImageRef(id = "img-2", uri = "file:///post2_orig.jpg", width = 1000, height = 1000)
            vm.dispatch(ComposerAction.AddImages(post2Id, listOf(post2OrigImage)))
            assertEquals(post2Id, vm.uiState.value.activePost.id)

            // Prepare a PendingCrop targeting post 1's image and write a real 120x80 JPEG at its destination.
            val crop = PendingCrop(CropTarget(postId = post1Id, imageId = "img-1", sourceUri = post1OrigUri))
            val destFile: File = crop.destination(context)
            val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
            FileOutputStream(destFile).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            bitmap.recycle()

            vm.onImageCropped(crop)
            advanceUntilIdle()

            val posts = vm.uiState.value.threadState.posts
            assertEquals(post2Id, vm.uiState.value.activePost.id)

            // Post 1 updated with cropped dimensions & new URI.
            val croppedPost1Img = posts[0].images.single()
            assertEquals("img-1", croppedPost1Img.id)
            assertNotEquals(post1OrigUri, croppedPost1Img.uri)
            assertEquals(120, croppedPost1Img.width)
            assertEquals(80, croppedPost1Img.height)
            assertEquals("file", Uri.parse(croppedPost1Img.uri).scheme)

            // Active post 2 remains unchanged (autosave may assign localRefPath, but media identity/dimensions are intact).
            val post2ImgAfter = posts[1].images.single()
            assertEquals(post2OrigImage.id, post2ImgAfter.id)
            assertEquals(post2OrigImage.uri, post2ImgAfter.uri)
            assertEquals(post2OrigImage.width, post2ImgAfter.width)
            assertEquals(post2OrigImage.height, post2ImgAfter.height)
        }
}

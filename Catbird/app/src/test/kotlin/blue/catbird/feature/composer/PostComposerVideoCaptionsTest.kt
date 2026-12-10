package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.VideoCaptionRules
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PostComposerVideoCaptionsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()
    private val context = mockk<Context>(relaxed = true)
    private val contentResolver = mockk<ContentResolver>(relaxed = true)
    private val videoUploadManager = mockk<VideoUploadManager>(relaxed = true)
    private lateinit var viewModel: PostComposerViewModel
    private lateinit var postId: String

    private val vtt =
        """
        WEBVTT

        00:00.000 --> 00:01.000
        Hi

        """.trimIndent()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { context.filesDir } returns tmp.root
        every { contentResolver.query(any(), any(), any(), any(), any()) } returns null
        every { videoUploadManager.processAndUploadVideo(any(), any()) } returns emptyFlow()
        viewModel =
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
                videoMetadataExtractor = mockk(relaxed = true),
                videoUploadManager = videoUploadManager,
            )
        postId = viewModel.uiState.value.activePost.id
        viewModel.dispatch(
            ComposerAction.SetVideo(postId, ComposerVideoState.Done("content://v", "", "{}", 1080, 1920)),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun pick(
        name: String,
        body: String,
        mime: String? = "text/vtt",
    ): Uri {
        val uri = Uri.parse("content://docs/$name")
        every { contentResolver.getType(uri) } returns mime
        every { contentResolver.openInputStream(uri) } answers { ByteArrayInputStream(body.toByteArray()) }
        return uri
    }

    private fun captions() =
        viewModel.uiState.value.activePost.video!!
            .captions

    @Test
    fun `attaching a valid vtt stages a local copy and adds the track`() =
        runTest {
            viewModel.addVideoCaption(postId, pick("en.vtt", vtt), "en", contentResolver)
            advanceUntilIdle()

            val caption = captions().single()
            assertEquals("en", caption.lang)
            val staged = File(Uri.parse(caption.vttUri).path!!)
            assertTrue(staged.path.startsWith(File(tmp.root, "composer-captions").path))
            assertEquals(vtt, staged.readText())
            assertNull(viewModel.uiState.value.captionError)
        }

    @Test
    fun `invalid or duplicate captions surface an inline error and leave state untouched`() =
        runTest {
            viewModel.addVideoCaption(postId, pick("en.vtt", vtt), "en", contentResolver)
            advanceUntilIdle()

            viewModel.addVideoCaption(postId, pick("en2.vtt", vtt), "en", contentResolver)
            advanceUntilIdle()
            assertEquals(VideoCaptionRules.Reason.DUPLICATE_LANGUAGE.message, viewModel.uiState.value.captionError)

            viewModel.addVideoCaption(postId, pick("fr.vtt", "not webvtt"), "fr", contentResolver)
            advanceUntilIdle()
            assertEquals(VideoCaptionRules.Reason.MISSING_HEADER.message, viewModel.uiState.value.captionError)

            viewModel.addVideoCaption(postId, pick("de.srt", vtt, mime = "application/x-subrip"), "de", contentResolver)
            advanceUntilIdle()
            assertEquals(VideoCaptionRules.Reason.NOT_VTT.message, viewModel.uiState.value.captionError)

            assertEquals(listOf("en"), captions().map { it.lang })
        }

    @Test
    fun `removing a caption drops only that language`() =
        runTest {
            viewModel.addVideoCaption(postId, pick("en.vtt", vtt), "en", contentResolver)
            advanceUntilIdle()
            viewModel.addVideoCaption(postId, pick("es.vtt", vtt), "es", contentResolver)
            advanceUntilIdle()

            viewModel.removeVideoCaption(postId, "en")

            assertEquals(listOf("es"), captions().map { it.lang })
        }
}

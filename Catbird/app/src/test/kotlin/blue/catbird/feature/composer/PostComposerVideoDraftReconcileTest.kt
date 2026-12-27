package blue.catbird.feature.composer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.DraftRepository
import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.petrel.core.types.ATProtoLink
import blue.catbird.petrel.core.types.Blob
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.ThreadPublishRequest
import blue.catbird.services.posting.VideoBlobCodec
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Stitch insight 729ec62d: no Queued deadlock, one upload per video, stable draft media refs. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PostComposerVideoDraftReconcileTest {
    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>(relaxed = true)
    private val draftRepository = mockk<DraftRepository>(relaxed = true)
    private val videoUploadManager = mockk<VideoUploadManager>()
    private val videoMetadataExtractor = mockk<VideoMetadataExtractor>()
    private val uploadedBlob = Blob(ref = ATProtoLink("bafkreiuploaded"), mimeType = "video/mp4", size = 2048)
    private val requestSlot = slot<ThreadPublishRequest>()

    /** Completes the in-flight upload when the test says so. */
    private var gate = CompletableDeferred<Unit>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { videoUploadManager.processAndUploadVideo(any(), any()) } answers {
            val source = firstArg<Uri>().toString()
            flow {
                emit(ComposerVideoState.Uploading(source, 0.5f))
                gate.await()
                emit(ComposerVideoState.Done(source, "", VideoBlobCodec.encode(uploadedBlob), 1080, 1920))
            }
        }
        coEvery { postingService.publishThread(capture(requestSlot)) } returns
            Result.success(listOf("at://did:plc:test/app.bsky.feed.post/1"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(saved: SavedStateHandle = SavedStateHandle()) =
        PostComposerViewModel(
            savedStateHandle = saved,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = draftRepository,
            settingsRepository = mockk(relaxed = true),
            preferencesRepository = mockk(relaxed = true),
            languageSuggester = mockk(relaxed = true),
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = mockk<Context>(relaxed = true),
            ioDispatcher = testDispatcher,
            videoMetadataExtractor = videoMetadataExtractor,
            videoUploadManager = videoUploadManager,
        )

    private fun threadWith(
        video: ComposerVideoState,
        ref: String? = null,
    ) = ComposerThreadState(
        posts = listOf(ComposerPostDraft(id = "p1", text = "clip", video = video, videoLocalRefPath = ref)),
        draftId = "draft-1",
    )

    @Test
    fun `adding a photo to another post cancels the pending video send`() =
        runTest(testDispatcher) {
            val video = threadWith(ComposerVideoState.Idle("file:///v.mp4"))
            val saved = SavedStateHandle(mapOf("composerState" to Json.encodeToString(ComposerThreadState.serializer(), video)))
            val vm = viewModel(saved)
            advanceUntilIdle()
            vm.publish()
            assertTrue(vm.uiState.value.publishQueued)
            vm.dispatch(ComposerAction.AddPost)
            val resolver = mockk<ContentResolver>()
            every { resolver.openInputStream(any()) } throws SecurityException()
            vm.addImages(listOf(Uri.parse("content://photos/1")), resolver)
            assertFalse(vm.uiState.value.publishQueued)
            gate.complete(Unit)
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.threadState.posts
                    .first()
                    .video is ComposerVideoState.Done,
            )
            assertTrue(vm.uiState.value.threadState.hasUnresolvedPhotos)
            assertFalse(requestSlot.isCaptured)
            coVerify(exactly = 0) { draftRepository.save(any(), any()) }
        }

    @Test
    fun `every unfinished video restored without a job publishes after its upload`() =
        runTest(testDispatcher) {
            val unfinished =
                listOf(
                    ComposerVideoState.Idle("file:///v.mp4"),
                    ComposerVideoState.Transcoding("file:///v.mp4", 0.2f),
                    ComposerVideoState.Uploading("file:///v.mp4", 0.6f),
                    ComposerVideoState.Processing("file:///v.mp4", "job", 0.9f),
                )
            for (state in unfinished) {
                gate = CompletableDeferred()
                requestSlot.clear()
                val saved =
                    SavedStateHandle(
                        mapOf(
                            "composerState" to Json.encodeToString(ComposerThreadState.serializer(), threadWith(state)),
                        ),
                    )
                val vm = viewModel(saved) // process-restored composer
                advanceUntilIdle()

                vm.publish()
                advanceUntilIdle()
                assertTrue("$state: queued while uploading", vm.uiState.value.publishQueued)
                assertFalse(requestSlot.isCaptured)

                gate.complete(Unit) // upload finishes: queued publish must fire (it never did before)
                advanceUntilIdle()
                assertTrue("$state: published", requestSlot.isCaptured)
                assertFalse(vm.uiState.value.publishQueued)
            }
        }

    @Test
    fun `reopened video draft uploads once, publishes with that blob, and deletes its media`() =
        runTest(testDispatcher) {
            coEvery { draftRepository.loadDraftState(any()) } returns
                threadWith(ComposerVideoState.Idle("file:///draft/v.mp4"), ref = "video:stable")
            val vm = viewModel()
            advanceUntilIdle()

            vm.selectDraft(mockk(relaxed = true))
            advanceUntilIdle()
            verify(exactly = 1) { videoUploadManager.processAndUploadVideo(Uri.parse("file:///draft/v.mp4"), "p1") }

            vm.publish()
            gate.complete(Unit)
            advanceUntilIdle()

            val video =
                requestSlot.captured.posts
                    .single()
                    .video
            assertNotNull(video)
            assertEquals(uploadedBlob, video!!.preUploadedBlob)
            verify(exactly = 1) { videoUploadManager.processAndUploadVideo(any(), any()) }
            coVerify { draftRepository.delete("draft-1", setOf("video:stable")) }
        }

    @Test
    fun `attach, save draft twice, publish uploads once and keeps one media ref`() =
        runTest(testDispatcher) {
            val resolver = mockk<ContentResolver>(relaxed = true)
            val uri = Uri.parse("content://video/9")
            coEvery { videoMetadataExtractor.extract(uri, resolver) } returns
                ExtractedVideoMetadata(
                    durationMs = 10_000L,
                    width = 1080,
                    height = 1920,
                    sizeBytes = 1_000_000L,
                    mimeType = "video/mp4",
                    thumbnailUri = null,
                )
            val saved = mutableListOf<ComposerThreadState>()
            coEvery { draftRepository.save(capture(saved), any()) } returns Result.success("draft-9")
            val vm = viewModel()
            vm.addVideo(uri, resolver)
            gate.complete(Unit)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.activePost.video is ComposerVideoState.Done)

            vm.saveDraft(closeOnSuccess = false)
            advanceUntilIdle()
            vm.saveDraft(closeOnSuccess = false)
            advanceUntilIdle()
            val refs = saved.map { it.posts.first().videoLocalRefPath }
            assertTrue("saved at least twice, got ${refs.size}", refs.size >= 2)
            assertNotNull(refs[0])
            assertEquals("every save reuses one DraftMediaStore key", setOf(refs[0]), refs.toSet())

            vm.publish()
            advanceUntilIdle()
            assertEquals(
                uploadedBlob,
                requestSlot.captured.posts
                    .single()
                    .video!!
                    .preUploadedBlob,
            )
            verify(exactly = 1) { videoUploadManager.processAndUploadVideo(any(), any()) }
            coVerify(exactly = 0) { postingService.uploadVideo(any(), any()) }
        }

    @Test
    fun `draft round trip keeps media refs and saved state keeps the blob`() {
        val done = ComposerVideoState.Done("file:///v.mp4", "", VideoBlobCodec.encode(uploadedBlob), 1080, 1920)
        val pinned = DraftMapper.withStableLocalRefs(threadWith(done))
        val ref = pinned.posts.single().videoLocalRefPath!!
        assertEquals(pinned, DraftMapper.withStableLocalRefs(pinned))

        val (server, media) = DraftMapper.toServerDraft(pinned, "dev", "Device")
        assertEquals(setOf(ref), media.keys)
        val restored = DraftMapper.fromServerDraft(server, mapOf(ref to java.io.File("/tmp/v.mp4")))
        assertEquals(ref, restored.posts.single().videoLocalRefPath)
        assertEquals(setOf(ref), DraftMapper.localRefs(restored))

        val json = Json.encodeToString(ComposerThreadState.serializer(), pinned)
        val back = Json.decodeFromString(ComposerThreadState.serializer(), json)
        val blobJson = (back.posts.single().video as ComposerVideoState.Done).blobJson
        assertEquals(uploadedBlob, VideoBlobCodec.decode(blobJson))
    }

    @Test
    fun `reconcileVideoUploads backfills missing thumbnail and duration for restored draft`() =
        runTest(testDispatcher) {
            val videoUri = Uri.parse("file:///draft/v_backfill.mp4")
            val thumbUri = Uri.parse("file:///cache/thumb_backfill.jpg")
            coEvery { videoMetadataExtractor.extract(videoUri, any()) } returns
                ExtractedVideoMetadata(
                    durationMs = 24_000L,
                    width = 1920,
                    height = 1080,
                    sizeBytes = 2_000_000L,
                    mimeType = "video/mp4",
                    thumbnailUri = thumbUri,
                )
            coEvery { draftRepository.loadDraftState(any()) } returns
                threadWith(ComposerVideoState.Idle(videoUri.toString()), ref = "video:backfill")

            val vm = viewModel()
            advanceUntilIdle()

            vm.selectDraft(mockk(relaxed = true))
            advanceUntilIdle()

            val video = vm.uiState.value.activePost.video
            assertNotNull(video)
            assertEquals(thumbUri.toString(), video!!.thumbnailUri)
            assertEquals(24_000L, video.durationMs)
            assertEquals(1920, video.width)
            assertEquals(1080, video.height)
        }
}

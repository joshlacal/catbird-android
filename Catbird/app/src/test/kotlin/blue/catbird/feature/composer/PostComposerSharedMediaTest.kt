package blue.catbird.feature.composer

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.repository.DraftRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.MAX_GALLERY_IMAGES
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.navigation.ShareIntentParser
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PostComposerSharedMediaTest {
    private val drafts = mockk<DraftRepository>(relaxed = true)
    private val posting = mockk<PostingService>(relaxed = true)
    private val outbox = mockk<OutboxManager>(relaxed = true)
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
            postingService = posting,
            outboxManager = outbox,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = drafts,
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
    fun `sharedVideoUri nav arg attaches video automatically on fresh launch`() =
        runTest {
            val videoUri = Uri.parse("content://media/external/video/77")
            coEvery { videoMetadataExtractor.extract(videoUri, contentResolver) } returns
                ExtractedVideoMetadata(
                    durationMs = 15_000L,
                    width = 1280,
                    height = 720,
                    sizeBytes = 5 * 1024 * 1024L,
                    mimeType = "video/mp4",
                    thumbnailUri = null,
                )
            every { videoUploadManager.processAndUploadVideo(videoUri, any()) } returns
                flowOf(
                    ComposerVideoState.Done(uri = videoUri.toString(), jobId = "j1", blobJson = "{}", width = 1280, height = 720),
                )

            val handle =
                SavedStateHandle(
                    mapOf(
                        "initialText" to "Check this clip",
                        "sharedVideoUri" to ShareIntentParser.encodeSingleUri(videoUri.toString()),
                    ),
                )
            val vm = createViewModel(handle)
            advanceUntilIdle()

            assertEquals("Check this clip", vm.uiState.value.activePost.text)
            assertNotNull(vm.uiState.value.activePost.video)
            assertTrue(vm.uiState.value.activePost.video is ComposerVideoState.Done)
            coVerify(exactly = 1) { videoMetadataExtractor.extract(videoUri, contentResolver) }
        }

    @Test
    fun `restored composerState does not re-attach sharedVideoUri on process death`() =
        runTest {
            val videoUri = Uri.parse("content://media/external/video/88")
            val savedState =
                ComposerThreadState(
                    posts = listOf(ComposerPostDraft(id = "p1", text = "Restored text")),
                )
            val handle =
                SavedStateHandle(
                    mapOf(
                        "composerState" to json.encodeToString(savedState),
                        "sharedVideoUri" to ShareIntentParser.encodeSingleUri(videoUri.toString()),
                    ),
                )

            val vm = createViewModel(handle)
            advanceUntilIdle()

            assertEquals("Restored text", vm.uiState.value.activePost.text)
            assertNull(vm.uiState.value.activePost.video)
            coVerify(exactly = 0) { videoMetadataExtractor.extract(any(), any()) }
        }

    @Test
    fun `unreadable shared image keeps a removable slot after process death`() =
        runTest {
            val badUri = Uri.parse("content://restricted.provider/image/1")
            every { contentResolver.openInputStream(badUri) } throws SecurityException("No URI permission")

            val handle =
                SavedStateHandle(
                    mapOf(
                        "sharedImageUris" to ShareIntentParser.encodeUriList(listOf(badUri.toString())),
                    ),
                )
            val vm = createViewModel(handle)

            val restored = createViewModel(SavedStateHandle(mapOf("composerState" to handle.get<String>("composerState"))))
            advanceUntilIdle()
            for (editor in listOf(vm, restored)) {
                val post = editor.uiState.value.activePost
                val slot = post.images.single()
                assertFalse(slot.importing)
                assertEquals(badUri.toString(), slot.importSource)
                assertFalse(editor.uiState.value.canPost)
                editor.dispatch(ComposerAction.RemoveImage(post.id, slot.id))
                assertTrue(editor.uiState.value.activePost.isEmpty)
            }
        }

    @Test
    fun `picker result survives recreation and remains bound to its original post`() =
        runTest {
            val saved = SavedStateHandle(mapOf("openGallery" to true))
            val vm = createViewModel(saved)
            assertTrue(vm.uiState.value.openGalleryOnStart)
            vm.beginPhotoPicker()
            val restored = createViewModel(saved)
            assertFalse(restored.uiState.value.openGalleryOnStart)
            restored.dispatch(ComposerAction.AddPost)
            val uri = Uri.parse("content://photos/unavailable")
            every { contentResolver.openInputStream(uri) } throws SecurityException()
            restored.finishPhotoPicker(listOf(uri))
            restored.finishPhotoPicker(listOf(uri))
            advanceUntilIdle()
            val thread = restored.uiState.value.threadState
            assertEquals(
                uri.toString(),
                thread.posts
                    .first()
                    .images
                    .single()
                    .importSource,
            )
            assertTrue(thread.activePost.images.isEmpty())
            assertFalse(restored.uiState.value.canPost)
        }

    @Test
    fun `caption cannot post while selected photos are being decoded`() =
        runTest {
            val vm = createViewModel(SavedStateHandle(mapOf("initialText" to "At the lake")))
            assertTrue(vm.uiState.value.canPost)
            val source = Uri.parse("content://photos/1")
            every { contentResolver.openInputStream(source) } throws SecurityException()
            vm.addImages(listOf(source), contentResolver)
            assertFalse(vm.uiState.value.canPost)
            vm.publish()
            vm.queuePostOffline()
            vm.saveDraft()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.canPost)
            vm.publish()
            vm.queuePostOffline()
            vm.saveDraft()
            advanceUntilIdle()
            coVerify(exactly = 0) {
                drafts.save(any(), any())
                posting.publishThread(any())
                outbox.enqueuePost(any())
            }
            val post = vm.uiState.value.activePost
            vm.dispatch(ComposerAction.RemoveImage(post.id, post.images.single().id))
            assertTrue(vm.uiState.value.canPost)
        }

    @Test
    fun `retry keeps the middle photo in its original post even after focus changes`() =
        runTest {
            val vm = createViewModel(SavedStateHandle())
            val id = vm.uiState.value.activePost.id
            val sources = (1..3).map { Uri.parse("content://photos/$it") }
            mockkStatic(Context::processAndSaveImage)
            try {
                every { context.processAndSaveImage(sources[0], contentResolver) } returns Triple(File("/cache/1.jpg"), 120, 60)
                every { context.processAndSaveImage(sources[1], contentResolver) } throws SecurityException()
                every { context.processAndSaveImage(sources[2], contentResolver) } returns Triple(File("/cache/3.jpg"), 120, 60)
                vm.addImages(sources, contentResolver)
                val ids =
                    vm.uiState.value.activePost.images
                        .map { it.id }
                vm.dispatch(ComposerAction.AddPost)
                advanceUntilIdle()
                val failed =
                    vm.uiState.value.threadState.posts
                        .first()
                        .images
                assertEquals(listOf(null, sources[1].toString(), null), failed.map { it.importSource })
                assertFalse(vm.uiState.value.canPost)
                coVerify(exactly = 0) { drafts.save(any(), any()) }
                every { context.processAndSaveImage(sources[1], contentResolver) } returns Triple(File("/cache/2.jpg"), 120, 60)
                vm.retryPhoto(id, ids[1])
                vm.retryPhoto(id, ids[1])
                advanceUntilIdle()
                val images =
                    vm.uiState.value.threadState.posts
                        .first()
                        .images
                assertEquals(ids, images.map { it.id })
                assertEquals(listOf("1.jpg", "2.jpg", "3.jpg"), images.map { Uri.parse(it.uri).lastPathSegment })
                assertTrue(
                    vm.uiState.value.activePost.images
                        .isEmpty(),
                )
                assertTrue(vm.uiState.value.canPost)
                io.mockk.verify(exactly = 2) { context.processAndSaveImage(sources[1], contentResolver) }
            } finally {
                unmockkStatic(Context::processAndSaveImage)
            }
        }

    @Test
    fun `stale decoder cannot replace a new attempt or a restored copy and media cannot evict it`() {
        val slot = ComposerImageRef("one", "", importSource = "content://photos/1", importing = true)
        val post = ComposerPostDraft(images = listOf(slot))
        val state = ComposerThreadState(posts = listOf(post))
        val stale = ComposerAction.UpdateImport(post.id, slot, ComposerImageRef("one", "file:///photo"))
        val newAttempt = state.copy(posts = listOf(post.copy(images = listOf(slot.copy()))))
        assertEquals(newAttempt, composerReduce(newAttempt, stale))
        val removed = composerReduce(state, ComposerAction.RemoveImage(post.id, slot.id))
        assertEquals(removed, composerReduce(removed, stale))
        assertEquals(state, composerReduce(state, ComposerAction.SetVideo(post.id, ComposerVideoState.Idle("content://video/1"))))
        assertEquals(
            state,
            composerReduce(
                state,
                ComposerAction.SetGif(
                    post.id,
                    ComposerGif("https://example.test/gif"),
                ),
            ),
        )
    }

    @Test
    fun `pasteImages respects MAX_GALLERY_IMAGES cap and emits toast feedback`() =
        runTest {
            val vm = createViewModel(SavedStateHandle())
            val events = mutableListOf<ComposerEvent>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
            try {
                val uris = (1..12).map { Uri.parse("content://clipboard/image/$it") }
                mockkStatic(Context::processAndSaveImage)
                try {
                    for (index in uris.indices) {
                        every { context.processAndSaveImage(uris[index], contentResolver) } returns
                            Triple(File("/cache/pasted_${index + 1}.jpg"), 100, 100)
                    }

                    vm.pasteImages(uris, contentResolver)
                    advanceUntilIdle()

                    assertEquals(MAX_GALLERY_IMAGES, vm.uiState.value.activePost.images.size)
                    assertTrue(
                        events.any {
                            it is ComposerEvent.ShowToast &&
                                it.message.contains("Only $MAX_GALLERY_IMAGES of 12")
                        },
                    )

                    vm.pasteImages(listOf(Uri.parse("content://clipboard/image/13")), contentResolver)
                    advanceUntilIdle()

                    assertEquals(MAX_GALLERY_IMAGES, vm.uiState.value.activePost.images.size)
                    assertTrue(
                        events.any {
                            it is ComposerEvent.ShowToast &&
                                it.message.contains("up to $MAX_GALLERY_IMAGES images")
                        },
                    )
                } finally {
                    unmockkStatic(Context::processAndSaveImage)
                }
            } finally {
                collector.cancel()
            }
        }

    @Test
    fun `pasteImages emits toast and blocks import when post already has video, GIF, or Bluemoji sticker`() =
        runTest {
            val pastedUri = listOf(Uri.parse("content://clipboard/image/blocked"))
            val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
            val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
            val sticker =
                BluemojiItem(
                    uri = "at://$did/blue.moji.collection.item/wave",
                    cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
                    did = did,
                    name = ":catbird_wave:",
                    alt = "Wave",
                    inlineFormats = mapOf("png_128" to asset),
                    stickerFormats = mapOf("png_512" to asset),
                )

            val blockedCases =
                listOf<Triple<Int, String, (PostComposerViewModel, String) -> Unit>>(
                    Triple(R.string.composer_paste_images_blocked_video, "video") { vm, postId ->
                        vm.dispatch(ComposerAction.SetVideo(postId, ComposerVideoState.Idle("content://video/1")))
                    },
                    Triple(R.string.composer_paste_images_blocked_gif, "GIF") { vm, postId ->
                        vm.dispatch(ComposerAction.SetGif(postId, ComposerGif("https://example.test/gif")))
                    },
                    Triple(R.string.composer_paste_images_blocked_sticker, "sticker") { vm, postId ->
                        vm.dispatch(ComposerAction.SetSticker(postId, sticker))
                    },
                )

            val appContext = ApplicationProvider.getApplicationContext<Context>()
            for ((expectedRes, expectedLabel, attachBlocker) in blockedCases) {
                val vm = createViewModel(SavedStateHandle())
                val postId = vm.uiState.value.activePost.id
                attachBlocker(vm, postId)
                val events = mutableListOf<ComposerEvent>()
                val collector = launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
                try {
                    vm.pasteImages(pastedUri, contentResolver, postId)
                    advanceUntilIdle()

                    assertTrue(
                        "Expected images to stay empty when blocked by $expectedLabel",
                        vm.uiState.value.activePost.images
                            .isEmpty(),
                    )
                    assertTrue(
                        "Expected ShowToastRes($expectedRes) for $expectedLabel, got $events",
                        events.contains(ComposerEvent.ShowToastRes(expectedRes)),
                    )
                    assertTrue(
                        "Expected localized resource to mention $expectedLabel",
                        appContext.getString(expectedRes).contains(expectedLabel),
                    )
                } finally {
                    collector.cancel()
                }
            }
        }

    @Test
    fun `pasteImages ignores unsupported file and android resource schemes`() =
        runTest {
            val vm = createViewModel(SavedStateHandle())
            val contentUri = Uri.parse("content://clipboard/image/allowed.png")
            val fileUri = Uri.parse("file:///storage/emulated/0/Pictures/private.png")
            val resourceUri = Uri.parse("android.resource://blue.catbird/drawable/sample.png")
            mockkStatic(Context::processAndSaveImage)
            try {
                every { context.processAndSaveImage(contentUri, contentResolver) } returns
                    Triple(File("/cache/pasted_allowed.jpg"), 100, 100)

                vm.pasteImages(listOf(fileUri, resourceUri), contentResolver)
                advanceUntilIdle()
                assertTrue(
                    vm.uiState.value.activePost.images
                        .isEmpty(),
                )

                vm.pasteImages(listOf(fileUri, contentUri, resourceUri), contentResolver)
                advanceUntilIdle()
                assertEquals(
                    1,
                    vm.uiState.value.activePost.images.size,
                )
                io.mockk.verify(exactly = 1) { context.processAndSaveImage(contentUri, contentResolver) }
                io.mockk.verify(exactly = 0) { context.processAndSaveImage(fileUri, contentResolver) }
                io.mockk.verify(exactly = 0) { context.processAndSaveImage(resourceUri, contentResolver) }
            } finally {
                unmockkStatic(Context::processAndSaveImage)
            }
        }
}

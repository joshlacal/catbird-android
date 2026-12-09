package blue.catbird.feature.composer

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.LinkResolver
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.services.posting.PostingService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerAltTextAndPreviewsTest {

    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>(relaxed = true)
    private val linkResolver = mockk<LinkResolver>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val requireAltFlow = MutableStateFlow(false)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } answers { requireAltFlow.value }
        every { settingsRepository.observeRequireAltText() } returns requireAltFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): PostComposerViewModel {
        return PostComposerViewModel(
            savedStateHandle = SavedStateHandle(),
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = linkResolver,
            gifRepository = mockk(relaxed = true),
            draftRepository = mockk(relaxed = true),
            settingsRepository = settingsRepository,
            preferencesRepository = mockk(relaxed = true),
            languageSuggester = mockk(relaxed = true),
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )
    }

    @Test
    fun `observeRequireAltText enforces alt text across images, videos, GIFs, and thread posts`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        val post1Id = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(post1Id, "Post 1"))
        vm.dispatch(
            ComposerAction.AddImages(
                post1Id,
                listOf(ComposerImageRef(id = "img-1", uri = "file:///img1.jpg", altText = ""))
            )
        )

        // Setting disabled: canPost is true, no warning
        assertFalse(vm.uiState.value.requireAltText)
        assertTrue(vm.uiState.value.canPost)
        assertFalse(vm.uiState.value.missingAltWarning)

        // Enable requireAltText via settings flow
        requireAltFlow.value = true
        advanceUntilIdle()

        assertTrue(vm.uiState.value.requireAltText)
        assertFalse(vm.uiState.value.canPost)
        assertTrue(vm.uiState.value.missingAltWarning)

        // Add second post in thread and focus it — warning must STILL be true because post 1 is missing alt!
        vm.dispatch(ComposerAction.AddPost)
        val post2Id = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(post2Id, "Post 2 text only"))
        assertTrue(vm.uiState.value.missingAltWarning)
        assertFalse(vm.uiState.value.canPost)

        // Fill image alt on post 1 -> thread becomes postable
        vm.dispatch(ComposerAction.SetAlt(post1Id, "img-1", "A sunny landscape"))
        assertFalse(vm.uiState.value.missingAltWarning)
        assertTrue(vm.uiState.value.canPost)

        // Attach video without alt on post 2 -> blocks posting
        vm.dispatch(
            ComposerAction.SetVideo(
                post2Id,
                ComposerVideoState.Done(uri = "file:///v.mp4", jobId = "j1", blobJson = "{}")
            )
        )
        assertTrue(vm.uiState.value.missingAltWarning)
        assertFalse(vm.uiState.value.canPost)

        // Set video alt -> re-enables posting
        vm.dispatch(ComposerAction.SetVideoAlt(post2Id, "Ocean waves"))
        assertFalse(vm.uiState.value.missingAltWarning)
        assertTrue(vm.uiState.value.canPost)

        // Attach GIF without alt -> blocks posting
        vm.dispatch(
            ComposerAction.SetGif(
                post2Id,
                ComposerGif(url = "https://tenor.com/a.gif", title = "Wave", previewUrl = "p", alt = "")
            )
        )
        assertTrue(vm.uiState.value.missingAltWarning)
        assertFalse(vm.uiState.value.canPost)

        // Set GIF alt -> re-enables posting
        vm.dispatch(ComposerAction.SetGifAlt(post2Id, "Person waving"))
        assertFalse(vm.uiState.value.missingAltWarning)
        assertTrue(vm.uiState.value.canPost)
    }

    @Test
    fun `attaching external link populates resolvedLinks OpenGraph metadata`() = runTest {
        val url = "https://catbird.blue/news"
        val og = ResolvedLink.External(
            uri = url,
            title = "Catbird News",
            description = "Fast ATProto client",
            thumbUrl = "https://catbird.blue/og.png",
        )
        coEvery { linkResolver.resolve(url) } returns Result.success(og)

        val vm = createViewModel()
        advanceUntilIdle()

        val postId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.AttachLink(postId, url))
        advanceUntilIdle()

        assertEquals(og, vm.uiState.value.resolvedLinks[url])
        assertFalse(url in vm.uiState.value.loadingPreviewUrls)
    }

    @Test
    fun `attaching quote with embedding disabled clears quote and emits toast`() = runTest {
        val postUrl = "https://bsky.app/profile/bob.bsky.social/post/3blocked1"
        coEvery { linkResolver.resolve(postUrl) } returns Result.failure(
            LinkResolver.EmbeddingDisabledException()
        )

        val vm = createViewModel()
        advanceUntilIdle()

        val events = mutableListOf<ComposerEvent>()
        val collectJob = launch { vm.events.collect { events.add(it) } }

        val postId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.AttachLink(postId, postUrl))
        advanceUntilIdle()

        assertNull(vm.uiState.value.activePost.quoteUri)
        assertTrue(events.any { it is ComposerEvent.ShowToast && it.message.contains("disabled", ignoreCase = true) })

        collectJob.cancel()
    }
}

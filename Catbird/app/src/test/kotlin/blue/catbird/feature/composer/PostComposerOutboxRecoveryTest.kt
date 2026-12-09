package blue.catbird.feature.composer

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.repository.DraftRepository
import blue.catbird.domain.model.DraftPost
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.network.NetworkMonitor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetPostsOutput
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.posting.PostingService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerOutboxRecoveryTest {

    private class FakeNetworkMonitor(initialOnline: Boolean = true) : NetworkMonitor {
        private val _isOnline = MutableStateFlow(initialOnline)
        override val isOnline: Flow<Boolean> = _isOnline.asStateFlow()
        fun setOnline(online: Boolean) {
            _isOnline.value = online
        }
        override fun isCurrentlyOnline(): Boolean = _isOnline.value
    }

    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>(relaxed = true)
    private val draftRepository = mockk<DraftRepository>(relaxed = true)
    private val outboxManager = mockk<OutboxManager>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val settingsRepository = mockk<blue.catbird.data.settings.SettingsRepository>(relaxed = true)
    private lateinit var networkMonitor: FakeNetworkMonitor

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
        networkMonitor = FakeNetworkMonitor(initialOnline = true)
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()): PostComposerViewModel {
        return PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = draftRepository,
            settingsRepository = settingsRepository,
            preferencesRepository = mockk(relaxed = true),
            languageSuggester = mockk(relaxed = true),
            atProtoClient = atProtoClient,
            sessionManager = mockk(relaxed = true),
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
            outboxManager = outboxManager,
            networkMonitor = networkMonitor,
        )
    }

    @Test
    fun `failed reply target fetch blocks posting until retried or detached`() = runTest {
        val targetUri = "at://did:plc:parent/app.bsky.feed.post/3parent1"
        coEvery { atProtoClient.app.bsky.feed.getPosts(any()) } throws IOException("Offline")
        networkMonitor.setOnline(false)

        val vm = createViewModel(SavedStateHandle(mapOf("replyToUri" to targetUri)))
        advanceUntilIdle()

        val activeId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(activeId, "My reply"))

        // Target failed: cannot publish orphaned top-level post
        assertTrue(vm.uiState.value.targetFetchFailed)
        assertNotNull(vm.uiState.value.targetFetchError)
        assertFalse(vm.uiState.value.canPost)

        // Detach unavailable target -> allows posting as new top-level post
        vm.detachUnavailableTarget()
        assertFalse(vm.uiState.value.isReplying)
        assertFalse(vm.uiState.value.targetFetchFailed)
        assertTrue(vm.uiState.value.canPost)
    }

    @Test
    fun `retryTargetFetch restores replyRef and enables reply posting`() = runTest {
        val targetUri = "at://did:plc:parent/app.bsky.feed.post/3parent2"
        coEvery { atProtoClient.app.bsky.feed.getPosts(any()) } throws IOException("Temporary error")

        val vm = createViewModel(SavedStateHandle(mapOf("replyToUri" to targetUri)))
        advanceUntilIdle()

        val activeId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(activeId, "My reply"))
        assertTrue(vm.uiState.value.targetFetchFailed)
        assertFalse(vm.uiState.value.canPost)

        // Now server responds
        val parentPost = AppBskyFeedDefsPostView(
            uri = ATProtocolURI(targetUri),
            cid = CID("bafyParent2"),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:parent"),
                handle = Handle("parent.bsky.social"),
            ),
            record = buildJsonObject { put("text", "Parent body") },
            indexedAt = ATProtocolDate("2026-12-09T00:00:00Z"),
        )
        coEvery { atProtoClient.app.bsky.feed.getPosts(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyFeedGetPostsOutput(posts = listOf(parentPost)),
        )

        vm.retryTargetFetch()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.targetFetchFailed)
        assertTrue(vm.uiState.value.hasResolvedReplyTarget)
        assertTrue(vm.uiState.value.canPost)
    }

    @Test
    fun `offline single post publish offers Queue Offline and enqueues via OutboxManager`() = runTest {
        networkMonitor.setOnline(false)
        val draftSlot = slot<DraftPost>()
        coEvery { outboxManager.enqueuePost(capture(draftSlot), any()) } returns "outbox-1"

        val vm = createViewModel()
        advanceUntilIdle()

        val events = mutableListOf<ComposerEvent>()
        val collectJob = launch { vm.events.collect { events.add(it) } }

        val postId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(postId, "Subway update"))
        vm.publish()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.canQueueOffline)

        vm.queuePostOffline()
        advanceUntilIdle()

        coVerify(exactly = 1) { outboxManager.enqueuePost(any(), any()) }
        assertEquals("Subway update", draftSlot.captured.text)
        assertTrue(events.contains(ComposerEvent.CloseComposer))

        collectJob.cancel()
    }

    @Test
    fun `offline multi-post thread disables single-post outbox queueing and routes to draft recovery`() = runTest {
        networkMonitor.setOnline(false)
        val vm = createViewModel()
        advanceUntilIdle()

        val p1 = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(p1, "Thread 1/2"))
        vm.dispatch(ComposerAction.AddPost)
        val p2 = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(p2, "Thread 2/2"))

        vm.publish()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.canQueueOffline)
    }

    @Test
    fun `transient publish failure maps to plain-language error and enables Queue Offline`() = runTest {
        coEvery { postingService.publishThread(any()) } returns Result.failure(IOException("SocketTimeoutException"))
        val vm = createViewModel()
        advanceUntilIdle()

        val postId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(postId, "Transient failure post"))
        vm.publish()
        advanceUntilIdle()

        val err = vm.uiState.value.error
        assertNotNull(err)
        assertFalse(err!!.contains("SocketTimeoutException"))
        assertTrue(vm.uiState.value.canQueueOffline)

        vm.dismissError()
        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.canQueueOffline)
    }

    @Test
    fun `offline post with external link disables single-post outbox queueing to preserve embed`() = runTest {
        networkMonitor.setOnline(false)
        val vm = createViewModel()
        advanceUntilIdle()

        val postId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(postId, "Check out https://catbird.blue"))
        vm.dispatch(ComposerAction.AttachLink(postId, "https://catbird.blue"))

        vm.publish()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.canQueueOffline)
    }

    @Test
    fun `cancelling in-flight fetchTargetPost via detachUnavailableTarget does not clobber detached state`() = runTest {
        val pendingResponse = CompletableDeferred<ATProtoResponse<AppBskyFeedGetPostsOutput>>()
        coEvery { atProtoClient.app.bsky.feed.getPosts(any()) } coAnswers { pendingResponse.await() }

        val vm = createViewModel(
            SavedStateHandle(mapOf("replyToUri" to "at://did:plc:parent/app.bsky.feed.post/slow"))
        )
        runCurrent()

        assertTrue(vm.uiState.value.isLoadingTarget)
        vm.dispatch(ComposerAction.UpdateText(vm.uiState.value.activePost.id, "Posting standalone instead"))

        // Detach while target fetch is still in flight; cancellation must rethrow and not set targetFetchFailed
        vm.detachUnavailableTarget()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isReplying)
        assertFalse(vm.uiState.value.isLoadingTarget)
        assertFalse(vm.uiState.value.targetFetchFailed)
        assertNull(vm.uiState.value.targetFetchError)
        assertTrue(vm.uiState.value.canPost)
    }

    @Test
    fun `queuePostOffline preserves DraftMediaStore local refs on disk when images are attached`() = runTest {
        mockkStatic(Uri::class)
        try {
            val parsedUri = mockk<Uri>(relaxed = true)
            every { parsedUri.toString() } returns "file:///data/drafts/img1.jpg"
            every { Uri.parse(any()) } returns parsedUri

            networkMonitor.setOnline(false)
            coEvery { outboxManager.enqueuePost(any(), any()) } returns "outbox-img-1"
            coEvery { draftRepository.delete(any(), any()) } returns Result.success(Unit)

            val restoredThread = ComposerThreadState(
                draftId = "draft-img-1",
                posts = listOf(
                    ComposerPostDraft(
                        id = "p1",
                        text = "Offline photo post",
                        images = listOf(
                            ComposerImageRef(
                                id = "img-1",
                                uri = "file:///data/drafts/img1.jpg",
                                altText = "A cat on a windowsill",
                                localRefPath = "drafts/img1.jpg",
                            )
                        ),
                    )
                ),
            )
            val vm = createViewModel(
                SavedStateHandle(mapOf("composerState" to Json.encodeToString(restoredThread)))
            )
            advanceUntilIdle()

            vm.publish()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.canQueueOffline)

            vm.queuePostOffline()
            advanceUntilIdle()

            coVerify(exactly = 1) { outboxManager.enqueuePost(any(), any()) }
            coVerify(exactly = 1) { draftRepository.delete("draft-img-1", emptySet()) }
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun `offline post with unresolved quote disables outbox queueing while resolved quote allows it`() = runTest {
        networkMonitor.setOnline(false)
        val vm = createViewModel()
        advanceUntilIdle()

        val postId = vm.uiState.value.activePost.id
        vm.dispatch(ComposerAction.UpdateText(postId, "Quoting offline"))
        vm.dispatch(ComposerAction.SetQuote(postId, "https://bsky.app/profile/alice.bsky.social/post/3abc", preview = null))

        vm.publish()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.canQueueOffline)

        // Once quote metadata resolves with a real AT URI + CID, offline queueing becomes eligible
        vm.dispatch(
            ComposerAction.UpdateQuotePreview(
                postId,
                ComposerQuotePreview(
                    uri = "at://did:plc:alice/app.bsky.feed.post/3abc",
                    cid = "bafyreiquote123",
                    authorHandle = "alice.bsky.social",
                    text = "Original post",
                ),
            )
        )
        vm.publish()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.canQueueOffline)
    }
}

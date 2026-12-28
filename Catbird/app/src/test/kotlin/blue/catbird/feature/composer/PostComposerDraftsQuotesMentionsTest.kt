package blue.catbird.feature.composer

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.outbox.NoOpOutboxManager
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.repository.DraftSummary
import blue.catbird.data.repository.GifRepository
import blue.catbird.data.repository.LinkResolver
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerGif
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerQuotePreview
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPost
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetPostsOutput
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.ThreadPublishRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerDraftsQuotesMentionsTest {
    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>()
    private val searchRepository = mockk<SearchRepository>(relaxed = true)
    private val linkResolver = mockk<LinkResolver>(relaxed = true)
    private val gifRepository = mockk<GifRepository>(relaxed = true)
    private val draftRepository = mockk<DraftRepository>(relaxed = true)
    private val settingsRepository = mockk<blue.catbird.data.settings.SettingsRepository>(relaxed = true)
    private val preferencesRepository = mockk<blue.catbird.data.prefs.PreferencesRepository>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
        outbox: OutboxManager = NoOpOutboxManager,
    ): PostComposerViewModel {
        return PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            outboxManager = outbox,
            postingService = postingService,
            searchRepository = searchRepository,
            linkResolver = linkResolver,
            gifRepository = gifRepository,
            draftRepository = draftRepository,
            settingsRepository = settingsRepository,
            preferencesRepository = preferencesRepository,
            languageSuggester = mockk(relaxed = true),
            atProtoClient = atProtoClient,
            sessionManager = mockk(relaxed = true),
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )
    }

    @Test
    fun hideAppliesToInactiveThreadEntryAndRejectsStaleTaps() =
        runTest {
            val url = "https://example.org/post"
            val preview = ResolvedLink.External(url, "News", "Winter", null)
            coEvery { linkResolver.resolve(url) } returns Result.success(preview)
            val vm = createViewModel(SavedStateHandle(mapOf("initialText" to "Read $url")))
            val first = vm.uiState.value.activePost
            vm.changeLinkText(first)
            assertEquals("Read $url", vm.uiState.value.activePost.text)
            advanceUntilIdle()
            vm.dispatch(ComposerAction.AddPost)
            val second = vm.uiState.value.activePost
            vm.changeLinkText(first)
            vm.changeLinkText(first)
            assertEquals(
                "Read ",
                vm.uiState.value.threadState.posts
                    .first()
                    .text,
            )
            assertEquals(second, vm.uiState.value.activePost)
            assertNull(vm.uiState.value.pendingCursorSelection)
        }

    @Test
    fun hideKeepsCardOnPublishAndGuardsAgainstMissingPreviewOnRestore() =
        runTest {
            val url = "https://example.org/post"
            val preview = ResolvedLink.External("https://example.org/redirect", "News", "Winter", null)
            coEvery { linkResolver.resolve(url) } returns Result.success(preview)
            val request = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(request)) } returns
                Result.success(listOf("at://did:plc:test/app.bsky.feed.post/1"))
            val saved = SavedStateHandle(mapOf("initialText" to url))
            val outbox = mockk<OutboxManager>(relaxed = true)
            val vm = createViewModel(saved, outbox)
            advanceUntilIdle()
            vm.changeLinkText(vm.uiState.value.activePost)
            assertEquals(
                0,
                vm.uiState.value.pendingCursorSelection
                    ?.cursorPosition,
            )
            assertTrue(vm.uiState.value.canPost)
            vm.queuePostOffline()
            advanceUntilIdle()
            coVerify(exactly = 0) { outbox.enqueuePost(any()) }
            coEvery { linkResolver.resolve(url) } returns Result.failure(IllegalStateException("Offline"))
            val restored = createViewModel(saved)
            advanceUntilIdle()
            assertFalse(restored.uiState.value.canPost)
            restored.publish()
            advanceUntilIdle()
            assertFalse(request.isCaptured)
            vm.publish()
            advanceUntilIdle()
            assertEquals(
                "",
                request.captured.posts
                    .single()
                    .text,
            )
            assertEquals(
                preview.copy(uri = url),
                request.captured.posts
                    .single()
                    .externalLink,
            )
        }

    @Test
    fun explicitDefaultAndCurrentPostAreIndependent() =
        runTest {
            var preference = "en,ja"
            every { settingsRepository.postLanguage } answers { preference }
            every { settingsRepository.postLanguage = any() } answers { preference = firstArg<String>() }
            val handle = SavedStateHandle()
            val composer = createViewModel(handle)
            assertEquals(listOf("en", "ja"), composer.uiState.value.threadState.languages)
            composer.applyLanguages(listOf("es", "ja"), useForNewPosts = false)
            assertEquals("en,ja", preference)
            composer.applyLanguages(listOf("es", "ES", "ja", "pt-BR", "de"), useForNewPosts = true)
            assertEquals("es,ja,pt-BR", preference)

            composer.applyLanguages(emptyList(), useForNewPosts = true)
            every { settingsRepository.observePostLanguage() } returns kotlinx.coroutines.flow.flowOf(preference)
            val restored = createViewModel(handle)
            val fresh = createViewModel()
            advanceUntilIdle()
            val restoredLanguages = restored.uiState.value.threadState.languages
            assertTrue(restoredLanguages.isEmpty())
            assertEquals(listOf("es", "ja", "pt-BR"), fresh.uiState.value.threadState.languages)
        }

    @Test
    fun successfulPublishRemembersActualPostLanguages() =
        runTest {
            val request = slot<ThreadPublishRequest>()
            coEvery {
                postingService.publishThread(capture(request))
            } returns Result.success(listOf("at://did:example:a/app.bsky.feed.post/1"))
            val composer = createViewModel()
            val tags = listOf("ja", "es")
            composer.applyLanguages(tags, useForNewPosts = false)
            composer.dispatch(ComposerAction.UpdateText(composer.uiState.value.activePost.id, "Hola"))
            composer.publish()
            advanceUntilIdle()
            assertEquals(tags, request.captured.languages)
            val singlePost = request.captured.posts.single()
            assertEquals(tags, singlePost.languages)
            coVerify(exactly = 1) { settingsRepository.savePostLanguageToHistory(tags) }
        }

    @Test
    fun `saveDraft persists via DraftRepository and closes composer on success`() =
        runTest {
            coEvery { draftRepository.save(any(), any()) } returns Result.success("draft-99")
            val vm = createViewModel()
            advanceUntilIdle()

            val events = mutableListOf<ComposerEvent>()
            val collectJob = launch { vm.events.collect { events.add(it) } }

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Hello draft"))
            vm.saveDraft(closeOnSuccess = true)
            advanceUntilIdle()

            assertEquals("draft-99", vm.uiState.value.threadState.draftId)
            assertFalse(vm.uiState.value.threadState.isDirty)
            assertEquals(DraftSaveStatus.Saved, vm.uiState.value.draftSaveStatus)
            assertTrue(events.contains(ComposerEvent.CloseComposer))
            coVerify(exactly = 1) { draftRepository.save(any(), null) }

            collectJob.cancel()
        }

    @Test
    fun `saveDraft failure keeps composer open and emits toast`() =
        runTest {
            coEvery { draftRepository.save(any(), any()) } returns
                Result.failure(
                    DraftRepository.DraftLimitReachedException(),
                )
            val vm = createViewModel()
            advanceUntilIdle()

            val events = mutableListOf<ComposerEvent>()
            val collectJob = launch { vm.events.collect { events.add(it) } }

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Unsaved text"))
            vm.saveDraft(closeOnSuccess = true)
            advanceUntilIdle()

            assertFalse(events.contains(ComposerEvent.CloseComposer))
            assertTrue(events.any { it is ComposerEvent.ShowToast })
            assertTrue(vm.uiState.value.autosaveDisabledForLimit)
            assertTrue(vm.uiState.value.draftSaveStatus is DraftSaveStatus.Error)
            assertEquals("Unsaved text", vm.uiState.value.activePost.text)

            collectJob.cancel()
        }

    @Test
    fun `debounced autosave saves once after idle and reuses draftId on subsequent edit`() =
        runTest {
            coEvery { draftRepository.save(any(), null) } returns Result.success("auto-1")
            coEvery { draftRepository.save(any(), "auto-1") } returns Result.success("auto-1")

            val vm = createViewModel()
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "First"))
            advanceTimeBy(1_000)
            vm.dispatch(ComposerAction.UpdateText(postId, "First edit"))
            advanceTimeBy(PostComposerViewModel.AUTOSAVE_DEBOUNCE_MS + 100)
            advanceUntilIdle()

            assertEquals("auto-1", vm.uiState.value.threadState.draftId)
            assertEquals(DraftSaveStatus.Saved, vm.uiState.value.draftSaveStatus)
            coVerify(exactly = 1) { draftRepository.save(any(), null) }

            vm.dispatch(ComposerAction.UpdateText(postId, "Second edit"))
            advanceTimeBy(PostComposerViewModel.AUTOSAVE_DEBOUNCE_MS + 100)
            advanceUntilIdle()

            coVerify(exactly = 1) { draftRepository.save(any(), "auto-1") }
        }

    @Test
    fun incompleteDraftRequiresConsentBeforeAutosavingIndependentText() =
        runTest {
            val summary = mockk<DraftSummary>(relaxed = true)
            every { summary.draft } returns
                AppBskyDraftDefsDraft(posts = listOf(AppBskyDraftDefsDraftPost(text = "Hello :wave:")))
            coEvery { draftRepository.loadDraftState(summary) } throws DraftRepository.MissingDraftMediaException()
            coEvery { draftRepository.save(any(), null) } returns Result.success("copy")
            val vm = createViewModel()
            advanceUntilIdle()
            val current = ComposerThreadState(posts = listOf(ComposerPostDraft(text = "Still editing")), draftId = "current")
            vm.dispatch(ComposerAction.RestoreFromDraft(current))
            vm.selectDraft(summary)
            advanceUntilIdle()
            assertEquals(summary, vm.uiState.value.incompleteDraft)
            vm.dismissIncompleteDraft()
            assertNull(vm.uiState.value.incompleteDraft)
            assertEquals(current, vm.uiState.value.threadState)
            coVerify(exactly = 0) { draftRepository.save(any(), any()) }

            vm.selectDraft(summary)
            advanceUntilIdle()
            vm.copyIncompleteDraftText()
            advanceTimeBy(PostComposerViewModel.AUTOSAVE_DEBOUNCE_MS - 1)
            val copy = vm.uiState.value.threadState
            assertNull(copy.draftId)
            assertEquals("Hello :wave:", copy.activePost.text)
            assertFalse(copy.activePost.hasBluemoji)
            assertTrue(copy.isDirty)
            coVerify(exactly = 0) { draftRepository.save(any(), any()) }
            advanceTimeBy(2)
            advanceUntilIdle()
            coVerify(exactly = 1) { draftRepository.save(any(), null) }
            coVerify(exactly = 1) { draftRepository.save(any(), any()) }
            coVerify(exactly = 0) { draftRepository.delete(any(), any()) }
            assertEquals("copy", vm.uiState.value.threadState.draftId)
        }

    @Test
    fun `openDrafts lists drafts and selectDraft restores state`() =
        runTest {
            val summary =
                DraftSummary(
                    id = "srv-1",
                    createdAt = "2026-12-09T00:00:00Z",
                    updatedAt = "2026-12-09T00:00:00Z",
                    draft = AppBskyDraftDefsDraft(posts = listOf(AppBskyDraftDefsDraftPost(text = "Saved post"))),
                    postCount = 1,
                    mediaCount = 0,
                    hasMissingMedia = false,
                    isOriginatingDevice = true,
                    previewText = "Saved post",
                    localRefs = emptySet(),
                )
            coEvery { draftRepository.list(any()) } returns Result.success(DraftRepository.DraftPage(listOf(summary), null))
            coEvery { draftRepository.loadDraftState(summary) } returns
                ComposerThreadState(
                    posts = listOf(ComposerPostDraft(id = "restored-1", text = "Saved post")),
                    draftId = "srv-1",
                    isDirty = false,
                )

            val vm = createViewModel()
            advanceUntilIdle()

            vm.openDrafts()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.showDraftsSheet)
            assertEquals(1, vm.uiState.value.draftsPanelState.drafts.size)

            vm.selectDraft(summary)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.showDraftsSheet)
            assertEquals("Saved post", vm.uiState.value.activePost.text)
            assertEquals("srv-1", vm.uiState.value.threadState.draftId)
        }

    @Test
    fun `gif picker loads featured gifs, searches, and attaches selected gif`() =
        runTest {
            val featuredGif =
                ComposerGif(
                    url = "https://media.tenor.com/cat.gif",
                    width = 200,
                    height = 150,
                    title = "Cat",
                    previewUrl = "https://media.tenor.com/cat_preview.gif",
                )
            val searchGif =
                ComposerGif(
                    url = "https://media.tenor.com/dog.gif",
                    width = 220,
                    height = 180,
                    title = "Dog",
                    previewUrl = "https://media.tenor.com/dog_preview.gif",
                )
            coEvery { gifRepository.featured(null) } returns Result.success(GifRepository.GifPage(listOf(featuredGif), null))
            coEvery { gifRepository.search("dog", null) } returns Result.success(GifRepository.GifPage(listOf(searchGif), null))

            val vm = createViewModel()
            advanceUntilIdle()

            vm.openGifPicker()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showGifPicker)
            assertEquals(listOf(featuredGif), vm.uiState.value.gifPanelState.gifs)

            vm.onGifQueryChanged("dog")
            advanceTimeBy(PostComposerViewModel.GIF_SEARCH_DEBOUNCE_MS + 100)
            advanceUntilIdle()
            assertEquals(listOf(searchGif), vm.uiState.value.gifPanelState.gifs)

            vm.selectGif(searchGif)
            assertFalse(vm.uiState.value.showGifPicker)
            assertEquals(searchGif, vm.uiState.value.activePost.gif)
        }

    @Test
    fun `acceptMention replaces token and places cursor immediately after handle and space`() =
        runTest {
            val alice =
                TypeaheadProfile(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                )
            coEvery { searchRepository.searchActorsTypeahead("ali", 6) } returns Result.success(listOf(alice))

            val vm = createViewModel()
            advanceUntilIdle()

            val postId = vm.uiState.value.activePost.id
            // Typing "@ali" in the middle of a sentence: "Hi @ali world" with cursor right after "@ali" (index 7)
            vm.onTextChanged(postId, "Hi @ali world", 7)
            advanceTimeBy(300)
            advanceUntilIdle()

            assertEquals(listOf(alice), vm.uiState.value.mentionSuggestions)

            vm.acceptMention("alice.bsky.social")
            val state = vm.uiState.value
            assertEquals("Hi @alice.bsky.social  world", state.activePost.text)
            assertTrue(state.mentionSuggestions.isEmpty())
            assertNotNull(state.pendingCursorSelection)
            // "Hi " (3) + "@alice.bsky.social " (19) = 22
            assertEquals(22, state.pendingCursorSelection!!.cursorPosition)
            assertEquals(postId, state.pendingCursorSelection!!.postId)
        }

    @Test
    fun `quote mode attaches quotePreview not linkUrl and publishes DraftPost quoteTo`() =
        runTest {
            val targetUri = "at://did:plc:quoted/app.bsky.feed.post/3quote1"
            val targetCid = "bafyQuotedCid"
            val targetPost =
                AppBskyFeedDefsPostView(
                    uri = ATProtocolURI(targetUri),
                    cid = CID(targetCid),
                    author =
                        AppBskyActorDefsProfileViewBasic(
                            did = DID.parse("did:plc:quoted"),
                            handle = Handle("quoted.bsky.social"),
                            displayName = "Quoted Author",
                        ),
                    record = buildJsonObject { put("text", "Original quoted text") },
                    indexedAt = ATProtocolDate("2026-12-09T00:00:00Z"),
                )
            coEvery {
                atProtoClient.app.bsky.feed
                    .getPosts(any())
            } returns
                ATProtoResponse(
                    responseCode = 200,
                    data = AppBskyFeedGetPostsOutput(posts = listOf(targetPost)),
                )

            val requestSlot = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(requestSlot)) } returns
                Result.success(
                    listOf("at://did:plc:me/app.bsky.feed.post/new1"),
                )

            val vm = createViewModel(SavedStateHandle(mapOf("quoteUri" to targetUri)))
            advanceUntilIdle()

            val active = vm.uiState.value.activePost
            assertEquals(targetUri, active.quoteUri)
            assertNull(active.linkUrl)
            assertEquals("quoted.bsky.social", active.quotePreview?.authorHandle)
            assertEquals("Original quoted text", active.quotePreview?.text)

            vm.onTextChanged(active.id, "Great point!", 12)
            vm.publish()
            advanceUntilIdle()

            val published = requestSlot.captured.posts.first()
            assertNotNull(published.quoteTo)
            assertEquals(targetUri, published.quoteTo!!.uri)
            assertEquals(targetCid, published.quoteTo!!.cid)
        }

    @Test
    fun `quotePreview survives SavedStateHandle process death restoration`() =
        runTest {
            val preview =
                ComposerQuotePreview(
                    uri = "at://did:plc:quoted/app.bsky.feed.post/3quote2",
                    cid = "bafyCid2",
                    authorHandle = "quoted.bsky.social",
                    authorDisplayName = "Quoted",
                    text = "Survives death",
                )
            val threadState =
                ComposerThreadState(
                    posts =
                        listOf(
                            ComposerPostDraft(
                                id = "p1",
                                text = "My commentary",
                                quoteUri = preview.uri,
                                quotePreview = preview,
                            ),
                        ),
                    draftId = "draft-7",
                )
            val savedHandle =
                SavedStateHandle(
                    mapOf(
                        "quoteUri" to preview.uri,
                        "composerState" to json.encodeToString(threadState),
                    ),
                )

            val vm = createViewModel(savedHandle)
            advanceUntilIdle()

            val restored = vm.uiState.value.activePost
            assertEquals(preview, restored.quotePreview)
            assertEquals("draft-7", vm.uiState.value.threadState.draftId)
        }

    private fun deletionSummary() =
        DraftSummary(
            id = "srv-1",
            createdAt = "2026-12-09T00:00:00Z",
            updatedAt = "2026-12-09T00:00:00Z",
            draft = AppBskyDraftDefsDraft(posts = listOf(AppBskyDraftDefsDraftPost(text = "Saved"))),
            postCount = 1,
            mediaCount = 3,
            hasMissingMedia = false,
            isOriginatingDevice = true,
            previewText = "Saved",
            localRefs = setOf("image:live", "video:live", "video:live:caption:en", "image:unused"),
        )

    @Test
    fun failedDeleteKeepsTheDraftInThePanelAndAllowsRetry() =
        runTest {
            val summary = deletionSummary()
            coEvery { draftRepository.list(any()) } returns Result.success(DraftRepository.DraftPage(listOf(summary), null))
            coEvery { draftRepository.delete(summary.id, summary.localRefs) } returns
                Result.failure<Unit>(Exception("Delete failed")) andThen Result.success(Unit)
            val vm = createViewModel()
            val events = mutableListOf<ComposerEvent>()
            val collectJob = launch { vm.events.collect { events.add(it) } }
            vm.openDrafts()
            advanceUntilIdle()
            vm.deleteDraft(summary)
            advanceUntilIdle()
            assertEquals(listOf(summary), vm.uiState.value.draftsPanelState.drafts)
            assertNull(vm.uiState.value.draftsPanelState.deletingDraftId)
            assertTrue(events.contains(ComposerEvent.ShowToast("We couldn't delete that draft right now. Please try again.")))
            vm.deleteDraft(summary)
            advanceUntilIdle()
            assertEquals(emptyList<DraftSummary>(), vm.uiState.value.draftsPanelState.drafts)
            collectJob.cancel()
        }

    @Test
    fun deletingActiveDraftKeepsLiveMediaAndDetachesSavedState() =
        runTest {
            val summary = deletionSummary().run { copy(localRefs = localRefs + "image:shared") }
            val handle = SavedStateHandle()
            val vm = createViewModel(handle)
            val sibling = summary.copy(id = "srv-2", localRefs = setOf("image:shared"))
            coEvery { draftRepository.list(any()) } returns Result.success(DraftRepository.DraftPage(listOf(summary, sibling), null))
            vm.openDrafts()
            advanceUntilIdle()
            val image = ComposerImageRef("img", "file:///image", localRefPath = "image:live")
            val video = ComposerVideoState.Done("file:///video", "job", "blob", captions = listOf(VideoCaption("en", "file:///vtt")))
            val thread =
                ComposerThreadState(
                    draftId = summary.id,
                    posts =
                        listOf(
                            ComposerPostDraft(id = "p1", images = listOf(image)),
                            ComposerPostDraft(id = "p2", video = video, videoLocalRefPath = "video:live"),
                        ),
                )
            vm.dispatch(ComposerAction.RestoreFromDraft(thread))
            coEvery { draftRepository.delete(any(), any()) } returns Result.success(Unit)
            vm.deleteDraft(summary)
            advanceUntilIdle()
            coVerify { draftRepository.delete(summary.id, setOf("image:unused")) }
            assertNull(vm.uiState.value.threadState.draftId)
            assertTrue(vm.uiState.value.threadState.isDirty)
            assertEquals(DraftSaveStatus.Idle, vm.uiState.value.draftSaveStatus)
            val restored = createViewModel(handle)
            advanceUntilIdle()
            assertNull(restored.uiState.value.threadState.draftId)
            assertEquals(thread.posts, restored.uiState.value.threadState.posts)
        }

    @Test
    fun deletingActiveDraftWaitsForAutosaveAndDoesNotRecreateIt() =
        runTest {
            val vm = createViewModel()
            val summary = deletionSummary()
            val save = CompletableDeferred<Result<String>>()
            val deletion = CompletableDeferred<Result<Unit>>()
            coEvery { draftRepository.save(any(), summary.id) } coAnswers { save.await() }
            coEvery { draftRepository.delete(any(), any()) } coAnswers { deletion.await() }
            vm.dispatch(ComposerAction.RestoreFromDraft(ComposerThreadState(draftId = summary.id)))
            val id = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(id, "Edited"))
            advanceUntilIdle()
            coVerify(exactly = 1) { draftRepository.save(any(), summary.id) }
            vm.dispatch(ComposerAction.UpdateText(id, "Latest"))
            vm.deleteDraft(summary)
            advanceUntilIdle()
            coVerify(exactly = 0) { draftRepository.delete(any(), any()) }
            save.complete(Result.success(summary.id))
            advanceUntilIdle()
            coVerify(exactly = 1) { draftRepository.delete(summary.id, summary.localRefs) }
            vm.dispatch(ComposerAction.UpdateText(id, "More edits"))
            advanceUntilIdle()
            deletion.complete(Result.success(Unit))
            advanceUntilIdle()
            coVerify(exactly = 1) { draftRepository.save(any(), any()) }
            assertNull(vm.uiState.value.threadState.draftId)
            assertEquals("More edits", vm.uiState.value.activePost.text)
            coEvery { draftRepository.save(any(), null) } returns Result.success("fresh-id")
            vm.saveDraft(closeOnSuccess = false)
            advanceUntilIdle()
            assertEquals("fresh-id", vm.uiState.value.threadState.draftId)
        }
}

package blue.catbird.feature.composer

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.outbox.PostOutboxPayload
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.navigation.Routes
import blue.catbird.network.NetworkMonitor
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowingRule
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.ThreadPublishRequest
import blue.catbird.services.posting.VideoUploadManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerDefaultsAndOutboxEditTest {
    private class FakeNetworkMonitor(
        initialOnline: Boolean = true,
    ) : NetworkMonitor {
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
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val outboxManager = mockk<OutboxManager>(relaxed = true)
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val videoUploadManager = mockk<VideoUploadManager>(relaxed = true)
    private val preferencesFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
    private val languageHistoryFlow = MutableStateFlow(listOf("en"))
    private lateinit var networkMonitor: FakeNetworkMonitor
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { mockk<Uri>(relaxed = true) }

        networkMonitor = FakeNetworkMonitor(initialOnline = true)
        every { preferencesRepository.preferences } returns preferencesFlow
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.postLanguageHistory } answers { languageHistoryFlow.value }
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observePostLanguageHistory() } returns languageHistoryFlow
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.requireAltText } returns false
        every { videoUploadManager.processAndUploadVideo(any(), any()) } returns emptyFlow()
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
        Dispatchers.resetMain()
    }

    private fun createViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()): PostComposerViewModel =
        PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = draftRepository,
            settingsRepository = settingsRepository,
            preferencesRepository = preferencesRepository,
            languageSuggester = mockk(relaxed = true),
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = videoUploadManager,
            outboxManager = outboxManager,
            networkMonitor = networkMonitor,
        )

    @Test
    fun `interaction defaults dirty state tracks baseline and persists via PreferencesRepository`() =
        runTest {
            coEvery { preferencesRepository.setPostInteractionSettings(any(), any()) } returns Result.success(Unit)

            val vm = createViewModel()
            advanceUntilIdle()

            // Initial state matches baseline -> not dirty
            assertFalse(vm.uiState.value.isInteractionSettingsDirty)

            // User changes reply and quote rules -> dirty
            vm.dispatch(ComposerAction.SetThreadgate(listOf(ThreadgateSetting.Following)))
            vm.dispatch(ComposerAction.SetQuotesDisabled(true))
            assertTrue(vm.uiState.value.isInteractionSettingsDirty)

            // Saving with persistAsDefault = false does not call repository
            vm.saveInteractionSettings(persistAsDefault = false)
            advanceUntilIdle()
            coVerify(exactly = 0) { preferencesRepository.setPostInteractionSettings(any(), any()) }

            // Saving with persistAsDefault = true persists expected union rules and updates baseline
            vm.saveInteractionSettings(persistAsDefault = true)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setPostInteractionSettings(
                    match { rules ->
                        rules?.size == 1 &&
                            rules.single() is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowingRule
                    },
                    match { rules ->
                        rules?.size == 1 &&
                            rules.single() is AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion.DisableRule
                    },
                )
            }
            assertFalse(vm.uiState.value.isInteractionSettingsDirty)

            // Reopening composer with updated preferences applies saved defaults
            preferencesFlow.value =
                PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                    postInteractionSettings =
                        AppBskyActorDefsPostInteractionSettingsPref(
                            threadgateAllowRules =
                                listOf(
                                    AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowingRule(
                                        AppBskyFeedThreadgateFollowingRule(),
                                    ),
                                ),
                            postgateEmbeddingRules =
                                listOf(
                                    AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion.DisableRule(
                                        AppBskyFeedPostgateDisableRule(),
                                    ),
                                ),
                        ),
                )
            val reopened = createViewModel()
            advanceUntilIdle()
            assertEquals(listOf(ThreadgateSetting.Following), reopened.uiState.value.threadState.threadgate)
            assertTrue(reopened.uiState.value.threadState.quotesDisabled)
            assertFalse(reopened.uiState.value.isInteractionSettingsDirty)
        }

    @Test
    fun `late preferences emission does not overwrite unsaved user interaction edits`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()

            vm.dispatch(ComposerAction.SetThreadgate(listOf(ThreadgateSetting.Nobody)))
            vm.dispatch(ComposerAction.SetQuotesDisabled(true))

            // Remote preference update arrives later
            preferencesFlow.value =
                PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                    postInteractionSettings =
                        AppBskyActorDefsPostInteractionSettingsPref(
                            threadgateAllowRules =
                                listOf(
                                    AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowingRule(
                                        AppBskyFeedThreadgateFollowingRule(),
                                    ),
                                ),
                            postgateEmbeddingRules = emptyList(),
                        ),
                )
            advanceUntilIdle()

            // User's edits remain intact while baseline reflects new saved preferences
            assertEquals(listOf(ThreadgateSetting.Nobody), vm.uiState.value.threadState.threadgate)
            assertTrue(vm.uiState.value.threadState.quotesDisabled)
            assertEquals(listOf(ThreadgateSetting.Following), vm.uiState.value.savedDefaultThreadgate)
            assertFalse(vm.uiState.value.savedDefaultQuotesDisabled)
            assertTrue(vm.uiState.value.isInteractionSettingsDirty)
        }

    @Test
    fun `postLanguageHistory updates reactively and publish preserves default postLanguage when useForNewPosts is false`() =
        runTest {
            coEvery { postingService.publishThread(any()) } returns
                Result.success(listOf("at://did:plc:me/app.bsky.feed.post/1"))

            val vm = createViewModel()
            advanceUntilIdle()

            assertEquals(listOf("en"), vm.uiState.value.postLanguageHistory)

            languageHistoryFlow.value = listOf("ja", "en")
            advanceUntilIdle()
            assertEquals(listOf("ja", "en"), vm.uiState.value.postLanguageHistory)

            vm.applyLanguages(listOf("fr", "es"), useForNewPosts = false)
            vm.dispatch(ComposerAction.UpdateText(vm.uiState.value.activePost.id, "Bonjour"))
            vm.publish()
            advanceUntilIdle()

            verify(exactly = 0) { settingsRepository.postLanguage = any() }
            verify(exactly = 1) { settingsRepository.savePostLanguageToHistory(listOf("fr", "es")) }
        }

    @Test
    fun `saveDraft and autosave are no-ops when replying`() =
        runTest {
            val vm = createViewModel(SavedStateHandle(mapOf("replyToUri" to "at://did:plc:parent/app.bsky.feed.post/1")))
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isReplying)
            val events = mutableListOf<ComposerEvent>()
            val job = launch { vm.events.collect { events.add(it) } }

            vm.dispatch(ComposerAction.UpdateText(vm.uiState.value.activePost.id, "Reply draft attempt"))
            advanceTimeBy(PostComposerViewModel.AUTOSAVE_DEBOUNCE_MS + 1_000L)
            advanceUntilIdle()

            vm.saveDraft(closeOnSuccess = true)
            advanceUntilIdle()

            coVerify(exactly = 0) { draftRepository.save(any(), any()) }
            assertFalse(events.contains(ComposerEvent.CloseComposer))

            job.cancel()
        }

    private fun buildOutboxPostEntity(
        id: String,
        payload: PostOutboxPayload,
    ): OutboxEntity =
        OutboxEntity(
            id = id,
            ownerDid = "did:plc:me",
            actionType = OutboxActionType.CREATE_POST,
            payloadJson = json.encodeToString(payload),
            createdAt = 100L,
            scheduledAt = 100L,
            status = OutboxStatus.FAILED_TERMINAL,
            retryCount = 5,
            errorMessage = "Validation error",
            idempotencyKey = "k-$id",
        )

    @Test
    fun `outboxId hydrates text, media, reply, quote, languages, labels and removes row on publish`() =
        runTest {
            val payload =
                PostOutboxPayload(
                    text = "Failed outbox post",
                    imageUris = listOf("file:///tmp/img1.jpg"),
                    imageAltTexts = listOf("Sunset photo"),
                    imageAspectWidths = listOf(1200),
                    imageAspectHeights = listOf(800),
                    replyParentUri = "at://did:plc:parent/app.bsky.feed.post/p1",
                    replyParentCid = "bafyParent",
                    replyRootUri = "at://did:plc:root/app.bsky.feed.post/r1",
                    replyRootCid = "bafyRoot",
                    quoteUri = "at://did:plc:quoted/app.bsky.feed.post/q1",
                    quoteCid = "bafyQuote",
                    languages = listOf("ja", "en"),
                    labels = listOf("graphic-media"),
                    replyRootResolved = true,
                )
            coEvery { outboxManager.getActionById("outbox-42") } returns buildOutboxPostEntity("outbox-42", payload)

            val requestSlot = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(requestSlot)) } returns
                Result.success(listOf("at://did:plc:me/app.bsky.feed.post/published"))

            val vm = createViewModel(SavedStateHandle(mapOf("outboxId" to "outbox-42")))
            advanceUntilIdle()

            val state = vm.uiState.value
            val post = state.activePost
            assertEquals("Failed outbox post", post.text)
            assertEquals(1, post.images.size)
            assertEquals("file:///tmp/img1.jpg", post.images.first().uri)
            assertEquals("Sunset photo", post.images.first().altText)
            assertEquals(1200, post.images.first().width)
            assertEquals(800, post.images.first().height)
            assertEquals(listOf("graphic-media"), post.labels)
            assertEquals(listOf("ja", "en"), state.threadState.languages)
            assertTrue(state.isReplying && state.hasResolvedReplyTarget)
            assertTrue(state.isQuoting && state.hasResolvedQuoteTarget)
            assertEquals("at://did:plc:quoted/app.bsky.feed.post/q1", post.quoteUri)
            assertEquals("bafyQuote", post.quotePreview?.cid)

            vm.publish()
            advanceUntilIdle()

            assertNotNull(requestSlot.captured.replyTo)
            assertEquals("at://did:plc:parent/app.bsky.feed.post/p1", requestSlot.captured.replyTo?.parentUri)
            assertEquals("at://did:plc:root/app.bsky.feed.post/r1", requestSlot.captured.replyTo?.rootUri)
            assertEquals(
                "at://did:plc:quoted/app.bsky.feed.post/q1",
                requestSlot.captured.posts
                    .single()
                    .quoteTo
                    ?.uri,
            )
            coVerify(exactly = 1) { outboxManager.removeAction("outbox-42") }
        }

    @Test
    fun `outboxId hydrates video with alt text and leaves row intact if not published`() =
        runTest {
            val payload =
                PostOutboxPayload(
                    text = "Video post",
                    videoUri = "file:///tmp/clip.mp4",
                    videoAltText = "Ocean waves",
                )
            val entity =
                OutboxEntity(
                    id = "outbox-video",
                    ownerDid = "did:plc:me",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(payload),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.FAILED_TERMINAL,
                    retryCount = 5,
                    idempotencyKey = "k-video",
                )
            coEvery { outboxManager.getActionById("outbox-video") } returns entity

            val vm = createViewModel(SavedStateHandle(mapOf("outboxId" to "outbox-video")))
            advanceUntilIdle()

            val video = vm.uiState.value.activePost.video
            assertTrue(video is ComposerVideoState.Idle)
            assertEquals("file:///tmp/clip.mp4", video?.uri)
            assertEquals("Ocean waves", video?.altText)

            // Closing without publishing must not remove the failed outbox row
            coVerify(exactly = 0) { outboxManager.removeAction(any()) }
        }

    @Test
    fun `re-queueing an edited outbox post removes the superseded outbox row`() =
        runTest {
            networkMonitor.setOnline(false)
            val payload = PostOutboxPayload(text = "Original failed post")
            val entity =
                OutboxEntity(
                    id = "outbox-requeue",
                    ownerDid = "did:plc:me",
                    actionType = OutboxActionType.CREATE_POST,
                    payloadJson = json.encodeToString(payload),
                    createdAt = 100L,
                    scheduledAt = 100L,
                    status = OutboxStatus.FAILED_TERMINAL,
                    retryCount = 5,
                    idempotencyKey = "k-requeue",
                )
            coEvery { outboxManager.getActionById("outbox-requeue") } returns entity
            coEvery { outboxManager.enqueuePost(any(), any()) } returns "outbox-new"

            val vm = createViewModel(SavedStateHandle(mapOf("outboxId" to "outbox-requeue")))
            advanceUntilIdle()

            vm.dispatch(ComposerAction.UpdateText(vm.uiState.value.activePost.id, "Shortened post"))
            vm.queuePostOffline()
            advanceUntilIdle()

            coVerifyOrder {
                outboxManager.enqueuePost(any(), any())
                outboxManager.removeAction("outbox-requeue")
            }
        }

    @Test
    fun `outboxId belonging to another account is rejected and not hydrated`() =
        runTest {
            coEvery { sessionManager.getGatewaySession() } returns null
            coEvery { sessionManager.getSession() } returns
                mockk(relaxed = true) {
                    every { did } returns "did:plc:other"
                }
            val payload = PostOutboxPayload(text = "Private failed post from another account")
            coEvery { outboxManager.getActionById("outbox-foreign") } returns
                buildOutboxPostEntity("outbox-foreign", payload)

            val vm = createViewModel(SavedStateHandle(mapOf("outboxId" to "outbox-foreign")))
            advanceUntilIdle()

            assertEquals("", vm.uiState.value.activePost.text)
            coVerify(exactly = 0) { outboxManager.removeAction(any()) }
        }

    @Test
    fun `Routes composer encodes outboxId query parameter`() {
        assertEquals("post_composer?outboxId=outbox-123", Routes.composer(outboxId = "outbox-123"))
    }
}

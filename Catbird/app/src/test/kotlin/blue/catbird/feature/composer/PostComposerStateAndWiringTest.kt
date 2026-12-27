package blue.catbird.feature.composer

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowerRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateMentionRule
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.PublishStage
import blue.catbird.services.posting.ThreadPublishRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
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
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerStateAndWiringTest {
    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>(relaxed = true)
    private val draftRepository = mockk<DraftRepository>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private lateinit var prefsFlow: MutableStateFlow<blue.catbird.data.prefs.model.BskyPreferences>

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
        every { preferencesRepository.preferences } returns prefsFlow
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false
    }

    @After
    fun tearDown() {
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
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = context,
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )

    @Test
    fun `saveInteractionDefaults persists active rules and new session loads them`() =
        runTest {
            coEvery {
                preferencesRepository.setPostInteractionSettings(any(), any())
            } answers {
                val threadgateRules = firstArg<List<AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion>?>()
                val postgateRules = secondArg<List<AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion>?>()
                prefsFlow.value =
                    prefsFlow.value.copy(
                        postInteractionSettings =
                            AppBskyActorDefsPostInteractionSettingsPref(
                                threadgateAllowRules = threadgateRules,
                                postgateEmbeddingRules = postgateRules,
                            ),
                    )
                Result.success(Unit)
            }

            val vm = createViewModel()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isInteractionSettingsDirty)

            vm.dispatch(ComposerAction.SetThreadgate(listOf(ThreadgateSetting.Mention, ThreadgateSetting.Followers)))
            vm.dispatch(ComposerAction.SetQuotesDisabled(true))
            assertTrue(vm.uiState.value.isInteractionSettingsDirty)

            vm.saveInteractionSettings(persistAsDefault = true)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                preferencesRepository.setPostInteractionSettings(
                    match { rules ->
                        rules != null &&
                            rules.size == 2 &&
                            rules.any { it is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.MentionRule } &&
                            rules.any { it is AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowerRule }
                    },
                    match { rules ->
                        rules != null &&
                            rules.size == 1 &&
                            rules.first() is AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion.DisableRule
                    },
                )
            }
            assertFalse(vm.uiState.value.isInteractionSettingsDirty)

            // A new composer session loads the persisted defaults
            val nextSession = createViewModel()
            advanceUntilIdle()
            assertEquals(
                setOf(ThreadgateSetting.Mention, ThreadgateSetting.Followers),
                nextSession.uiState.value.threadState.threadgate
                    .toSet(),
            )
            assertTrue(nextSession.uiState.value.threadState.quotesDisabled)
            assertFalse(nextSession.uiState.value.isInteractionSettingsDirty)
        }

    @Test
    fun `saveInteractionDefaults failure emits toast while keeping current thread rules`() =
        runTest {
            coEvery { preferencesRepository.setPostInteractionSettings(any(), any()) } returns
                Result.failure(IOException("Network down"))

            val vm = createViewModel()
            advanceUntilIdle()

            val events = mutableListOf<ComposerEvent>()
            val job = launch { vm.events.collect { events.add(it) } }

            vm.dispatch(ComposerAction.SetThreadgate(listOf(ThreadgateSetting.Nobody)))
            vm.dispatch(ComposerAction.SetQuotesDisabled(true))
            vm.saveInteractionSettings(persistAsDefault = true)
            advanceUntilIdle()

            assertEquals(listOf(ThreadgateSetting.Nobody), vm.uiState.value.threadState.threadgate)
            assertTrue(vm.uiState.value.threadState.quotesDisabled)
            assertTrue(vm.uiState.value.isInteractionSettingsDirty)
            assertTrue(events.any { it is ComposerEvent.ShowToast })
            job.cancel()
        }

    @Test
    fun `background preference emissions do not overwrite manual interaction changes`() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()

            // User manually chooses Nobody + quotes disabled for this post
            vm.dispatch(ComposerAction.SetThreadgate(listOf(ThreadgateSetting.Nobody)))
            vm.dispatch(ComposerAction.SetQuotesDisabled(true))

            // Background preferences sync arrives with different defaults
            prefsFlow.value =
                prefsFlow.value.copy(
                    postInteractionSettings =
                        AppBskyActorDefsPostInteractionSettingsPref(
                            threadgateAllowRules =
                                listOf(
                                    AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.MentionRule(
                                        AppBskyFeedThreadgateMentionRule(),
                                    ),
                                    AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowerRule(
                                        AppBskyFeedThreadgateFollowerRule(),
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
            advanceUntilIdle()

            // Manual per-post settings remain untouched
            assertEquals(listOf(ThreadgateSetting.Nobody), vm.uiState.value.threadState.threadgate)
            assertTrue(vm.uiState.value.threadState.quotesDisabled)
            // Loaded defaults are still refreshed for dirty comparison
            assertEquals(
                setOf(ThreadgateSetting.Mention, ThreadgateSetting.Followers),
                vm.uiState.value.savedDefaultThreadgate
                    .toSet(),
            )
            assertTrue(vm.uiState.value.isInteractionSettingsDirty)
        }

    @Test
    fun `publish failure resets publishStage to null`() =
        runTest {
            coEvery { postingService.publishThread(any()) } coAnswers {
                val request = firstArg<ThreadPublishRequest>()
                request.onStage?.invoke(PublishStage.UPLOADING_IMAGES)
                Result.failure(IOException("Upload failed"))
            }

            val vm = createViewModel()
            advanceUntilIdle()
            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Hello world"))

            vm.publish()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isPosting)
            assertNull(vm.uiState.value.publishStage)
            assertEquals("Post", composerPostButtonLabel(vm.uiState.value))
        }

    @Test
    fun `publish exception resets publishStage to null`() =
        runTest {
            coEvery { postingService.publishThread(any()) } coAnswers {
                val request = firstArg<ThreadPublishRequest>()
                request.onStage?.invoke(PublishStage.POSTING)
                throw IllegalStateException("Unexpected server error")
            }

            val vm = createViewModel()
            advanceUntilIdle()
            val postId = vm.uiState.value.activePost.id
            vm.dispatch(ComposerAction.UpdateText(postId, "Hello world"))

            vm.publish()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isPosting)
            assertNull(vm.uiState.value.publishStage)
            assertEquals("Post", composerPostButtonLabel(vm.uiState.value))
        }

    @Test
    fun `onImageCropped on inactive post updates target post and marks thread dirty`() =
        runTest {
            val cacheDir = File(System.getProperty("java.io.tmpdir"), "composer-crop-test-${System.nanoTime()}").apply { mkdirs() }
            val processedFile = File(cacheDir, "processed.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val inputUri = mockk<Uri>(relaxed = true)
            val processedUri = mockk<Uri>(relaxed = true)
            every { processedUri.toString() } returns "file://${processedFile.absolutePath}"
            every { context.cacheDir } returns cacheDir
            every { context.contentResolver } returns mockk(relaxed = true)

            mockkStatic(Uri::class)
            mockkStatic("blue.catbird.feature.composer.ComposerImageProcessingKt")
            try {
                every { Uri.fromFile(any()) } answers {
                    val file = firstArg<File>()
                    if (file.absolutePath == processedFile.absolutePath) processedUri else inputUri
                }
                every { context.processAndSaveImage(any(), any()) } returns Triple(processedFile, 640, 480)

                val vm = createViewModel()
                advanceUntilIdle()

                val post1Id =
                    vm.uiState.value.threadState.posts[0]
                        .id
                val img1 = ComposerImageRef(id = "img-1", uri = "file:///original.jpg", width = 1000, height = 800)
                vm.dispatch(ComposerAction.AddImages(post1Id, listOf(img1)))
                vm.dispatch(ComposerAction.AddPost)
                val post2Id =
                    vm.uiState.value.threadState.posts[1]
                        .id
                vm.dispatch(ComposerAction.UpdateText(post2Id, "Active second post"))
                vm.dispatch(ComposerAction.MarkSaved("draft-1"))
                assertFalse(vm.uiState.value.threadState.isDirty)
                assertEquals(1, vm.uiState.value.threadState.activePostIndex)

                val crop = PendingCrop(CropTarget(postId = post1Id, imageId = img1.id, sourceUri = img1.uri))
                crop.destination(context).writeBytes(byteArrayOf(9, 8, 7))

                vm.onImageCropped(crop)
                advanceUntilIdle()

                val thread = vm.uiState.value.threadState
                assertTrue(thread.isDirty)
                assertEquals(1, thread.activePostIndex)
                val updatedImg = thread.posts[0].images.single()
                assertEquals("file://${processedFile.absolutePath}", updatedImg.uri)
                assertEquals(640, updatedImg.width)
                assertEquals(480, updatedImg.height)
                assertTrue(thread.posts[1].images.isEmpty())
            } finally {
                unmockkStatic("blue.catbird.feature.composer.ComposerImageProcessingKt")
                unmockkStatic(Uri::class)
                cacheDir.deleteRecursively()
            }
        }
}

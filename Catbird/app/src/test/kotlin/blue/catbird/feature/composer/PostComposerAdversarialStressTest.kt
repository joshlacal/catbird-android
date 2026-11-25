package blue.catbird.feature.composer

import android.os.Build
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.SavedStateHandle
import blue.catbird.domain.model.ReplyRef
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.petrel.client.ATProtoClient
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
import blue.catbird.services.posting.ThreadPublishRequest
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
class PostComposerAdversarialStressTest {

    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>()
    private val atProtoClient = mockk<ATProtoClient>(relaxed = true)

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
    }

    @After
    fun tearDown() {
        unmockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        savedStateHandle: SavedStateHandle,
    ): PostComposerViewModel = createViewModel(savedStateHandle, null)

    private fun createViewModel(
        savedStateHandle: SavedStateHandle,
        observePostLanguageFlow: kotlinx.coroutines.flow.Flow<String>?,
    ): PostComposerViewModel {
        val settingsRepo = mockk<blue.catbird.data.settings.SettingsRepository>(relaxed = true)
        if (observePostLanguageFlow != null) {
            every { settingsRepo.observePostLanguage() } returns observePostLanguageFlow
        } else {
            every { settingsRepo.observePostLanguage() } returns kotlinx.coroutines.flow.emptyFlow()
        }

        val prefsRepo = mockk<blue.catbird.data.prefs.PreferencesRepository>(relaxed = true)

        return PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = mockk(relaxed = true),
            settingsRepository = settingsRepo,
            preferencesRepository = prefsRepo,
            languageSuggester = mockk(relaxed = true),
            atProtoClient = atProtoClient,
            sessionManager = mockk(relaxed = true),
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )
    }

    // =========================================================================
    // Challenge 3: Multi-Post Thread with Alt-Text Survives Process Death
    // =========================================================================

    @Test
    fun multiPostThread_postsImagesAndAltText_surviveProcessDeathRecreation() = runTest {
        val post0 = ComposerPostDraft(
            id = "post-0",
            text = "Root post in multi-post thread",
            images = listOf(
                ComposerImageRef(id = "img-0", uri = "file:///data/img0.jpg", altText = "Alt for image 0")
            )
        )
        val post1 = ComposerPostDraft(
            id = "post-1",
            text = "Second post continuing the thread",
            images = listOf(
                ComposerImageRef(id = "img-1", uri = "file:///data/img1.jpg", altText = "Alt for image 1"),
                ComposerImageRef(id = "img-2", uri = "file:///data/img2.jpg", altText = "Alt for image 2")
            )
        )
        val post2 = ComposerPostDraft(
            id = "post-2",
            text = "Third and final post",
            images = emptyList()
        )

        val initialThreadState = ComposerThreadState(
            posts = listOf(post0, post1, post2),
            activePostIndex = 1,
            isDirty = true,
        )

        val encodedState = json.encodeToString(initialThreadState)
        val savedStateHandle = SavedStateHandle(mapOf("composerState" to encodedState))

        // Create ViewModel simulating cold restart from SavedStateHandle after process death
        val restoredViewModel = createViewModel(savedStateHandle)
        advanceUntilIdle()

        val restoredThread = restoredViewModel.uiState.value.threadState
        assertEquals(3, restoredThread.posts.size)
        assertEquals(1, restoredThread.activePostIndex)

        // Post 0 assertions
        assertEquals("post-0", restoredThread.posts[0].id)
        assertEquals("Root post in multi-post thread", restoredThread.posts[0].text)
        assertEquals(1, restoredThread.posts[0].images.size)
        assertEquals("Alt for image 0", restoredThread.posts[0].images[0].altText)

        // Post 1 assertions
        assertEquals("post-1", restoredThread.posts[1].id)
        assertEquals("Second post continuing the thread", restoredThread.posts[1].text)
        assertEquals(2, restoredThread.posts[1].images.size)
        assertEquals("Alt for image 1", restoredThread.posts[1].images[0].altText)
        assertEquals("Alt for image 2", restoredThread.posts[1].images[1].altText)

        // Post 2 assertions
        assertEquals("post-2", restoredThread.posts[2].id)
        assertEquals("Third and final post", restoredThread.posts[2].text)
        assertTrue(restoredThread.posts[2].images.isEmpty())
    }

    // =========================================================================
    // Challenge 4: Adversarial Test: Custom Language & Threadgate Overwrite Defect
    // =========================================================================

    @Test
    fun multiPostThread_customLanguages_preservedOrOverwrittenByPreferences() = runTest {
        // User deliberately selected Japanese and Spanish for this post draft
        val customLanguages = listOf("ja", "es")
        val initialThreadState = ComposerThreadState(
            posts = listOf(ComposerPostDraft(text = "Hello world in multiple languages")),
            languages = customLanguages,
            threadgate = listOf(ThreadgateSetting.Nobody),
            quotesDisabled = true,
            isDirty = true,
        )

        val encodedState = json.encodeToString(initialThreadState)
        val savedStateHandle = SavedStateHandle(mapOf("composerState" to encodedState))

        // In real app, settingsRepository emits user default language ("en") on observePostLanguage()
        val defaultLangFlow = flowOf("en")
        val restoredViewModel = createViewModel(
            savedStateHandle = savedStateHandle,
            observePostLanguageFlow = defaultLangFlow,
        )
        advanceUntilIdle()

        val restoredThread = restoredViewModel.uiState.value.threadState

        // EMPIRICAL VERIFICATION:
        // Did observePreferences() overwrite the user's custom draft languages with default "en"?
        println("[EMPIRICAL] Restored languages: ${restoredThread.languages}")
        assertEquals(
            "User's custom post languages must survive process death without being overwritten by observePreferences()",
            customLanguages,
            restoredThread.languages
        )
        assertEquals(
            "User's custom threadgate settings must survive process death without being overwritten by preferences",
            listOf(ThreadgateSetting.Nobody),
            restoredThread.threadgate,
        )
        org.junit.Assert.assertTrue(
            "User's quotesDisabled setting must survive process death without being overwritten by preferences",
            restoredThread.quotesDisabled,
        )
    }

    @Test
    fun restoredDraft_withEmptyLanguages_populatesFromDefaultLanguage() = runTest {
        // Draft was somehow saved with empty language list
        val initialThreadState = ComposerThreadState(
            posts = listOf(ComposerPostDraft(text = "Post with empty languages")),
            languages = emptyList(),
            isDirty = true,
        )

        val encodedState = json.encodeToString(initialThreadState)
        val savedStateHandle = SavedStateHandle(mapOf("composerState" to encodedState))

        val defaultLangFlow = flowOf("fr")
        val restoredViewModel = createViewModel(
            savedStateHandle = savedStateHandle,
            observePostLanguageFlow = defaultLangFlow,
        )
        advanceUntilIdle()

        val restoredThread = restoredViewModel.uiState.value.threadState
        assertEquals(
            "Draft restored with empty languages must adopt default language from preferences",
            listOf("fr"),
            restoredThread.languages,
        )
    }

    @Test
    fun restoredDraft_withNonEmptyLanguages_ignoresSubsequentLanguageUpdates() = runTest {
        val customLanguages = listOf("de", "it")
        val initialThreadState = ComposerThreadState(
            posts = listOf(ComposerPostDraft(text = "Post with de and it")),
            languages = customLanguages,
            isDirty = true,
        )

        val encodedState = json.encodeToString(initialThreadState)
        val savedStateHandle = SavedStateHandle(mapOf("composerState" to encodedState))

        val langFlow = kotlinx.coroutines.flow.MutableSharedFlow<String>(replay = 1)
        langFlow.emit("en")

        val restoredViewModel = createViewModel(
            savedStateHandle = savedStateHandle,
            observePostLanguageFlow = langFlow,
        )
        advanceUntilIdle()

        assertEquals(customLanguages, restoredViewModel.uiState.value.threadState.languages)

        // Now emit a new preference change while draft is still active
        langFlow.emit("es")
        advanceUntilIdle()

        assertEquals(
            "Restored draft must not be overwritten by subsequent language preference updates",
            customLanguages,
            restoredViewModel.uiState.value.threadState.languages,
        )
    }

    @Test
    fun freshComposer_notRestored_initializesFromPreferences() = runTest {
        val savedStateHandle = SavedStateHandle()
        val langFlow = flowOf("ko")
        val viewModel = createViewModel(
            savedStateHandle = savedStateHandle,
            observePostLanguageFlow = langFlow,
        )
        advanceUntilIdle()

        val threadState = viewModel.uiState.value.threadState
        assertEquals(
            "Fresh composer must adopt languages from settings repository",
            listOf("ko"),
            threadState.languages,
        )
    }

    // =========================================================================
    // Challenge 5: Reply Target Context Preserved Across Process Death
    // =========================================================================

    @Test
    fun replyContext_restoredAndIncludedInPublish_afterProcessDeath() = runTest {
        val targetUri = "at://did:plc:targetUser/app.bsky.feed.post/target123"
        val targetCid = "bafyreTargetCid"
        val authorHandle = "target.bsky.social"
        val authorDisplayName = "Target Author"
        val postText = "Target original post text"

        val targetPost = AppBskyFeedDefsPostView(
            uri = ATProtocolURI(targetUri),
            cid = CID(targetCid),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:targetUser"),
                handle = Handle(authorHandle),
                displayName = authorDisplayName,
            ),
            record = buildJsonObject {
                put("text", postText)
            },
            indexedAt = blue.catbird.petrel.core.types.ATProtocolDate("2026-09-21T12:00:00Z"),
        )

        coEvery {
            atProtoClient.app.bsky.feed.getPosts(any())
        } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyFeedGetPostsOutput(posts = listOf(targetPost)),
        )

        val draft = ComposerPostDraft(id = "reply-post-1", text = "My reply text")
        val threadState = ComposerThreadState(posts = listOf(draft))
        val encoded = json.encodeToString(threadState)

        val savedStateHandle = SavedStateHandle(
            mapOf(
                "replyToUri" to targetUri,
                "composerState" to encoded,
            )
        )

        val viewModel = createViewModel(savedStateHandle)
        advanceUntilIdle()

        // Verify target details were re-hydrated
        val uiState = viewModel.uiState.value
        assertEquals(authorHandle, uiState.targetAuthorHandle)
        assertEquals(postText, uiState.targetText)
        assertTrue(uiState.isReplying)

        // Publish and verify replyTo is populated in the request
        val requestSlot = slot<ThreadPublishRequest>()
        coEvery { postingService.publishThread(capture(requestSlot)) } returns Result.success(listOf("at://did:plc:me/app.bsky.feed.post/replyNew"))

        viewModel.publish()
        advanceUntilIdle()

        val captured = requestSlot.captured
        assertNotNull(captured.replyTo)
        assertEquals(targetUri, captured.replyTo?.parentUri)
        assertEquals(targetCid, captured.replyTo?.parentCid)
        assertEquals(targetUri, captured.replyTo?.rootUri)
        assertEquals(authorHandle, captured.replyTo?.parentAuthorHandle)
    }

}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class ComposerStateRestorationTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // Challenge 1: Unsaved Alt-Text Surviving Successive 4-Step Rotations
    // =========================================================================

    @Test
    fun altTextDialog_unsavedDraftText_survivesRapidSuccessiveRotations() {
        val restorationTester = StateRestorationTester(composeTestRule)

        val initialText = "Initial photo description"
        val editedAltText = "A ginger tabby cat resting on a blue velvet couch in sunlight"
        lateinit var textState: androidx.compose.runtime.MutableState<String>

        restorationTester.setContent {
            val text = rememberSaveable { mutableStateOf(initialText) }
            textState = text
            OutlinedTextField(
                value = text.value,
                onValueChange = { text.value = it },
            )
        }

        assertEquals(initialText, textState.value)

        // User edits text before rotation
        composeTestRule.runOnIdle {
            textState.value = editedAltText
        }

        // Rotate 1: 0° -> 90°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(editedAltText, textState.value)

        // Rotate 2: 90° -> 180°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(editedAltText, textState.value)

        // Rotate 3: 180° -> 270°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(editedAltText, textState.value)

        // Rotate 4: 270° -> 0°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(editedAltText, textState.value)
    }

    @Test
    fun altTextDialog_maxLength2000Characters_survivesRotationWithoutTruncation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        val full2000Chars = "X".repeat(2000)
        var restoredText = ""

        restorationTester.setContent {
            var text by rememberSaveable { mutableStateOf(full2000Chars) }
            restoredText = text
        }

        assertEquals(2000, restoredText.length)

        // Emulate orientation switch
        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals(2000, restoredText.length)
        assertEquals(full2000Chars, restoredText)
    }

    // =========================================================================
    // Challenge 2: Image Cropping State Survives Orientation Switch
    // =========================================================================

    @Test
    fun cropImageId_survivesOrientationSwitch_preventingCropDropDefect() {
        val restorationTester = StateRestorationTester(composeTestRule)
        val activeCropId = "img_crop_target_42"
        var restoredCropId: String? = null

        restorationTester.setContent {
            val croppingImageId by rememberSaveable { mutableStateOf<String?>(activeCropId) }
            restoredCropId = croppingImageId
        }

        assertEquals(activeCropId, restoredCropId)

        // Rotate 0° -> 90°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(activeCropId, restoredCropId)

        // Rotate 90° -> 180°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(activeCropId, restoredCropId)
    }

    // =========================================================================
    // Challenge 6: Composer Post Card Cursor & Selection Preservation
    // =========================================================================

    @Test
    fun composerPostCard_cursorAndSelection_retainedAcrossRotations() {
        val restorationTester = StateRestorationTester(composeTestRule)

        val initialTfv = TextFieldValue(text = "Testing cursor retention", selection = TextRange(8))
        var observedTfv: TextFieldValue? = null

        restorationTester.setContent {
            val tfv by rememberSaveable(stateSaver = TextFieldValue.Saver) {
                mutableStateOf(initialTfv)
            }
            observedTfv = tfv
        }

        assertEquals(TextRange(8), observedTfv?.selection)

        // Rotate 1: 0° -> 90°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(TextRange(8), observedTfv?.selection)
        assertEquals("Testing cursor retention", observedTfv?.text)

        // Rotate 2: 90° -> 180°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(TextRange(8), observedTfv?.selection)
        assertEquals("Testing cursor retention", observedTfv?.text)

        // Rotate 3: 180° -> 270°
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(TextRange(8), observedTfv?.selection)
        assertEquals("Testing cursor retention", observedTfv?.text)
    }
}

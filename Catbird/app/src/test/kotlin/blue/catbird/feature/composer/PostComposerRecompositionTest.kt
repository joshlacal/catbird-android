package blue.catbird.feature.composer

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.services.posting.PostingService
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies that typing in the active post of [PostComposerScreen] does not recompose the screen
 * root, [ComposerTopBar], or inactive thread cards while `canPost` remains unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PostComposerRecompositionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val counts = mutableMapOf<PostComposerCompositionProbe, Int>()
    private val probe: (PostComposerCompositionProbe) -> Unit = {
        counts[it] = (counts[it] ?: 0) + 1
    }

    private fun createViewModel(): PostComposerViewModel {
        val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
        every { preferencesRepository.preferences } returns
            MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)

        val settingsRepository = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false

        return PostComposerViewModel(
            savedStateHandle = SavedStateHandle(),
            postingService = mockk<PostingService>(relaxed = true),
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = mockk<DraftRepository>(relaxed = true),
            settingsRepository = settingsRepository,
            preferencesRepository = preferencesRepository,
            languageSuggester =
                LanguageSuggester(
                    object : LanguageIdentifierProvider {
                        override suspend fun identifyLanguage(text: String): Pair<String, Float>? = null
                    },
                ),
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = mockk<Context>(relaxed = true),
            ioDispatcher = Dispatchers.Unconfined,
            videoUploadManager = mockk(relaxed = true),
        )
    }

    @Test
    fun `typing 50 characters recomposes neither screen root nor top bar nor inactive thread card`() {
        val vm = createViewModel()
        // Seed post 1 with initial text so canPost is already true and remains unchanged while typing.
        val firstPostId =
            vm.uiState.value.threadState.posts
                .first()
                .id
        vm.onTextChanged(firstPostId, "Hi", 2)
        // Add a second post so an inactive thread card is rendered in the LazyColumn.
        vm.dispatch(ComposerAction.AddPost)
        vm.dispatch(ComposerAction.FocusPost(firstPostId))
        assertTrue("canPost should already be true before typing", vm.canPost.value)

        composeRule.setContent {
            CompositionLocalProvider(LocalPostComposerCompositionProbe provides probe) {
                MaterialTheme {
                    PostComposerScreen(
                        onClose = {},
                        onPosted = {},
                        viewModel = vm,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "screen root rendered",
            (counts[PostComposerCompositionProbe.SCREEN_ROOT] ?: 0) > 0,
        )
        assertTrue(
            "top bar rendered",
            (counts[PostComposerCompositionProbe.TOP_BAR] ?: 0) > 0,
        )
        assertTrue(
            "inactive thread card rendered",
            (counts[PostComposerCompositionProbe.INACTIVE_POST_CARD] ?: 0) > 0,
        )

        val before = counts.toMap()
        val typed = " the quick brown fox jumps over the lazy dog 12345"
        assertEquals(50, typed.length)

        val activeField = composeRule.onAllNodes(hasSetTextAction())[0]
        typed.forEach { ch ->
            activeField.performTextInput(ch.toString())
            composeRule.waitForIdle()
        }

        assertEquals(
            "typing recomposed the screen root, top bar, or inactive thread card",
            before,
            counts.toMap(),
        )
        assertEquals("Hi$typed", vm.uiState.value.activePost.text)
        assertEquals(("Hi$typed").length, vm.activeCharCount.value)
    }
}

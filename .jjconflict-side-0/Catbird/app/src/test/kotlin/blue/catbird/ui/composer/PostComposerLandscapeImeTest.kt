package blue.catbird.ui.composer

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.LanguageSuggester
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class PostComposerLandscapeImeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun composerFooter_portraitLayout_rendersStandardActionRowAndBanner() {
        var acceptedLanguage: String? = null
        var dismissedLanguage = false

        composeTestRule.setContent {
            ComposerFooter(
                activePost = ComposerPostDraft(text = "Bonjour le monde"),
                threadState = ComposerThreadState(),
                requireAltText = false,
                suggestedLanguage = LanguageSuggester.Suggestion("fr", 0.95f),
                onAddPost = {},
                onOpenPhotos = {},
                onOpenVideo = {},
                onOpenGif = {},
                onOpenInteractionSettings = {},
                onOpenLanguages = {},
                onOpenLabels = {},
                onAcceptLanguage = { acceptedLanguage = it },
                onDismissLanguage = { dismissedLanguage = true },
                isLandscape = false,
            )
        }

        // Banner in portrait contains "Are you writing in French?" or "Are you writing in fr?"
        composeTestRule.onNodeWithText("Yes").assertIsDisplayed().performClick()
        assertEquals("fr", acceptedLanguage)

        composeTestRule.onNodeWithContentDescription("Add image").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Add video").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Add GIF").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Languages").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Interaction settings").assertIsDisplayed()
    }

    @Test
    fun composerFooter_landscapeLayout_rendersCompactSingleRowStrip() {
        var openPhotosClicked = false
        var openVideoClicked = false
        var openGifClicked = false

        composeTestRule.setContent {
            ComposerFooter(
                activePost = ComposerPostDraft(text = ""),
                threadState = ComposerThreadState(),
                requireAltText = false,
                suggestedLanguage = null,
                onAddPost = {},
                onOpenPhotos = { openPhotosClicked = true },
                onOpenVideo = { openVideoClicked = true },
                onOpenGif = { openGifClicked = true },
                onOpenInteractionSettings = {},
                onOpenLanguages = {},
                onOpenLabels = {},
                onAcceptLanguage = {},
                onDismissLanguage = {},
                isLandscape = true,
            )
        }

        // Action buttons exist in compact strip
        composeTestRule.onNodeWithContentDescription("Add image").assertIsDisplayed().performClick()
        assertTrue(openPhotosClicked)

        composeTestRule.onNodeWithContentDescription("Add video").assertIsDisplayed().performClick()
        assertTrue(openVideoClicked)

        composeTestRule.onNodeWithContentDescription("Add GIF").assertIsDisplayed().performClick()
        assertTrue(openGifClicked)

        // Initial character count for empty post is 300
        composeTestRule.onNodeWithText("300").assertIsDisplayed()
    }

    @Test
    fun composerFooter_landscapeLanguageSuggestion_rendersCompactInlineChip() {
        var acceptedLanguage: String? = null
        var dismissedLanguage = false

        composeTestRule.setContent {
            ComposerFooter(
                activePost = ComposerPostDraft(text = "Hello world"),
                threadState = ComposerThreadState(),
                requireAltText = false,
                suggestedLanguage = LanguageSuggester.Suggestion("es", 0.95f),
                onAddPost = {},
                onOpenPhotos = {},
                onOpenVideo = {},
                onOpenGif = {},
                onOpenInteractionSettings = {},
                onOpenLanguages = {},
                onOpenLabels = {},
                onAcceptLanguage = { acceptedLanguage = it },
                onDismissLanguage = { dismissedLanguage = true },
                isLandscape = true,
            )
        }

        // Inline compact chip trailing dismiss icon
        composeTestRule.onNodeWithContentDescription("Dismiss").assertIsDisplayed().performClick()
        assertTrue(dismissedLanguage)
    }

    @Test
    fun composerFooter_characterCountAndAddPostVisibility() {
        var addPostClicked = false

        composeTestRule.setContent {
            ComposerFooter(
                activePost = ComposerPostDraft(text = "First post in thread"),
                threadState = ComposerThreadState(),
                requireAltText = false,
                suggestedLanguage = null,
                onAddPost = { addPostClicked = true },
                onOpenPhotos = {},
                onOpenVideo = {},
                onOpenGif = {},
                onOpenInteractionSettings = {},
                onOpenLanguages = {},
                onOpenLabels = {},
                onAcceptLanguage = {},
                onDismissLanguage = {},
                isLandscape = true,
            )
        }

        // Remaining count: 300 - 20 = 280
        composeTestRule.onNodeWithText("280").assertIsDisplayed()

        // "Add" post button is visible when post is not empty
        composeTestRule.onNodeWithText("Add").assertIsDisplayed().performClick()
        assertTrue(addPostClicked)
    }
}

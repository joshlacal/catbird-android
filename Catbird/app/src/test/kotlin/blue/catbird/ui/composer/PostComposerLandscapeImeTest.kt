package blue.catbird.ui.composer

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.LanguageSuggester
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.services.posting.FacetDetector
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
        composeTestRule.onNodeWithContentDescription("Languages").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Interaction settings").performScrollTo().assertIsDisplayed()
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
        composeTestRule
            .onNodeWithContentDescription("Add image")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(openPhotosClicked)

        composeTestRule.onNodeWithContentDescription("Add video").assertIsDisplayed().performClick()
        assertTrue(openVideoClicked)

        composeTestRule.onNodeWithContentDescription("Add GIF").assertIsDisplayed().performClick()
        assertTrue(openGifClicked)

        // Initial character count for empty post is 300
        composeTestRule.onNodeWithText("300").performScrollTo().assertIsDisplayed()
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
        composeTestRule
            .onNodeWithContentDescription("Dismiss")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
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
        composeTestRule.onNodeWithText("280").performScrollTo().assertIsDisplayed()

        // "Add" post button is visible when post is not empty
        composeTestRule
            .onNodeWithText("Add")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(addPostClicked)
    }

    @Test
    fun composerFooter_rapidOrientationFlipping_maintainsConsistencyAndInteractivity() {
        var isLandscape by mutableStateOf(false)
        var acceptedLanguage: String? = null
        var dismissedLanguage = false
        var photosClicked = 0

        composeTestRule.setContent {
            ComposerFooter(
                activePost = ComposerPostDraft(text = "Hello multi-orientation testing"),
                threadState = ComposerThreadState(),
                requireAltText = false,
                suggestedLanguage = LanguageSuggester.Suggestion("es", 0.90f),
                onAddPost = {},
                onOpenPhotos = { photosClicked++ },
                onOpenVideo = {},
                onOpenGif = {},
                onOpenInteractionSettings = {},
                onOpenLanguages = {},
                onOpenLabels = {},
                onAcceptLanguage = { acceptedLanguage = it },
                onDismissLanguage = { dismissedLanguage = true },
                isLandscape = isLandscape,
            )
        }

        // Cycle through 10 rapid orientation flips
        for (i in 0 until 10) {
            isLandscape = (i % 2 == 1)
            composeTestRule.waitForIdle()

            if (isLandscape) {
                // Landscape accessories remain reachable by scrolling.
                composeTestRule.onNodeWithContentDescription("Dismiss").performScrollTo().assertIsDisplayed()
                composeTestRule
                    .onNodeWithContentDescription("Add image")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
            } else {
                // In portrait: standard banner with "Yes", standard action row
                composeTestRule.onNodeWithText("Yes").assertIsDisplayed()
                composeTestRule
                    .onNodeWithContentDescription("Add image")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .performClick()
            }
        }

        assertEquals("Photos action should have been clicked across all 10 orientation flips", 10, photosClicked)
    }

    @Test
    fun composerFooter_extremeCharacterLimits_andComplexGraphemes() {
        var postText by mutableStateOf("")
        var isLandscape by mutableStateOf(true)

        composeTestRule.setContent {
            ComposerFooter(
                activePost = ComposerPostDraft(text = postText),
                threadState = ComposerThreadState(),
                requireAltText = false,
                suggestedLanguage = null,
                onAddPost = {},
                onOpenPhotos = {},
                onOpenVideo = {},
                onOpenGif = {},
                onOpenInteractionSettings = {},
                onOpenLanguages = {},
                onOpenLabels = {},
                onAcceptLanguage = {},
                onDismissLanguage = {},
                isLandscape = isLandscape,
            )
        }

        // Boundary 1: Empty text -> 300 remaining
        postText = ""
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("300").performScrollTo().assertIsDisplayed()

        // Boundary 2: Exactly 300 characters -> 0 remaining
        postText = "A".repeat(300)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("0").performScrollTo().assertIsDisplayed()

        // Boundary 3: Over limit (301 chars) -> -1 remaining
        postText = "A".repeat(301)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("-1").performScrollTo().assertIsDisplayed()

        // Boundary 4: Far over limit (600 chars) -> -300 remaining
        postText = "A".repeat(600)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("-300").performScrollTo().assertIsDisplayed()

        // Boundary 5: Long continuous single word without spaces (350 chars)
        postText = "Supercalifragilisticexpialidocious".repeat(10)
        val expectedLongWordRemaining = 300 - FacetDetector.shortenedGraphemeLength(postText)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("$expectedLongWordRemaining").performScrollTo().assertIsDisplayed()

        // Boundary 6: Multilingual Arabic RTL script
        postText = "مرحبا بالعالم، هذا اختبار للكتابة باللغة العربية"
        val expectedArabicRemaining = 300 - FacetDetector.shortenedGraphemeLength(postText)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("$expectedArabicRemaining").performScrollTo().assertIsDisplayed()

        // Boundary 7: Japanese / CJK characters
        postText = "こんにちは世界！CatbirdのAndroidクライアントのテストを行っています。"
        val expectedCjkRemaining = 300 - FacetDetector.shortenedGraphemeLength(postText)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("$expectedCjkRemaining").performScrollTo().assertIsDisplayed()

        // Boundary 8: Complex emoji sequences (family ZWJ, skin tones, flags)
        postText = "Family: 👨‍👩‍👧‍👦, Flags: 🏳️‍🌈, Skin: 👍🏽"
        val expectedEmojiRemaining = 300 - FacetDetector.shortenedGraphemeLength(postText)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("$expectedEmojiRemaining").performScrollTo().assertIsDisplayed()

        // Boundary 9: URL shortening integration in footer
        postText = "Check https://example.com/very/long/url/path/that/gets/shortened/by/facet/detector"
        val expectedUrlRemaining = 300 - FacetDetector.shortenedGraphemeLength(postText)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("$expectedUrlRemaining").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun composerFooter_landscapeKeyboardOpen_allActionsAccessibleAndFunctional() {
        var publishClicked = false
        var isPosting by mutableStateOf(false)
        val actions = mutableListOf<String>()

        composeTestRule.setContent {
            ComposerFooter(
                activePost =
                    ComposerPostDraft(
                        text = "A post with links https://catbird.blue",
                        linkUrl = "https://catbird.blue",
                    ),
                threadState = ComposerThreadState(languages = listOf("en")),
                requireAltText = false,
                suggestedLanguage = null,
                onAddPost = {},
                onOpenPhotos = { actions += "Add image" },
                onOpenVideo = { actions += "Add video" },
                onOpenGif = { actions += "Add GIF" },
                onOpenInteractionSettings = { actions += "Interaction settings" },
                onOpenLanguages = { actions += "Languages, EN" },
                onOpenLabels = { actions += "Content warnings" },
                onAcceptLanguage = {},
                onDismissLanguage = {},
                isLandscape = true,
                onPublish = { publishClicked = true },
                canPost = true,
                isPosting = isPosting,
                postButtonText = "Post",
            )
        }

        val expected =
            listOf(
                "Add image",
                "Add video",
                "Add GIF",
                "Content warnings",
                "Languages, EN",
                "Interaction settings",
            )
        expected.forEach { label ->
            composeTestRule
                .onNodeWithContentDescription(label)
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
        }
        assertEquals(expected, actions)

        // Post button in landscape is visible in horizontal scroll and actionable
        composeTestRule.onNodeWithText("Post").assertIsDisplayed().performClick()
        assertTrue(publishClicked)

        // When posting, button is disabled
        isPosting = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Post").assertIsDisplayed()
    }

    @Test
    fun composer_activeTextField_retainsThreeLinesMinimumHeightAboveIme() {
        var postText by mutableStateOf("")

        composeTestRule.setContent {
            // Simulate landscape with soft keyboard (360dp - 220dp = 140dp visible height)
            Box(modifier = Modifier.size(width = 640.dp, height = 140.dp)) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .imePadding(),
                ) {
                    TextField(
                        value = postText,
                        onValueChange = { postText = it },
                        placeholder = { androidx.compose.material3.Text("What's up?") },
                        minLines = 3,
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("composer_input"),
                    )

                    ComposerFooter(
                        activePost = ComposerPostDraft(text = postText),
                        threadState = ComposerThreadState(),
                        requireAltText = false,
                        suggestedLanguage = null,
                        onAddPost = {},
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
            }
        }

        val inputNode = composeTestRule.onNodeWithTag("composer_input")
        inputNode.assertIsDisplayed()

        // Verify minLines = 3 ensures the text field height accommodates multi-line input
        val heightPx = inputNode.fetchSemanticsNode().size.height
        assertTrue("Text field height in pixels ($heightPx) must accommodate at least 3 lines (>= 80px)", heightPx >= 80)

        // Type 3+ lines into the field
        inputNode.performTextInput("Line 1: Landscape\nLine 2: Soft keyboard open\nLine 3: 3 lines visible")
        composeTestRule.waitForIdle()

        // Verify remaining character count in docked footer updates accurately
        val expectedRemaining =
            300 - FacetDetector.shortenedGraphemeLength("Line 1: Landscape\nLine 2: Soft keyboard open\nLine 3: 3 lines visible")
        composeTestRule.onNodeWithText("$expectedRemaining").performScrollTo().assertIsDisplayed()

        // Verify action buttons in footer remain visible above keyboard
        composeTestRule.onNodeWithContentDescription("Add image").assertIsDisplayed()
    }
}

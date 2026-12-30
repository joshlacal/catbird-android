package blue.catbird.ui.components

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.services.translation.TranslationService
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class InlinePostTranslationTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `error state renders message, close, retry, and google translate fallback and invokes callbacks`() {
        var hidden = false
        var retried = false
        var openedGoogleTranslate = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                InlinePostTranslation(
                    state = TranslationService.TranslationState.Error("Language not supported for on-device translation"),
                    onHide = { hidden = true },
                    onRetry = { retried = true },
                    onOpenGoogleTranslate = { openedGoogleTranslate = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Language not supported for on-device translation").assertIsDisplayed()

        val closeButton = composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        val closeBounds = closeButton.getUnclippedBoundsInRoot()
        assertTrue("Close button width >= 48.dp", closeBounds.right - closeBounds.left >= 48.dp)
        assertTrue("Close button height >= 48.dp", closeBounds.bottom - closeBounds.top >= 48.dp)
        closeButton.performClick()
        assertTrue(hidden)

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertTrue(retried)

        composeTestRule.onNodeWithText("Try Google Translate").assertIsDisplayed().performClick()
        assertTrue(openedGoogleTranslate)
    }

    @Test
    fun `error state hides google translate button when callback is null and falls back on blank message`() {
        var hidden = false
        var retried = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                InlinePostTranslation(
                    state = TranslationService.TranslationState.Error("   "),
                    onHide = { hidden = true },
                    onRetry = { retried = true },
                    onOpenGoogleTranslate = null,
                )
            }
        }

        composeTestRule.onNodeWithText("Translation failed").assertIsDisplayed()
        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertTrue(hidden)
        assertTrue(retried)
    }

    @Test
    fun `success state renders translated text and hide action`() {
        var hidden = false
        var retried = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                InlinePostTranslation(
                    state =
                        TranslationService.TranslationState.Success(
                            translatedText = "Hello world",
                            sourceLang = "ja",
                        ),
                    onHide = { hidden = true },
                    onRetry = { retried = true },
                    onOpenGoogleTranslate = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Translated from JA").assertIsDisplayed()
        composeTestRule.onNodeWithText("Hello world").assertIsDisplayed()
        composeTestRule.onNodeWithText("Try Google Translate").assertDoesNotExist()
        composeTestRule.onNodeWithText("Hide translation").assertIsDisplayed().performClick()
        assertTrue(hidden)
        assertFalse(retried)
    }
}

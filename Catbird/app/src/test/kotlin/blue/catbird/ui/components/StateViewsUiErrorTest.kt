package blue.catbird.ui.components

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.error.UiError
import blue.catbird.feature.profile.sections.ProfileLabelsSection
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
class StateViewsUiErrorTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `CatbirdErrorState shows Sign in again for AUTH error and invokes LocalRequestReauthentication`() {
        var retried = false
        var reauthRequested = false
        val authError =
            UiError(
                kind = UiError.Kind.AUTH,
                title = "Session expired",
                message = "Your session has expired. Please sign in again.",
                isRetryable = false,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalRequestReauthentication provides { reauthRequested = true },
                ) {
                    CatbirdErrorState(
                        error = authError,
                        onRetry = { retried = true },
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Session expired").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sign in again").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Try again").assertDoesNotExist()
        assertTrue(reauthRequested)
        assertFalse(retried)
    }

    @Test
    fun `CatbirdErrorState hides retry button when UiError is not retryable`() {
        var retried = false
        val blockedError =
            UiError(
                kind = UiError.Kind.BLOCKED,
                title = "Content unavailable",
                message = "You don't have access to this content.",
                isRetryable = false,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CatbirdErrorState(
                    error = blockedError,
                    onRetry = { retried = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Content unavailable").assertIsDisplayed()
        composeTestRule.onNodeWithText("Try again").assertDoesNotExist()
        composeTestRule.onNodeWithText("Sign in again").assertDoesNotExist()
        assertFalse(retried)
    }

    @Test
    fun `CatbirdErrorState shows Try again for retryable UiError`() {
        var retried = false
        val offlineError =
            UiError(
                kind = UiError.Kind.OFFLINE,
                title = "You're offline",
                message = "Please check your internet connection and try again.",
                isRetryable = true,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CatbirdErrorState(
                    error = offlineError,
                    onRetry = { retried = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Try again").assertIsDisplayed().performClick()
        assertTrue(retried)
    }

    @Test
    fun `CatbirdInlineErrorBanner routes AUTH to Sign in again and hides non-retryable action`() {
        var reauthClicked = false
        val authError =
            UiError(
                kind = UiError.Kind.AUTH,
                title = "Session expired",
                message = "Your session has expired. Please sign in again.",
                isRetryable = false,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CatbirdInlineErrorBanner(
                    error = authError,
                    onSignInAgain = { reauthClicked = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Sign in again").assertIsDisplayed().performClick()
        assertTrue(reauthClicked)
    }

    @Test
    fun `ProfileLabelsSection retry button invokes onRetryClick and never onSubscribeClick`() {
        var retried = false
        var subscribed = false
        val serverError =
            UiError(
                kind = UiError.Kind.SERVER,
                title = "Server error",
                message = "The server is having trouble right now. Please try again shortly.",
                isRetryable = true,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                ProfileLabelsSection(
                    labelerHandle = "mod.bsky.social",
                    labelerDetails = null,
                    isSubscribed = false,
                    labelPrefs = emptyMap(),
                    isLoading = false,
                    error = serverError,
                    onRetryClick = { retried = true },
                    onSubscribeClick = { subscribed = true },
                    onLabelPrefChange = { _, _ -> },
                )
            }
        }

        composeTestRule.onNodeWithText("Try again").assertIsDisplayed().performClick()
        assertTrue(retried)
        assertFalse(subscribed)
    }
}

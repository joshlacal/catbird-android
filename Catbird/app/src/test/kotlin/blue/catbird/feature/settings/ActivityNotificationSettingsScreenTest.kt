package blue.catbird.feature.settings

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileSummary
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.LocalRequestReauthentication
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [Build.VERSION_CODES.TIRAMISU],
    application = android.app.Application::class,
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class ActivityNotificationSettingsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleProfile =
        ProfileSummary(
            did = "did:plc:1",
            handle = "alice.bsky.social",
            displayName = "Alice",
            avatarUrl = null,
            description = null,
            activitySubscription = ActivitySubscription(post = true, reply = true),
        )

    @Test
    fun `load failure renders CatbirdErrorState instead of empty state and retries on tap`() {
        val state =
            MutableStateFlow(
                ActivityNotificationSettingsUiState(
                    isLoading = false,
                    subscriptions = emptyList(),
                    loadError =
                        UiError(
                            title = "Can't connect",
                            message = "Check your internet connection and try again.",
                            isRetryable = true,
                            kind = UiError.Kind.OFFLINE,
                        ),
                ),
            )
        val viewModel = mockk<ActivityNotificationSettingsViewModel>(relaxed = true)
        every { viewModel.uiState } returns state

        composeTestRule.setContent {
            CatbirdTheme {
                ActivityNotificationSettingsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithText("Can't connect").assertIsDisplayed()
        composeTestRule.onNodeWithText("You haven't subscribed to any accounts yet", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Try again").assertIsDisplayed().performClick()
        verify(exactly = 1) { viewModel.loadInitial() }
    }

    @Test
    fun `auth error renders Sign in again wired to LocalRequestReauthentication`() {
        var reauthRequested = false
        val state =
            MutableStateFlow(
                ActivityNotificationSettingsUiState(
                    isLoading = false,
                    subscriptions = emptyList(),
                    loadError =
                        UiError(
                            title = "Sign in again",
                            message = "Your session expired. Please sign in again to continue.",
                            isRetryable = false,
                            kind = UiError.Kind.AUTH,
                        ),
                ),
            )
        val viewModel = mockk<ActivityNotificationSettingsViewModel>(relaxed = true)
        every { viewModel.uiState } returns state

        composeTestRule.setContent {
            CompositionLocalProvider(LocalRequestReauthentication provides { reauthRequested = true }) {
                CatbirdTheme {
                    ActivityNotificationSettingsScreen(onBack = {}, viewModel = viewModel)
                }
            }
        }

        composeTestRule.onNodeWithText("Try again").assertDoesNotExist()
        composeTestRule.onAllNodes(hasText("Sign in again") and hasClickAction())[0].performClick()
        assertTrue(reauthRequested)
    }

    @Test
    fun `pagination failure keeps subscribed accounts visible and retries via inline footer banner`() {
        val state =
            MutableStateFlow(
                ActivityNotificationSettingsUiState(
                    isLoading = false,
                    subscriptions = listOf(sampleProfile),
                    hasMore = true,
                    loadMoreError =
                        UiError(
                            title = "Request timed out",
                            message = "The server took too long to respond. Please try again.",
                            isRetryable = true,
                            kind = UiError.Kind.TIMEOUT,
                        ),
                ),
            )
        val viewModel = mockk<ActivityNotificationSettingsViewModel>(relaxed = true)
        every { viewModel.uiState } returns state

        composeTestRule.setContent {
            CatbirdTheme {
                ActivityNotificationSettingsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("The server took too long to respond. Please try again.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Try again").performClick()
        verify(exactly = 1) { viewModel.loadMore() }
    }
}

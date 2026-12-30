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
import blue.catbird.domain.model.ModerationProfile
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
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ModerationSettingsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleProfile =
        ModerationProfile(
            did = "did:plc:1",
            handle = "alice.bsky.social",
            displayName = "Alice",
            avatarUrl = null,
        )

    @Test
    fun `muted accounts shows error state instead of empty state and retries on tap`() {
        val state =
            MutableStateFlow(
                ModerationSettingsUiState(
                    selectedTab = ModerationTab.MUTED,
                    isMutedLoading = false,
                    mutedProfiles = emptyList(),
                    mutedLoadError =
                        UiError(
                            title = "Can't connect",
                            message = "Check your internet connection and try again.",
                            isRetryable = true,
                            kind = UiError.Kind.OFFLINE,
                        ),
                ),
            )
        val viewModel = mockk<ModerationSettingsViewModel>(relaxed = true)
        every { viewModel.uiState } returns state

        composeTestRule.setContent {
            CatbirdTheme {
                MutedAccountsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithText("Can't connect").assertIsDisplayed()
        composeTestRule.onNodeWithText("No muted accounts").assertDoesNotExist()
        composeTestRule.onNodeWithText("Try again").assertIsDisplayed().performClick()
        verify(exactly = 1) { viewModel.loadMuted(reset = true) }
    }

    @Test
    fun `blocked accounts auth error shows Sign in again wired to LocalRequestReauthentication`() {
        var reauthRequested = false
        val state =
            MutableStateFlow(
                ModerationSettingsUiState(
                    selectedTab = ModerationTab.BLOCKED,
                    isBlockedLoading = false,
                    blockedProfiles = emptyList(),
                    blockedLoadError =
                        UiError(
                            title = "Sign in again",
                            message = "Your session expired. Please sign in again to continue.",
                            isRetryable = false,
                            kind = UiError.Kind.AUTH,
                        ),
                ),
            )
        val viewModel = mockk<ModerationSettingsViewModel>(relaxed = true)
        every { viewModel.uiState } returns state

        composeTestRule.setContent {
            CompositionLocalProvider(LocalRequestReauthentication provides { reauthRequested = true }) {
                CatbirdTheme {
                    BlockedAccountsScreen(onBack = {}, viewModel = viewModel)
                }
            }
        }

        composeTestRule.onNodeWithText("No blocked accounts").assertDoesNotExist()
        composeTestRule.onNodeWithText("Try again").assertDoesNotExist()
        composeTestRule.onAllNodes(hasText("Sign in again") and hasClickAction())[0].performClick()
        assertTrue(reauthRequested)
    }

    @Test
    fun `pagination failure keeps loaded profiles visible and retries from inline footer banner`() {
        val state =
            MutableStateFlow(
                ModerationSettingsUiState(
                    selectedTab = ModerationTab.MUTED,
                    isMutedLoading = false,
                    mutedProfiles = listOf(sampleProfile),
                    mutedHasMore = true,
                    mutedLoadMoreError =
                        UiError(
                            title = "Request timed out",
                            message = "The server took too long to respond. Please try again.",
                            isRetryable = true,
                            kind = UiError.Kind.TIMEOUT,
                        ),
                ),
            )
        val viewModel = mockk<ModerationSettingsViewModel>(relaxed = true)
        every { viewModel.uiState } returns state

        composeTestRule.setContent {
            CatbirdTheme {
                MutedAccountsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("The server took too long to respond. Please try again.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Try again").performClick()
        verify(exactly = 1) { viewModel.loadMoreMuted() }
    }
}

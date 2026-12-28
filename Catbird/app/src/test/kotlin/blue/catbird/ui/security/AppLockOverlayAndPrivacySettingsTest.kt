package blue.catbird.ui.security

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.data.settings.LockScope
import blue.catbird.feature.settings.privacy.PrivacySecurityScreen
import blue.catbird.feature.settings.privacy.PrivacySecurityUiState
import blue.catbird.feature.settings.privacy.PrivacySecurityViewModel
import blue.catbird.security.BiometricStatus
import blue.catbird.theme.CatbirdTheme
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class AppLockOverlayAndPrivacySettingsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun conversationModePhone_showsChatLockedCopyBackButtonAndErrorRecovery() {
        var backClicks = 0
        var unlockClicks = 0
        var deviceSettingsClicks = 0

        composeRule.setContent {
            CatbirdTheme {
                AppLockOverlay(
                    onUnlockClick = { unlockClicks++ },
                    mode = AppLockMode.CONVERSATION,
                    onBack = { backClicks++ },
                    errorMessage = "Biometric sensor unavailable. Try again or check device security settings.",
                    showDeviceSettingsAction = true,
                    onOpenDeviceSettings = { deviceSettingsClicks++ },
                )
            }
        }

        composeRule.onNodeWithText("Chat is Locked").assertIsDisplayed()
        composeRule.onNodeWithText("Verify your identity to view this conversation.").assertIsDisplayed()
        composeRule.onNodeWithTag("app_lock_back_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("app_lock_error_card").assertIsDisplayed()
        composeRule.onNodeWithTag("app_lock_device_settings_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("app_lock_unlock_button").assertIsDisplayed().performClick()

        assertEquals(1, backClicks)
        assertEquals(1, deviceSettingsClicks)
        assertEquals(1, unlockClicks)
    }

    @Test
    fun conversationModeTablet_omitsBackButtonAndShowsChatScopedCopy() {
        composeRule.setContent {
            CatbirdTheme {
                AppLockOverlay(
                    onUnlockClick = {},
                    mode = AppLockMode.CONVERSATION,
                    onBack = null,
                )
            }
        }

        composeRule.onNodeWithText("Chat is Locked").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("app_lock_back_button").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun fullAppMode_showsCatbirdLockedCopyAndOmitsBackButton() {
        composeRule.setContent {
            CatbirdTheme {
                AppLockOverlay(
                    onUnlockClick = {},
                    mode = AppLockMode.FULL_APP,
                    onBack = {},
                    errorMessage = "Too many failed attempts. Wait a moment and try again.",
                    showDeviceSettingsAction = false,
                )
            }
        }

        composeRule.onNodeWithText("Catbird is Locked").assertIsDisplayed()
        composeRule.onNodeWithTag("app_lock_error_card").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("app_lock_back_button").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("app_lock_device_settings_button").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun privacySecurityScreen_privateChatsOnlyShowsPlainLanguageWithoutMlsJargon() {
        val state =
            MutableStateFlow(
                PrivacySecurityUiState(
                    isAppLockEnabled = true,
                    lockScope = LockScope.PRIVATE_CHATS_ONLY,
                    biometricStatus = BiometricStatus.Available,
                ),
            )
        val viewModel =
            mockk<PrivacySecurityViewModel>(relaxed = true) {
                every { uiState } returns state
                every { toastEvents } returns MutableSharedFlow()
            }

        composeRule.setContent {
            CatbirdTheme {
                PrivacySecurityScreen(
                    onBack = {},
                    onNavigateToActivityPrivacy = {},
                    viewModel = viewModel,
                )
            }
        }

        composeRule.onNodeWithText("Protects encrypted chats and direct messages").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("MLS", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Lock encrypted chats", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun privacySecurityScreen_allowsTurningOffAppLockWhenCredentialsNotEnrolled() {
        val state =
            MutableStateFlow(
                PrivacySecurityUiState(
                    isAppLockEnabled = true,
                    lockScope = LockScope.ENTIRE_APP,
                    biometricStatus = BiometricStatus.NotEnrolled,
                ),
            )
        val viewModel =
            mockk<PrivacySecurityViewModel>(relaxed = true) {
                every { uiState } returns state
                every { toastEvents } returns MutableSharedFlow()
            }

        composeRule.setContent {
            CatbirdTheme {
                PrivacySecurityScreen(
                    onBack = {},
                    onNavigateToActivityPrivacy = {},
                    viewModel = viewModel,
                )
            }
        }

        composeRule
            .onNodeWithText("App Lock")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        verify { viewModel.setAppLockEnabled(false) }
    }
}

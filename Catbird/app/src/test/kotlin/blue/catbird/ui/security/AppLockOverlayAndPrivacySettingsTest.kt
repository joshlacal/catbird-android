package blue.catbird.ui.security

import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.data.settings.LockScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.settings.privacy.PrivacySecurityScreen
import blue.catbird.feature.settings.privacy.PrivacySecurityUiState
import blue.catbird.feature.settings.privacy.PrivacySecurityViewModel
import blue.catbird.security.BiometricAuthManager
import blue.catbird.security.BiometricStatus
import blue.catbird.security.mapBiometricStatusToRecoveryError
import blue.catbird.theme.CatbirdTheme
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager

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

    @Test
    fun conversationLockOverlay_missingEnrollmentKeepsContentCoveredExplainsRecoveryAndRechecksOnResume() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val settingsRepository = SettingsRepository(context)
        settingsRepository.isAppLockEnabled = true
        settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY

        val frameworkBiometricManager =
            context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        val shadowBiometricManager = Shadow.extract<ShadowBiometricManager>(frameworkBiometricManager)
        shadowBiometricManager.setCanAuthenticate(false)

        val authManager = BiometricAuthManager(context, settingsRepository)
        val lifecycleOwner =
            object : LifecycleOwner {
                val registry = LifecycleRegistry.createUnsafe(this)
                override val lifecycle: Lifecycle get() = registry
            }
        lifecycleOwner.registry.currentState = Lifecycle.State.STARTED

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                CatbirdTheme {
                    ConversationLockOverlay(
                        conversationId = "convo_recovery_1",
                        biometricAuthManager = authManager,
                        showBackButton = true,
                        onBack = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()

        // Protected content stays covered, saved setting is preserved, recovery guidance & Device settings are shown
        assertTrue(settingsRepository.isAppLockEnabled)
        assertTrue(authManager.isConversationLocked("convo_recovery_1", isMls = true))
        composeRule.onNodeWithTag("app_lock_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("app_lock_error_card").assertIsDisplayed()
        composeRule.onNodeWithTag("app_lock_device_settings_button").assertIsDisplayed().performClick()

        val startedIntent = shadowOf(context).nextStartedActivity
        assertNotNull("Device settings action should launch enrollment/security settings", startedIntent)
        assertTrue(
            "Expected biometric enrollment or security settings action, got ${startedIntent.action}",
            startedIntent.action == Settings.ACTION_BIOMETRIC_ENROLL ||
                startedIntent.action == Settings.ACTION_SECURITY_SETTINGS,
        )

        // User enrolls credentials in Device settings and returns (ON_RESUME)
        shadowBiometricManager.setCanAuthenticate(true)
        composeRule.runOnUiThread {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        assertEquals(BiometricStatus.Available, authManager.biometricStatus.value)
        assertTrue("Saved App Lock setting must remain enabled after returning from Device settings", settingsRepository.isAppLockEnabled)
        assertTrue("Chat remains covered until authentication succeeds", authManager.isConversationLocked("convo_recovery_1", isMls = true))
        assertTrue(composeRule.onAllNodesWithTag("app_lock_error_card").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun mapBiometricStatusToRecoveryError_explainsRecoveryForMissingCredentials() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertNull(mapBiometricStatusToRecoveryError(context, BiometricStatus.Available))

        val notEnrolled = mapBiometricStatusToRecoveryError(context, BiometricStatus.NotEnrolled)
        assertNotNull(notEnrolled)
        assertEquals(context.getString(R.string.misc_app_lock_credentials_not_enrolled), notEnrolled?.message)
        assertTrue(notEnrolled?.showDeviceSettingsAction == true)

        val noHardware = mapBiometricStatusToRecoveryError(context, BiometricStatus.NoHardware)
        assertNotNull(noHardware)
        assertEquals(context.getString(R.string.misc_app_lock_credentials_no_hardware), noHardware?.message)
        assertTrue(noHardware?.showDeviceSettingsAction == true)
    }
}

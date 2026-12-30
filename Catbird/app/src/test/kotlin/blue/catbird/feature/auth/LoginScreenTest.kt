package blue.catbird.feature.auth

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import blue.catbird.data.auth.AuthRepository
import blue.catbird.mls.InitiatorQrState
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.LocalAccessibilityPreferences
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LoginScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `incomplete wipe notice renders on sign-in screen and dismiss invokes callback`() {
        var dismissed = 0
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState = LoginUiState(localWipeIncomplete = true),
                    onSubmit = {},
                    onDismissLocalWipeNotice = { dismissed++ },
                )
            }
        }

        composeTestRule
            .onNodeWithText(AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription("Dismiss")
            .assertIsDisplayed()
            .performClick()

        assertEquals(1, dismissed)
    }

    @Test
    fun `incomplete wipe notice is hidden when localWipeIncomplete is false`() {
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState = LoginUiState(localWipeIncomplete = false),
                    onSubmit = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText(AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE)
            .assertDoesNotExist()
    }

    @Test
    fun `create account mode renders featured providers and disables continue for invalid custom PDS`() {
        var cancelled = 0
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState =
                        LoginUiState(
                            isAddingAccount = true,
                            mode = LoginMode.CREATE_ACCOUNT,
                            selectedProvider = AccountProvider.Custom,
                            customPdsUrl = "http://invalid.example",
                            customPdsError = "Enter a valid HTTPS server address.",
                        ),
                    onSubmit = {},
                    onCancel = { cancelled++ },
                )
            }
        }

        composeTestRule.onNodeWithText("Add account").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bluesky").assertExists()
        composeTestRule.onNodeWithText("Blacksky").assertExists()
        composeTestRule.onNodeWithText("Eurosky").assertExists()
        composeTestRule.onNodeWithText("Another provider").assertExists()
        composeTestRule.onNodeWithText("Continue").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelled)
    }

    @Test
    fun `compact landscape keeps Create account reachable and clickable`() {
        var mode by mutableStateOf(LoginMode.SIGN_IN)
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                Box(Modifier.size(width = 640.dp, height = 340.dp)) {
                    LoginContent(
                        uiState = LoginUiState(mode = mode),
                        onSubmit = {},
                        onModeChange = { mode = it },
                    )
                }
            }
        }

        composeTestRule
            .onNodeWithTag("login_create_account_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeTestRule.waitForIdle()
        assertEquals(LoginMode.CREATE_ACCOUNT, mode)
    }

    @Test
    fun `reduce motion snaps mode switch between Sign in and Create account immediately`() {
        var mode by mutableStateOf(LoginMode.SIGN_IN)
        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
                ) {
                    LoginContent(
                        uiState = LoginUiState(mode = mode),
                        onSubmit = {},
                        onModeChange = { mode = it },
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Sign in with Bluesky").assertIsDisplayed()
        composeTestRule.runOnIdle { mode = LoginMode.CREATE_ACCOUNT }
        composeTestRule.onNodeWithText("Choose your account provider").assertExists()
        composeTestRule.onNodeWithText("Sign in with Bluesky").assertDoesNotExist()
    }

    @Test
    fun `qr login dialog scrolls cleanly at 2x font scale and transitions across all states`() {
        var qrState by mutableStateOf<InitiatorQrState>(InitiatorQrState.CreatingChannel)
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                    CompositionLocalProvider(
                        LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
                    ) {
                        Box(Modifier.size(width = 640.dp, height = 340.dp)) {
                            LoginContent(
                                uiState =
                                    LoginUiState(
                                        showQrLoginDialog = true,
                                        qrLoginState = qrState,
                                    ),
                                onSubmit = {},
                            )
                        }
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("login_qr_dialog").assertIsDisplayed()
        composeTestRule
            .onNodeWithTag("login_qr_scroll_container")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy))
        composeTestRule.onNodeWithTag("login_qr_progress").assertExists()

        composeTestRule.runOnIdle {
            qrState =
                InitiatorQrState.ShowingQr(
                    qrJson = """{"v":1,"r":"https://chat.catbird.blue/r/1","k":"abc"}""",
                    channelUrl = "https://chat.catbird.blue/r/1",
                    expiresInSeconds = 300,
                )
        }
        composeTestRule.onNodeWithTag("login_qr_quiet_zone").assertExists()
        composeTestRule.onNodeWithTag("login_qr_image").assertExists()

        composeTestRule.runOnIdle {
            qrState =
                InitiatorQrState.ShowingCheckCode(
                    checkCode = "84",
                    channelUrl = "https://chat.catbird.blue/r/1",
                )
        }
        composeTestRule.onNodeWithTag("login_qr_check_code").assertExists()
        composeTestRule.onNodeWithText("84").assertExists()

        composeTestRule.runOnIdle { qrState = InitiatorQrState.CompletingHandoff }
        composeTestRule.onNodeWithTag("login_qr_progress").assertExists()

        composeTestRule.runOnIdle { qrState = InitiatorQrState.Failed("Channel expired") }
        composeTestRule.onNodeWithText("Channel expired").assertExists()
    }
}

package blue.catbird.ui.components

import android.app.Application
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.data.auth.SessionExpiryEvent
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
class SessionExpiredModalSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `error container renders plain-language message with polite live region`() {
        val message = "Sign-in didn't finish. Your browser session was interrupted or couldn't be verified. Try signing in again."

        composeTestRule.setContent {
            CatbirdTheme {
                SessionExpiredSheetContent(
                    onSignInAgain = {},
                    onSwitchAccount = {},
                    isSubmitting = false,
                    errorMessage = message,
                )
            }
        }

        composeTestRule
            .onNodeWithTag("session_expired_error_container")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeTestRule
            .onNodeWithText(message)
            .assertIsDisplayed()
    }

    @Test
    fun `coordinator completion state disables actions and shows progress indicator`() {
        var sessionExpired by mutableStateOf<SessionExpiryEvent?>(
            SessionExpiryEvent(
                did = "did:plc:alice",
                timestampMs = 1L,
                isCompletingReauth = true,
                reauthErrorMessage = null,
            ),
        )
        var signInAttempts = 0

        composeTestRule.setContent {
            CatbirdTheme {
                SessionExpiryOverlayHost(
                    sessionExpired = sessionExpired,
                    showAccountSwitcher = false,
                    onShowAccountSwitcherChange = {},
                    onBeginReauth = { signInAttempts++ },
                    onClearCoordinatorError = {},
                    onDismissSessionExpired = {},
                    onNavigateToAddAccount = {},
                    accountSwitcherContent = { _, _, _ -> },
                )
            }
        }

        composeTestRule.onNodeWithTag("session_expired_progress_indicator").assertIsDisplayed()
        composeTestRule.onNodeWithTag("session_expired_sign_in_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("session_expired_switch_account_button").assertIsNotEnabled()

        // When completion fails, progress clears and error message appears with actions re-enabled
        sessionExpired =
            sessionExpired?.copy(
                isCompletingReauth = false,
                reauthErrorMessage = "Sign-in was canceled. Try signing in again.",
            )

        composeTestRule.onNodeWithText("Sign-in was canceled. Try signing in again.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("session_expired_sign_in_button").assertIsEnabled()
        composeTestRule.onNodeWithTag("session_expired_switch_account_button").assertIsEnabled()
        assertEquals(0, signInAttempts)
    }

    @Test
    fun `tapping sign in again clears coordinator error and ignores duplicate taps while launching`() {
        val launchGate = CompletableDeferred<Unit>()
        var sessionExpired by mutableStateOf<SessionExpiryEvent?>(
            SessionExpiryEvent(
                did = "did:plc:alice",
                timestampMs = 2L,
                reauthErrorMessage = "Sign-in was canceled. Try signing in again.",
            ),
        )
        var clearErrorCalls = 0
        var launchCalls = 0

        composeTestRule.setContent {
            CatbirdTheme {
                SessionExpiryOverlayHost(
                    sessionExpired = sessionExpired,
                    showAccountSwitcher = false,
                    onShowAccountSwitcherChange = {},
                    onBeginReauth = {
                        launchCalls++
                        launchGate.await()
                    },
                    onClearCoordinatorError = {
                        clearErrorCalls++
                        sessionExpired = sessionExpired?.copy(reauthErrorMessage = null)
                    },
                    onDismissSessionExpired = {},
                    onNavigateToAddAccount = {},
                    accountSwitcherContent = { _, _, _ -> },
                )
            }
        }

        composeTestRule.onNodeWithText("Sign-in was canceled. Try signing in again.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("session_expired_sign_in_button").performClick()

        assertEquals(1, clearErrorCalls)
        assertEquals(1, launchCalls)
        composeTestRule.onNodeWithTag("session_expired_sign_in_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("session_expired_switch_account_button").assertIsNotEnabled()

        launchGate.complete(Unit)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("session_expired_sign_in_button").assertIsEnabled()
    }

    @Test
    fun `switch account opens account switcher and clears prompt on successful switch`() {
        var sessionExpired by mutableStateOf<SessionExpiryEvent?>(
            SessionExpiryEvent(did = "did:plc:alice", timestampMs = 3L),
        )
        var showAccountSwitcher by mutableStateOf(false)
        var addAccountNavigations = 0

        composeTestRule.setContent {
            CatbirdTheme {
                SessionExpiryOverlayHost(
                    sessionExpired = sessionExpired,
                    showAccountSwitcher = showAccountSwitcher,
                    onShowAccountSwitcherChange = { showAccountSwitcher = it },
                    onBeginReauth = {},
                    onClearCoordinatorError = {},
                    onDismissSessionExpired = { sessionExpired = null },
                    onNavigateToAddAccount = { addAccountNavigations++ },
                    accountSwitcherContent = { onDismiss, onAccountSwitched, onAddAccount ->
                        Column {
                            Button(
                                onClick = onAccountSwitched,
                                modifier = Modifier.testTag("fake_switcher_select_bob"),
                            ) {
                                Text("Switch to Bob")
                            }
                            Button(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("fake_switcher_dismiss"),
                            ) {
                                Text("Close switcher")
                            }
                            Button(
                                onClick = onAddAccount,
                                modifier = Modifier.testTag("fake_switcher_add_account"),
                            ) {
                                Text("Add another account")
                            }
                        }
                    },
                )
            }
        }

        // Tapping Switch account opens AccountSwitcherSheet without navigating to ADD_ACCOUNT
        composeTestRule.onNodeWithTag("session_expired_switch_account_button").performClick()
        assertTrue(showAccountSwitcher)
        assertEquals(0, addAccountNavigations)
        composeTestRule.onNodeWithTag("fake_switcher_select_bob").assertIsDisplayed()

        // Dismissing switcher without switching returns cleanly to SessionExpiredModalSheet
        composeTestRule.onNodeWithTag("fake_switcher_dismiss").performClick()
        assertFalse(showAccountSwitcher)
        assertEquals(0, addAccountNavigations)
        composeTestRule.onNodeWithTag("session_expired_sign_in_button").assertIsDisplayed()

        // Opening switcher again and switching accounts dismisses both switcher and expired prompt
        composeTestRule.onNodeWithTag("session_expired_switch_account_button").performClick()
        composeTestRule.onNodeWithTag("fake_switcher_select_bob").performClick()
        assertFalse(showAccountSwitcher)
        assertNull(sessionExpired)
        assertEquals(0, addAccountNavigations)
    }

    @Test
    fun `add another account in switcher dismisses prompt and navigates to add account`() {
        var sessionExpired by mutableStateOf<SessionExpiryEvent?>(
            SessionExpiryEvent(did = "did:plc:alice", timestampMs = 4L),
        )
        var showAccountSwitcher by mutableStateOf(false)
        var addAccountNavigations = 0

        composeTestRule.setContent {
            CatbirdTheme {
                SessionExpiryOverlayHost(
                    sessionExpired = sessionExpired,
                    showAccountSwitcher = showAccountSwitcher,
                    onShowAccountSwitcherChange = { showAccountSwitcher = it },
                    onBeginReauth = {},
                    onClearCoordinatorError = {},
                    onDismissSessionExpired = { sessionExpired = null },
                    onNavigateToAddAccount = { addAccountNavigations++ },
                    accountSwitcherContent = { _, _, onAddAccount ->
                        Button(
                            onClick = onAddAccount,
                            modifier = Modifier.testTag("fake_switcher_add_account"),
                        ) {
                            Text("Add another account")
                        }
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag("session_expired_switch_account_button").performClick()
        composeTestRule.onNodeWithTag("fake_switcher_add_account").performClick()

        assertFalse(showAccountSwitcher)
        assertNull(sessionExpired)
        assertEquals(1, addAccountNavigations)
    }
}

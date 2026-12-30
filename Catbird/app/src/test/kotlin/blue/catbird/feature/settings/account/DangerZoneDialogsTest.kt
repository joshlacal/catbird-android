package blue.catbird.feature.settings.account

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import blue.catbird.data.auth.AuthRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class DangerZoneDialogsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun deleteAccountDialog_verifyCode_showsPasswordErrorToggleAndResendCode() {
        var resendClicks = 0

        composeTestRule.setContent {
            DeleteAccountDialog(
                uiState =
                    DangerZoneUiState(
                        deleteStep = DeleteStep.VERIFY_CODE,
                        email = "alice@catbird.blue",
                    ),
                onDismiss = {},
                onSendCode = { resendClicks++ },
                onAdvanceToConfirm = { _, _ -> },
                onConfirmDelete = { _, _ -> },
                onSwitchToDeactivate = {},
            )
        }

        composeTestRule.onNodeWithText("Confirmation Code").performTextInput("482910-CAT")
        composeTestRule.onNodeWithText("Account Password").performTextInput("short")

        composeTestRule.onNodeWithText("Password must be at least 8 characters.").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Continue").assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(
                "Double-check your code and password. Encrypted chat data is erased before your Bluesky account is deleted.",
            ).performScrollTo()
            .assertIsDisplayed()

        composeTestRule
            .onNodeWithContentDescription("Show password")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.onNodeWithContentDescription("Hide password").assertIsDisplayed()

        composeTestRule
            .onNodeWithText("Resend code")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, resendClicks)
    }

    @Test
    fun deleteAccountDialog_localWipeWarning_requiresExplicitAcknowledgement() {
        var acknowledged = false

        composeTestRule.setContent {
            DeleteAccountDialog(
                uiState =
                    DangerZoneUiState(
                        deleteStep = DeleteStep.LOCAL_WIPE_WARNING,
                        localWipeWarning = AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE,
                    ),
                onDismiss = {},
                onSendCode = {},
                onAdvanceToConfirm = { _, _ -> },
                onConfirmDelete = { _, _ -> },
                onSwitchToDeactivate = {},
                onAcknowledgeLocalWipeWarning = { acknowledged = true },
            )
        }

        composeTestRule.onNodeWithText("Local Cleanup Incomplete").assertIsDisplayed()
        composeTestRule.onNodeWithText(AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE).assertIsDisplayed()
        composeTestRule.onNodeWithText("Continue to Sign Out").assertIsDisplayed().performClick()
        assertTrue(acknowledged)
    }

    @Test
    fun deactivateAccountDialog_localWipeWarning_requiresExplicitAcknowledgement() {
        var acknowledged = false

        composeTestRule.setContent {
            DeactivateAccountDialog(
                isPending = false,
                error = null,
                localWipeWarning = AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE,
                onDismiss = {},
                onConfirmDeactivate = {},
                onAcknowledgeLocalWipeWarning = { acknowledged = true },
            )
        }

        composeTestRule.onNodeWithText("Local Cleanup Incomplete").assertIsDisplayed()
        composeTestRule.onNodeWithText(AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE).assertIsDisplayed()
        composeTestRule.onNodeWithText("Continue to Sign Out").assertIsDisplayed().performClick()
        assertTrue(acknowledged)
    }
}

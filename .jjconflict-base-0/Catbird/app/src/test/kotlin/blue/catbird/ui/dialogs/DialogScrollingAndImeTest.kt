package blue.catbird.ui.dialogs

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import blue.catbird.feature.chat.MuteDurationContent
import blue.catbird.feature.chat.MuteDurationSheet
import blue.catbird.feature.chat.bluesky.ReportMessageDialog
import blue.catbird.feature.composer.AltTextDialog
import blue.catbird.feature.settings.account.DangerZoneUiState
import blue.catbird.feature.settings.account.DeleteStep
import blue.catbird.feature.settings.EmailFlowState
import blue.catbird.feature.settings.account.ChangePasswordDialog
import blue.catbird.feature.settings.account.ChangePasswordStage
import blue.catbird.feature.settings.account.ChangePasswordUiState
import blue.catbird.feature.settings.account.DeleteAccountDialog
import blue.catbird.feature.settings.account.VerifyEmailDialog
import blue.catbird.ui.components.BlockConfirmDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class DialogScrollingAndImeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun altTextDialog_rendersAndSavesText() {
        var savedText: String? = null

        composeTestRule.setContent {
            AltTextDialog(
                initialText = "Initial alt text",
                onSave = { savedText = it },
                onDismissRequest = {},
            )
        }

        composeTestRule.onNodeWithText("Alt Text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Initial alt text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save").assertIsDisplayed().performClick()

        assertEquals("Initial alt text", savedText)
    }

    @Test
    fun verifyEmailDialog_rendersAndSubmitsCode() {
        var submittedCode: String? = null

        composeTestRule.setContent {
            VerifyEmailDialog(
                currentEmail = "test@example.com",
                flowState = EmailFlowState.AwaitingVerifyCode,
                onDismiss = {},
                onSendCode = {},
                onSubmitCode = { submittedCode = it },
            )
        }

        composeTestRule.onNodeWithText("Verify Email").assertIsDisplayed()
        composeTestRule.onNodeWithText("Verification code").assertIsDisplayed().performTextInput("123456")
        composeTestRule.onNodeWithText("Verify").assertIsDisplayed().performClick()

        assertEquals("123456", submittedCode)
    }

    @Test
    fun changePasswordDialog_rendersAndSubmitsCodeAndPassword() {
        var submittedCode: String? = null
        var submittedPassword: String? = null

        composeTestRule.setContent {
            ChangePasswordDialog(
                uiState = ChangePasswordUiState(stage = ChangePasswordStage.CHANGE_PASSWORD),
                onDismiss = {},
                onRequestCode = {},
                onSkipToCode = {},
                onChangePassword = { c, p ->
                    submittedCode = c
                    submittedPassword = p
                },
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText("Enter Reset Code").assertIsDisplayed()
        composeTestRule.onNodeWithText("Code (XXXXX-XXXXX)").assertIsDisplayed().performTextInput("CODE-99")
        composeTestRule.onNodeWithText("New password").assertIsDisplayed().performTextInput("NewP@ssw0rd!")
        composeTestRule.onNodeWithText("Save Password").assertIsDisplayed().performClick()

        assertEquals("CODE-99", submittedCode)
        assertEquals("NewP@ssw0rd!", submittedPassword)
    }

    @Test
    fun deleteAccountDialog_rendersSendCodeStage() {
        var codeRequested = false

        composeTestRule.setContent {
            DeleteAccountDialog(
                uiState = DangerZoneUiState(
                    deleteStep = DeleteStep.SEND_CODE,
                    email = "user@catbird.blue",
                ),
                onDismiss = {},
                onSendCode = { codeRequested = true },
                onAdvanceToConfirm = { _, _ -> },
                onConfirmDelete = { _, _ -> },
                onSwitchToDeactivate = {},
            )
        }

        composeTestRule.onNodeWithText("Delete Account").assertIsDisplayed()
        composeTestRule.onNodeWithText("Send Code").assertIsDisplayed().performClick()
        assertTrue(codeRequested)
    }

    @Test
    fun blockConfirmDialog_rendersBlockAndUnblock() {
        var confirmed = false
        var dismissed = false

        composeTestRule.setContent {
            BlockConfirmDialog(
                isBlocked = false,
                onConfirm = { confirmed = true },
                onDismiss = { dismissed = true },
            )
        }

        composeTestRule.onNodeWithText("Block Account?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Block").assertIsDisplayed().performClick()
        assertTrue(confirmed)
    }

    @Test
    fun blockConfirmDialog_unblockMode() {
        var unblocked = false

        composeTestRule.setContent {
            BlockConfirmDialog(
                isBlocked = true,
                onConfirm = { unblocked = true },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Unblock Account?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unblock").assertIsDisplayed().performClick()
        assertTrue(unblocked)
    }

    @Test
    fun reportMessageDialog_rendersOptionsAndSubmits() {
        var reportedReason: String? = null
        var reportedDetails: String? = null

        composeTestRule.setContent {
            ReportMessageDialog(
                onDismiss = {},
                onSubmit = { reason, details ->
                    reportedReason = reason
                    reportedDetails = details
                },
            )
        }

        composeTestRule.onNodeWithText("Report Message").assertIsDisplayed()
        composeTestRule.onNodeWithText("Spam").assertIsDisplayed()
        composeTestRule.onNodeWithText("Rude or Harassing").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Submit Report").assertIsDisplayed().performClick()

        assertEquals("com.atproto.moderation.defs#reasonRude", reportedReason)
    }

    @Test
    fun muteDurationSheet_rendersOptionsAndSelects() {
        var selectedDuration: Long? = null

        composeTestRule.setContent {
            MuteDurationContent(
                isCurrentlyMuted = false,
                onSelect = { selectedDuration = it },
            )
        }

        composeTestRule.onNodeWithText("Mute notifications").assertIsDisplayed()
        composeTestRule.onNodeWithText("For 1 hour").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertTrue(selectedDuration != null && selectedDuration!! > 0L)
    }
}

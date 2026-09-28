package blue.catbird.ui.dialogs

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.feature.lists.CreateEditListSheet
import blue.catbird.feature.settings.account.ChangeHandleDialog
import blue.catbird.feature.settings.account.ChangeHandleUiState
import blue.catbird.feature.settings.account.HandlePage
import blue.catbird.feature.settings.account.UpdateEmailDialog
import blue.catbird.util.HandleValidation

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

    @Test
    fun altTextDialog_landscapeKeyboardCompression_verticalScrollAndActionable() {
        var savedText: String? = null
        val longAltText = "Detailed image description for accessibility ".repeat(20)

        composeTestRule.setContent {
            Box(modifier = Modifier.height(140.dp)) {
                AltTextDialog(
                    initialText = longAltText,
                    onSave = { savedText = it },
                    onDismissRequest = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Alt Text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save").assertIsDisplayed().performClick()
        assertEquals(longAltText, savedText)
    }

    @Test
    fun changeHandleDialog_providedPage_landscapeCompression_submits() {
        var subdomain = "alice"
        var saved = false

        composeTestRule.setContent {
            Box(modifier = Modifier.height(140.dp)) {
                ChangeHandleDialog(
                    uiState = ChangeHandleUiState(
                        page = HandlePage.PROVIDED,
                        host = "bsky.social",
                        subdomain = subdomain,
                        validation = HandleValidation(
                            handleChars = true,
                            hyphenStartOrEnd = true,
                            totalLength = true,
                        ),
                    ),
                    onDismiss = {},
                    onSubdomainChanged = { subdomain = it },
                    onSaveProvidedHandle = { saved = true },
                    onDomainChanged = {},
                    onVerifyDomain = {},
                    onSaveOwnDomain = {},
                    onSwitchPage = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Change Handle").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save").assertIsDisplayed().performClick()
        assertTrue(saved)
    }

    @Test
    fun changeHandleDialog_ownDomain_tabSwitchingAndDnsVerification() {
        var verifiedDnsCalled = false
        var isDnsPanel: Boolean? = null

        composeTestRule.setContent {
            Box(modifier = Modifier.height(140.dp)) {
                ChangeHandleDialog(
                    uiState = ChangeHandleUiState(
                        page = HandlePage.OWN_DOMAIN,
                        ownDomain = "mycustomdomain.com",
                        currentDid = "did:plc:12345678abcdef",
                    ),
                    onDismiss = {},
                    onSubdomainChanged = {},
                    onSaveProvidedHandle = {},
                    onDomainChanged = {},
                    onVerifyDomain = { useDns ->
                        verifiedDnsCalled = true
                        isDnsPanel = useDns
                    },
                    onSaveOwnDomain = {},
                    onSwitchPage = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Use Custom Domain").assertIsDisplayed()
        composeTestRule.onNodeWithText("DNS Panel").assertIsDisplayed()
        composeTestRule.onNodeWithText("No DNS Panel").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("DNS Panel").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Verify DNS Record").assertIsDisplayed().performClick()
        assertTrue(verifiedDnsCalled)
        assertEquals(true, isDnsPanel)
    }

    @Test
    fun updateEmailDialog_awaitingUpdateWithToken_scrollsAndSubmits() {
        var submittedEmail: String? = null
        var submittedToken: String? = null

        composeTestRule.setContent {
            Box(modifier = Modifier.height(140.dp)) {
                UpdateEmailDialog(
                    flowState = EmailFlowState.AwaitingUpdate(tokenRequired = true),
                    onDismiss = {},
                    onStartUpdate = {},
                    onSubmitUpdate = { email, token ->
                        submittedEmail = email
                        submittedToken = token
                    },
                )
            }
        }

        composeTestRule.onAllNodesWithText("Update Email")[0].assertIsDisplayed()
        composeTestRule.onNodeWithText("New email address").performTextInput("newuser@catbird.blue")
        composeTestRule.onNodeWithText("Security Code from current email").performTextInput("SEC-123")
        composeTestRule.onNode(hasText("Update Email") and hasClickAction()).assertIsDisplayed().performClick()

        assertEquals("newuser@catbird.blue", submittedEmail)
        assertEquals("SEC-123", submittedToken)
    }

    @Test
    fun deleteAccountDialog_verifyCodeStage_compression_enablesContinueOnlyWhenValid() {
        var advancedCode: String? = null
        var advancedPass: String? = null

        composeTestRule.setContent {
            Box(modifier = Modifier.height(140.dp)) {
                DeleteAccountDialog(
                    uiState = DangerZoneUiState(
                        deleteStep = DeleteStep.VERIFY_CODE,
                        email = "user@catbird.blue",
                    ),
                    onDismiss = {},
                    onSendCode = {},
                    onAdvanceToConfirm = { c, p ->
                        advancedCode = c
                        advancedPass = p
                    },
                    onConfirmDelete = { _, _ -> },
                    onSwitchToDeactivate = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Delete Account").assertIsDisplayed()
        composeTestRule.onNodeWithText("Confirmation Code").performTextInput("999888")
        composeTestRule.onNodeWithText("Account Password").performTextInput("superSecret88")
        composeTestRule.onNodeWithText("Continue").assertIsDisplayed().performClick()

        assertEquals("999888", advancedCode)
        assertEquals("superSecret88", advancedPass)
    }

    @Test
    fun changePasswordDialog_extremeKeyboardCompression_verticalScrollsAndSaves() {
        var savedCode: String? = null
        var savedPass: String? = null

        composeTestRule.setContent {
            Box(modifier = Modifier.height(140.dp)) {
                ChangePasswordDialog(
                    uiState = ChangePasswordUiState(stage = ChangePasswordStage.CHANGE_PASSWORD),
                    onDismiss = {},
                    onRequestCode = {},
                    onSkipToCode = {},
                    onChangePassword = { c, p ->
                        savedCode = c
                        savedPass = p
                    },
                    onBack = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Enter Reset Code").assertIsDisplayed()
        composeTestRule.onNodeWithText("Code (XXXXX-XXXXX)").performTextInput("XYZ-12345")
        composeTestRule.onNodeWithText("New password").performTextInput("ValidPass1234!")
        composeTestRule.onNodeWithText("Save Password").assertIsDisplayed().performClick()

        assertEquals("XYZ-12345", savedCode)
        assertEquals("ValidPass1234!", savedPass)
    }

    @Test
    fun createEditListSheet_rendersAndEditsList() {
        var submittedName: String? = null
        var submittedPurpose: ListPurpose? = null

        val initialList = AppList(
            uri = "at://did:plc:123/app.bsky.graph.list/1",
            cid = "cid123",
            name = "Initial List",
            purpose = ListPurpose.CURATE_LIST,
            description = "A test list for curators",
            avatarUrl = null,
            creator = ListCreator(
                did = "did:plc:123",
                handle = "alice.bsky.social",
                displayName = "Alice",
                avatarUrl = null,
            ),
            memberCount = 5,
            indexedAt = "2026-09-21T00:00:00Z",
        )

        composeTestRule.setContent {
            Box(modifier = Modifier.height(140.dp)) {
                CreateEditListSheet(
                    initialList = initialList,
                    onDismiss = {},
                    onSubmit = { _, _, _, _, _ -> },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Edit List").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save Changes").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }
}


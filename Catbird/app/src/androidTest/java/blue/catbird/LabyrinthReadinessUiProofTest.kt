package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import blue.catbird.mls.LabyrinthBackupStatus
import blue.catbird.mls.LabyrinthBackupStatusCard
import blue.catbird.mls.LabyrinthEligibilityCard
import blue.catbird.mls.LabyrinthRecoveryAttentionCard
import blue.catbird.mls.LabyrinthRecoveryCodeCard
import blue.catbird.mls.PendingLabyrinthRecoveryNotice
import blue.catbird.mls.SpacesEligibilityStatus
import blue.catbird.mls.SpacesUnavailableReason
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LabyrinthReadinessUiProofTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun eligibilityBackupAndDurableRecoveryAttentionRenderWithoutAccountOrNetwork() {
        var retryCount = 0
        var acknowledgeCount = 0
        var mailboxUri by mutableStateOf("at://did:plc:alice/com.atproto.space.mailbox/labyrinth")
        var recoveryCode by mutableStateOf("")
        var status by mutableStateOf(enabledBackupStatus())
        val replacementCode = "0123456789ABCDEFGHJKMNPQRSTVWXYZ01234567"
        var recoveryNotice by mutableStateOf<PendingLabyrinthRecoveryNotice?>(
            PendingLabyrinthRecoveryNotice(
                accountDid = "did:plc:alice",
                replacementRecoveryCode = replacementCode,
                rekeyedPasskeyCount = 1,
                recoveryNeedsAttention = true,
                replacementRecoveryCodeDurablyStored = true,
                generation = 1uL,
            ),
        )

        composeTestRule.setContent {
            CatbirdTheme {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    LabyrinthEligibilityCard(
                        status = SpacesEligibilityStatus(
                            eligible = false,
                            blueskyDmsAvailable = true,
                            reason = SpacesUnavailableReason.MissingOAuthScopes(
                                listOf("repo:blue.catbird.chat.device?action=create"),
                            ),
                            userMessage = "Reauthorize this account for the required ATProto Spaces permissions, then retry. Standard Bluesky DMs remain active.",
                        ),
                        mlsEnabled = true,
                        onRetry = { retryCount++ },
                    )
                    LabyrinthRecoveryAttentionCard(
                        status = status,
                        notice = recoveryNotice,
                        onGenerateReplacement = {},
                        onAcknowledge = {
                            acknowledgeCount++
                            status = status.copy(recoveryNeedsAttention = false)
                            recoveryNotice = null
                        },
                        canGenerateReplacement = true,
                    )
                    LabyrinthBackupStatusCard(
                        status = status,
                        mailboxUri = mailboxUri,
                        onMailboxUriChange = { mailboxUri = it },
                        onEnable = {},
                        enabled = true,
                    )
                    LabyrinthRecoveryCodeCard(
                        generatedCode = recoveryNotice?.replacementRecoveryCode,
                        recoveryCode = recoveryCode,
                        onRecoveryCodeChange = { recoveryCode = it },
                        onGenerate = {},
                        onRestore = {},
                        canGenerate = true,
                        canRestore = false,
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("labyrinth_eligibility_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry Eligibility Check").performClick()
        assertEquals(1, retryCount)
        captureScreenshot("labyrinth_eligibility_unavailable.png")

        composeTestRule.onNodeWithTag("labyrinth_recovery_attention").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("labyrinth_replacement_recovery_code").assertIsDisplayed()
        captureScreenshot("labyrinth_recovery_attention.png")
        composeTestRule.onNodeWithTag("acknowledge_recovery_attention").performClick()
        assertEquals(1, acknowledgeCount)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("labyrinth_recovery_attention").assertDoesNotExist()

        composeTestRule.onNodeWithTag("labyrinth_backup_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Status: Enabled · Epoch 5").assertIsDisplayed()
        composeTestRule.onNodeWithText("Recovery: Ready · Code and passkey").assertIsDisplayed()
        captureScreenshot("labyrinth_backup_enabled.png")
        captureScreenshot("labyrinth_recovery_ready.png")

        composeTestRule.onNodeWithTag("labyrinth_recovery_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("40-Character GF(32) Recovery Code").assertIsDisplayed()
    }

    private fun captureScreenshot(name: String) {
        require(name.matches(Regex("[a-z0-9_]+\\.png")))
        composeTestRule.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val device = UiDevice.getInstance(instrumentation)
        device.waitForIdle()
        val directory = "/sdcard/Download/catbird-readiness"
        assertTrue(device.executeShellCommand("mkdir -p $directory").isBlank())
        assertTrue(device.executeShellCommand("screencap -p $directory/$name").isBlank())
        val byteCount = device.executeShellCommand("stat -c %s $directory/$name").trim().toLong()
        assertTrue("Screenshot is empty at $directory/$name", byteCount > 0L)
    }

    private fun enabledBackupStatus() = LabyrinthBackupStatus(
        backupEnabled = true,
        mailboxSpaceUri = "at://did:plc:alice/com.atproto.space.mailbox/labyrinth",
        hasRecoveryCode = true,
        hasPasskeyPrf = true,
        recoveryNeedsAttention = true,
        epochSeq = 5uL,
        activeDeviceIds = listOf("550e8400-e29b-41d4-a716-446655440000"),
        recoveryMethodStale = false,
        rotationExclusions = emptyList(),
        pendingDirectoryEpoch = null,
        directoryPublicationStalled = false,
        directoryPublicationRetryCount = 0uL,
        directoryPublicationError = null,
    )
}

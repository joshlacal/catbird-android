package blue.catbird.mls

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import blue.catbird.data.auth.AuthRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class LabyrinthScreensTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testWrappingKey(): SecretKey {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256)
        return generator.generateKey()
    }

    private fun createActiveManager(mockClient: CatbirdMlsClient): MlsSdkManager {
        val manager = MlsSdkManager.forTesting(
            filesDir = tempFolder.newFolder("screen-files"),
            databasesDir = tempFolder.newFolder("screen-dbs"),
            keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
            transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
            mlsOptInProvider = { true },
        )
        every { mockClient.labyrinthStatus() } returns LabyrinthBackupStatus(
            backupEnabled = true,
            mailboxSpaceUri = "at://did:plc:alice123/com.atproto.space.mailbox/labyrinth",
            hasRecoveryCode = false,
            hasPasskeyPrf = false,
            recoveryNeedsAttention = false,
            epochSeq = 5uL,
            activeDeviceIds = listOf("550e8400-e29b-41d4-a716-446655440000"),
            recoveryMethodStale = false,
            rotationExclusions = emptyList(),
            pendingDirectoryEpoch = null,
            directoryPublicationStalled = false,
            directoryPublicationRetryCount = 0uL,
            directoryPublicationError = null,
        )
        manager.setActiveClientForTesting(mockClient, "did:plc:alice123", eligible = true)
        return manager
    }

    @Test
    fun `LabyrinthBackupScreen drives live 2-device OTC ceremony and conversation history re-index`() {
        val mockClient = mockk<CatbirdMlsClient>(relaxed = true)
        every { mockClient.initiateOtcPairing() } returns OtcPairingOffer(
            sixDigitCode = "654321",
            formattedCode = "654-321",
        )
        every { mockClient.startOtcPairing("654321") } returns OtcInitiatedSession(
            sessionIdHex = "aabbccddeeff0011",
            expiresAtMs = 1_800_000_000_000L,
            initiatorMlkem768EkLen = 1184u,
        )
        every { mockClient.respondOtcPairing("aabbccddeeff0011", "654321") } returns Unit
        every { mockClient.completeOtcPairing("654321") } returns OtcPairingCompletion(
            sessionId = byteArrayOf(0xAA.toByte(), 0xBB.toByte()),
            initiatorMlkem768EkLen = 1184u,
            responderMlkem768CtLen = 1088u,
            newEpochSeq = 12uL,
        )
        every { mockClient.verifyAndReindexHistory("convo-verify-42") } returns 17u

        val manager = createActiveManager(mockClient)
        val viewModel = LabyrinthViewModel(manager, mockk<AuthRepository>(relaxed = true), Dispatchers.Main.immediate)

        composeTestRule.setContent {
            MaterialTheme {
                LabyrinthBackupScreen(
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        // 1. Trusted responder generates 6-digit offer
        composeTestRule.onNodeWithTag("start_otc_offer_button")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockClient.initiateOtcPairing() }
        composeTestRule.onNodeWithTag("otc_formatted_offer")
            .performScrollTo()
            .assertTextEquals("654-321")

        // 2. New/pending initiator enters 6-digit code -> complete button stays disabled until live session starts
        composeTestRule.onNodeWithTag("otc_code_input")
            .performScrollTo()
            .performTextInput("654321")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("complete_live_otc_button")
            .performScrollTo()
            .assertIsNotEnabled()

        // Start live OTC session -> displays session ID and enables Complete Pairing
        composeTestRule.onNodeWithTag("start_live_otc_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockClient.startOtcPairing("654321") }
        composeTestRule.onNodeWithTag("live_otc_session_id")
            .performScrollTo()
            .assertTextEquals("aabbccddeeff0011")
        composeTestRule.onNodeWithTag("complete_live_otc_button")
            .performScrollTo()
            .assertIsEnabled()

        // 3. Trusted responder enters new device session ID and approves pairing session
        composeTestRule.onNodeWithTag("otc_session_id_input")
            .performScrollTo()
            .performTextInput("aabbccddeeff0011")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("respond_live_otc_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockClient.respondOtcPairing("aabbccddeeff0011", "654321") }

        // 4. Initiator completes pairing after responder writes response
        composeTestRule.onNodeWithTag("complete_live_otc_button")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockClient.completeOtcPairing("654321") }
        composeTestRule.onNodeWithText("Paired via ML-KEM-768 OTC (epoch 12).")
            .performScrollTo()
            .assertIsDisplayed()

        // 5. Conversation history verification & re-index
        composeTestRule.onNodeWithTag("verify_reindex_convo_input")
            .performScrollTo()
            .performTextInput("convo-verify-42")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("verify_reindex_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockClient.verifyAndReindexHistory("convo-verify-42") }
        composeTestRule.onNodeWithText("Verified and reindexed 17 message(s).")
            .performScrollTo()
            .assertIsDisplayed()
    }
}

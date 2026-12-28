package blue.catbird.mls

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import blue.catbird.data.auth.AuthRepository
import blue.catbird.feature.chat.QuarantineState
import blue.catbird.feature.settings.DeviceManagementDevice
import blue.catbird.feature.settings.DeviceManagementGateway
import blue.catbird.feature.settings.DeviceManagementRecoveryMethod
import blue.catbird.feature.settings.DeviceManagementScreen
import blue.catbird.feature.settings.DeviceManagementViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    private class FakeHubDeviceGateway(
        devices: List<DeviceManagementDevice> = emptyList(),
        recoveryMethods: List<DeviceManagementRecoveryMethod> = emptyList(),
    ) : DeviceManagementGateway {
        private val currentDevices = devices.toMutableList()
        private val currentMethods = recoveryMethods.toMutableList()
        val removedDeviceIds = mutableListOf<String>()
        val removedRecoveryMethodIds = mutableListOf<String>()
        override val recoveryNoticeFlow = MutableStateFlow<PendingLabyrinthRecoveryNotice?>(null)

        override suspend fun listDevices(): Result<List<DeviceManagementDevice>> =
            Result.success(currentDevices.toList())

        override suspend fun listRecoveryMethods(): Result<List<DeviceManagementRecoveryMethod>> =
            Result.success(currentMethods.toList())

        override suspend fun approveDevice(deviceId: String): Result<Unit> = Result.success(Unit)

        override suspend fun removeDevice(deviceId: String): Result<PendingLabyrinthRecoveryNotice?> {
            removedDeviceIds += deviceId
            currentDevices.removeAll { it.deviceId == deviceId }
            return Result.success(null)
        }

        override suspend fun removeRecoveryMethod(vdeviceIdHex: String): Result<PendingLabyrinthRecoveryNotice?> {
            removedRecoveryMethodIds += vdeviceIdHex
            currentMethods.removeAll { it.vdeviceIdHex.equals(vdeviceIdHex, ignoreCase = true) }
            return Result.success(null)
        }

        override suspend fun generateReplacementRecoveryCode(): Result<PendingLabyrinthRecoveryNotice> =
            Result.failure(UnsupportedOperationException())

        override suspend fun acknowledgeRecoveryNotice(expected: PendingLabyrinthRecoveryNotice): Result<Unit> =
            Result.success(Unit)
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
        val deviceViewModel = DeviceManagementViewModel(FakeHubDeviceGateway())

        composeTestRule.setContent {
            MaterialTheme {
                LabyrinthBackupScreen(
                    onBack = {},
                    viewModel = viewModel,
                    deviceViewModel = deviceViewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        // Advanced & Diagnostics controls are collapsed by default on Recovery tab
        composeTestRule.onNodeWithTag("verify_reindex_convo_input").assertDoesNotExist()

        // Switch to Pair Device tab -> Trusted Device role shown by default, New Device inputs hidden
        composeTestRule.onNodeWithTag("hub_tab_pair").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("otc_code_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("otc_session_id_input").assertDoesNotExist()

        // 1. Trusted responder generates 6-digit offer
        composeTestRule.onNodeWithTag("start_otc_offer_button")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockClient.initiateOtcPairing() }
        composeTestRule.onNodeWithTag("otc_formatted_offer")
            .performScrollTo()
            .assertTextEquals("654-321")

        // 2. Switch to New Device role -> Trusted offer button hidden, New Device controls visible
        composeTestRule.onNodeWithTag("pair_role_new").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("start_otc_offer_button").assertDoesNotExist()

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

        // 3. Switch back to Trusted Device role -> expand manual fallback -> enter session ID and approve
        composeTestRule.onNodeWithTag("pair_role_trusted").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("manual_session_id_toggle")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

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

        // 4. Switch to New Device role -> complete pairing
        composeTestRule.onNodeWithTag("pair_role_new").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("complete_live_otc_button")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        verify(exactly = 1) { mockClient.completeOtcPairing("654321") }
        composeTestRule.onNodeWithText("Device linked successfully.")
            .performScrollTo()
            .assertIsDisplayed()

        // 5. Switch to Recovery tab -> expand Advanced & Diagnostics -> run history verification & re-index
        composeTestRule.onNodeWithTag("hub_tab_recovery").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("advanced_diagnostics_toggle")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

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

    @Test
    fun `DeviceManagementScreen guards device removal behind confirmation dialog and renders recovery methods with confirmed removal`() {
        val mockClient = mockk<CatbirdMlsClient>(relaxed = true)
        val manager = createActiveManager(mockClient)
        val labyrinthVm = LabyrinthViewModel(manager, mockk<AuthRepository>(relaxed = true), Dispatchers.Main.immediate)

        val methodHex = "0102030405060708090a0b0c0d0e0f10"
        val gateway = FakeHubDeviceGateway(
            devices = listOf(
                DeviceManagementDevice(
                    deviceId = "self-phone",
                    deviceName = "Pixel 9",
                    mlsDid = "did:plc:alice123#self-phone",
                    registeredAt = "2026-11-01",
                    isCurrentDevice = true,
                ),
                DeviceManagementDevice(
                    deviceId = "old-tablet",
                    deviceName = "Old Tablet",
                    mlsDid = "did:plc:alice123#old-tablet",
                    registeredAt = "2026-10-01",
                    isCurrentDevice = false,
                ),
            ),
            recoveryMethods = listOf(
                DeviceManagementRecoveryMethod(
                    vdeviceIdHex = methodHex,
                    mechanism = "passkey_prf",
                    createdAtMs = 1_730_000_000_000L,
                    lastUsedAtMs = 1_731_000_000_000L,
                    staleNow = true,
                    revoked = false,
                ),
            ),
        )
        val deviceVm = DeviceManagementViewModel(gateway)

        composeTestRule.setContent {
            MaterialTheme {
                DeviceManagementScreen(
                    onBack = {},
                    viewModel = deviceVm,
                    labyrinthViewModel = labyrinthVm,
                )
            }
        }
        composeTestRule.waitForIdle()

        // Current device never shows remove button; peer device requires confirmation dialog
        composeTestRule.onNodeWithTag("remove_device_self-phone").assertDoesNotExist()
        composeTestRule.onNodeWithTag("remove_device_old-tablet").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Dialog must appear before any removal executes
        composeTestRule.onNodeWithTag("confirm_remove_device_dialog").assertIsDisplayed()
        assertTrue(gateway.removedDeviceIds.isEmpty())

        // Confirm removal -> gateway called
        composeTestRule.onNodeWithTag("confirm_remove_device_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf("old-tablet"), gateway.removedDeviceIds)

        // Switch to Recovery tab -> recovery method row displayed with stale badge & confirmed removal
        composeTestRule.onNodeWithTag("hub_tab_recovery").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("recovery_method_row_$methodHex").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Needs update").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("remove_recovery_method_$methodHex").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_remove_recovery_dialog").assertIsDisplayed()
        assertTrue(gateway.removedRecoveryMethodIds.isEmpty())

        composeTestRule.onNodeWithTag("confirm_remove_recovery_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf(methodHex), gateway.removedRecoveryMethodIds)
    }

    @Test
    fun `SpacesRequiredBanner is hidden when encrypted chat is off and dismissible when ineligible`() {
        var dismissed = false
        val ineligible = SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            userMessage = "Your PDS (https://bsky.social) does not yet advertise ATProto Spaces (`com.atproto.space.*`).",
        )

        composeTestRule.setContent {
            MaterialTheme {
                SpacesRequiredBanner(
                    status = ineligible,
                    mlsEnabled = false,
                    onOpenLabyrinthSettings = {},
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("spaces_required_banner").assertDoesNotExist()
        assertFalse(dismissed)
    }

    @Test
    fun `SpacesRequiredBanner shows plain language without jargon and invokes dismiss when enabled on unsupported server`() {
        var dismissed = false
        val ineligible = SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            userMessage = "Your PDS (https://bsky.social) does not yet advertise ATProto Spaces (`com.atproto.space.*`).",
        )

        composeTestRule.setContent {
            MaterialTheme {
                SpacesRequiredBanner(
                    status = ineligible,
                    mlsEnabled = true,
                    onOpenLabyrinthSettings = {},
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("spaces_required_banner").assertIsDisplayed()
        listOf("Labyrinth", "ATProto Spaces", "PDS", "com.atproto.space", "MLS").forEach { jargon ->
            assertEquals(
                "Banner must not expose jargon '$jargon'",
                0,
                composeTestRule.onAllNodesWithText(jargon, substring = true, ignoreCase = true)
                    .fetchSemanticsNodes().size,
            )
        }
        composeTestRule.onNodeWithTag("dismiss_spaces_banner").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `LabyrinthBackupScreen default view hides cryptography jargon and PairingPayloadCodec round-trips`() {
        val mockClient = mockk<CatbirdMlsClient>(relaxed = true)
        val manager = createActiveManager(mockClient)
        val viewModel = LabyrinthViewModel(manager, mockk<AuthRepository>(relaxed = true), Dispatchers.Main.immediate)
        val deviceViewModel = DeviceManagementViewModel(FakeHubDeviceGateway())

        composeTestRule.setContent {
            MaterialTheme {
                LabyrinthBackupScreen(
                    onBack = {},
                    viewModel = viewModel,
                    deviceViewModel = deviceViewModel,
                )
            }
        }
        composeTestRule.waitForIdle()

        val forbiddenTerms = listOf(
            "Labyrinth",
            "GF(32)",
            "WebAuthn",
            "PQ OTC",
            "ML-KEM",
            "ATProto Spaces",
            "Epoch",
            "PDS",
            "sessionIdHex",
        )
        forbiddenTerms.forEach { jargon ->
            assertEquals(
                "Default Encrypted Chat & Backup screen must not expose '$jargon'",
                0,
                composeTestRule.onAllNodesWithText(jargon, substring = true, ignoreCase = true)
                    .fetchSemanticsNodes().size,
            )
        }

        val quarantineDesc = QuarantineState("equivocation", null, emptyList()).description
        assertFalse(quarantineDesc.contains("sequencer", ignoreCase = true))
        assertFalse(quarantineDesc.contains("epoch", ignoreCase = true))

        val encoded = PairingPayloadCodec.encode("aabbccddeeff0011", "654-321")
        val decoded = PairingPayloadCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals("aabbccddeeff0011", decoded?.sessionIdHex)
        assertEquals("654321", decoded?.code)

        val rawDecoded = PairingPayloadCodec.decode("aabbccddeeff0011")
        assertEquals("aabbccddeeff0011", rawDecoded?.sessionIdHex)
        assertNull(rawDecoded?.code)
        assertNull(PairingPayloadCodec.decode("not-a-valid-payload"))
    }

    @Test
    fun `QuarantineLearnMoreDialog shows resolved member labels, hides jargon, and keeps technical details collapsed`() {
        val quarantine =
            QuarantineState(
                reasonTag = "peer_bad_commit",
                sinceMs = 1_700_000_000_000L,
                suspectedDids = listOf("did:plc:maya123", "did:plc:unknown999"),
                suspectedMemberLabels =
                    listOf(
                        "Maya Lin (@maya.bsky.social)",
                        EncryptedChatCopy.QUARANTINE_UNRECOGNIZED_DEVICE_LABEL,
                    ),
            )

        composeTestRule.setContent {
            MaterialTheme {
                blue.catbird.feature.chat.QuarantineLearnMoreDialog(
                    quarantine = quarantine,
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Why is this conversation paused?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Accounts involved:").assertIsDisplayed()
        composeTestRule.onNodeWithText("• Maya Lin (@maya.bsky.social)").assertIsDisplayed()
        composeTestRule.onNodeWithText("• Unrecognized device").assertIsDisplayed()
        composeTestRule.onNodeWithText("fresh encrypted session", substring = true).assertIsDisplayed()

        // Default view hides raw DIDs, reason tags, and internal protocol jargon.
        listOf(
            "did:plc:",
            "peer_bad_commit",
            "MLS group",
            "MLS",
            "server-mediated",
            "sequencer",
            "epoch",
        ).forEach { forbidden ->
            assertEquals(
                "QuarantineLearnMoreDialog default view must not expose '$forbidden'",
                0,
                composeTestRule
                    .onAllNodesWithText(forbidden, substring = true, ignoreCase = true)
                    .fetchSemanticsNodes()
                    .size,
            )
        }

        // Expanding Technical details reveals raw reasonTag and suspectedDids.
        composeTestRule.onNodeWithTag("quarantine_technical_details_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quarantine_technical_details_content").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("peer_bad_commit", substring = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText("did:plc:maya123", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun `QuarantineResetConfirmDialog uses plain English without MLS or server-mediated jargon`() {
        composeTestRule.setContent {
            MaterialTheme {
                blue.catbird.feature.chat.QuarantineResetConfirmDialog(
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Reset conversation?").assertIsDisplayed()
        composeTestRule.onNodeWithText("fresh encrypted session", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("once the reset finishes", substring = true).assertIsDisplayed()

        listOf("MLS group", "MLS", "server-mediated", "sequencer", "epoch").forEach { forbidden ->
            assertEquals(
                "QuarantineResetConfirmDialog must not expose '$forbidden'",
                0,
                composeTestRule
                    .onAllNodesWithText(forbidden, substring = true, ignoreCase = true)
                    .fetchSemanticsNodes()
                    .size,
            )
        }
    }
}

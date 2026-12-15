package blue.catbird.mls

import android.content.Context
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.DatabaseProvider
import blue.catbird.feature.chat.ConversationInboxContent
import blue.catbird.feature.chat.ConversationListUiState
import blue.catbird.feature.settings.DeviceManagementDevice
import blue.catbird.feature.settings.DeviceManagementGateway
import blue.catbird.feature.settings.DeviceManagementScreen
import blue.catbird.feature.settings.DeviceManagementViewModel
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.navigation.Routes
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayAttemptUpgradeRecovery
import blue.catbird.petrel.client.gatewayStartScopeUpgrade
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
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
class PartridgeHardeningAndQrLoginTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testWrappingKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun createManager(mockClient: CatbirdMlsClient? = null): MlsSdkManager {
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("partridge-files-${System.nanoTime()}"),
                databasesDir = tempFolder.newFolder("partridge-dbs-${System.nanoTime()}"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { true },
            )
        if (mockClient != null) {
            every { mockClient.labyrinthStatus() } returns
                LabyrinthBackupStatus(
                    backupEnabled = true,
                    mailboxSpaceUri = "at:space/did:plc:alice123/blue.catbird.partridge.mailbox/self",
                    hasRecoveryCode = true,
                    hasPasskeyPrf = true,
                    recoveryNeedsAttention = false,
                    epochSeq = 3uL,
                    activeDeviceIds = listOf("self-dev"),
                    recoveryMethodStale = false,
                    rotationExclusions = emptyList(),
                    pendingDirectoryEpoch = null,
                    directoryPublicationStalled = false,
                    directoryPublicationRetryCount = 0uL,
                    directoryPublicationError = null,
                )
            manager.setActiveClientForTesting(mockClient, "did:plc:alice123", eligible = true)
        }
        return manager
    }

    // -------------------------------------------------------------------------
    // 1. S4 `pds_only` & `witness_only` revocability + `unrecognized` propagation
    // -------------------------------------------------------------------------

    @Test
    fun `mapRegisteredDevice maps pds_only and witness_only with canRevoke=true and propagates unrecognized`() {
        val nowMs =
            java.time.Instant
                .parse("2026-12-14T12:00:00.000Z")
                .toEpochMilli()
        val base =
            RegisteredDeviceInfo(
                deviceId = "rogue-pds-device",
                deviceName = "Unknown PDS Device",
                signaturePublicKey = byteArrayOf(1, 2, 3),
                keyId = "kid-1",
                authGeneration = 1,
                status = "pds_only",
                createdAt = "2026-12-14T11:55:00.000Z",
                lastActiveAt = "2026-12-14T11:55:00.000Z",
                dormantAt = null,
                labyrinthDeviceKeyHex = null,
                isCurrentDevice = false,
                unrecognized = true,
            )

        val pdsOnly = MlsSdkManager.mapRegisteredDevice(base, nowMs)
        assertEquals(OwnDeviceLifecycleState.PDS_ONLY, pdsOnly.status)
        assertTrue("pds_only peer device MUST be revocable", pdsOnly.canRevoke)
        assertTrue("pds_only peer device MUST require security attention", pdsOnly.requiresSecurityAttention)
        assertTrue(pdsOnly.unrecognized)

        val selfPdsOnly = MlsSdkManager.mapRegisteredDevice(base.copy(isCurrentDevice = true), nowMs)
        assertEquals(OwnDeviceLifecycleState.PDS_ONLY, selfPdsOnly.status)
        assertFalse("Current device must never expose canRevoke=true", selfPdsOnly.canRevoke)

        val witnessOnly = MlsSdkManager.mapRegisteredDevice(base.copy(status = "witness_only"), nowMs)
        assertEquals(OwnDeviceLifecycleState.WITNESS_ANOMALY, witnessOnly.status)
        assertTrue("witness_only peer device MUST be revocable", witnessOnly.canRevoke)
        assertTrue(witnessOnly.requiresSecurityAttention)

        val unrecognizedActive =
            MlsSdkManager.mapRegisteredDevice(
                base.copy(deviceId = "unrecognized-active", status = "active", unrecognized = true),
                nowMs,
            )
        assertEquals(OwnDeviceLifecycleState.ACTIVE, unrecognizedActive.status)
        assertTrue(unrecognizedActive.unrecognized)
        assertTrue(unrecognizedActive.canRevoke)
        assertTrue(unrecognizedActive.requiresSecurityAttention)
    }

    // -------------------------------------------------------------------------
    // 2. S4 `deviceAdded` FCM wake handling & notification route allowlist
    // -------------------------------------------------------------------------

    @Test
    fun `deviceAdded FCM wake routes to ShowDeviceAddedAlert and never degrades to New encrypted message`() {
        val aliceHash = MlsSdkManager.accountDidHashHex("did:plc:alice123")
        val flatWake =
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                mapOf(
                    "kind" to "deviceAdded",
                    "deviceId" to "new-device-uuid-99",
                    "recipientAccountHash" to aliceHash,
                ),
            )
        assertNotNull(flatWake)
        assertTrue(CatbirdFirebaseMessagingService.isDeviceAddedWakeKind(flatWake!!.kind))
        assertEquals("new-device-uuid-99", flatWake.conversationId)

        val nestedWake =
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                mapOf(
                    "catbird" to """{"kind":"device_added","device_id":"nested-dev-7","recipient_account_hash":"$aliceHash"}""",
                ),
            )
        assertNotNull(nestedWake)
        assertTrue(CatbirdFirebaseMessagingService.isDeviceAddedWakeKind(nestedWake!!.kind))

        // Even when Rust build_device_added_preview returns receiptVerified=false & no DB committed,
        // Android MUST surface "New device on your account" and NEVER "New encrypted message"!
        val unverifiedPreview =
            NotificationPreview(
                messageId = "device-added:new-device-uuid-99",
                conversationId = "new-device-uuid-99",
                senderDid = "",
                senderDisplayName = null,
                groupTitle = "New device on your account",
                body = "A new device was registered on your account. Review your devices if you didn't add it.",
                epoch = 0,
                seq = 0,
                fromCache = false,
                fallbackGeneric = true,
                darwinNotificationName = "",
                receiptVerified = false,
                isOwnSiblingSender = false,
            )
        val decision =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = unverifiedPreview,
                wake = flatWake,
                storageRoot = tempFolder.root.absolutePath,
                recipientAccountDid = "did:plc:alice123",
                receiptVerifiedOverride = false,
            )
        assertTrue(
            "Expected ShowDeviceAddedAlert, got $decision",
            decision is CatbirdFirebaseMessagingService.PushNotificationDecision.ShowDeviceAddedAlert,
        )
        val alert = decision as CatbirdFirebaseMessagingService.PushNotificationDecision.ShowDeviceAddedAlert
        assertEquals(CatbirdFirebaseMessagingService.DEVICE_ADDED_NOTIFICATION_TITLE, alert.effectivePreview.groupTitle)
        assertFalse(alert.effectivePreview.body.contains("New encrypted message", ignoreCase = true))

        // DeepLinkHandler must allowlist Routes.DEVICE_MANAGEMENT while still rejecting settings/account & settings/labyrinth
        assertEquals(Routes.DEVICE_MANAGEMENT, DeepLinkHandler.validateNotificationRoute(Routes.DEVICE_MANAGEMENT))
        assertNull(DeepLinkHandler.validateNotificationRoute("settings/labyrinth"))
        assertNull(DeepLinkHandler.validateNotificationRoute("settings/account"))
    }

    // -------------------------------------------------------------------------
    // 3. P1 A1 QR URI compatibility (`catbird-pair://v1?s=<32hex>&c=<6digits>`)
    // -------------------------------------------------------------------------

    @Test
    fun `PairingPayloadCodec emits canonical iOS-compatible s and c params and decodes legacy session and code`() {
        val encoded = PairingPayloadCodec.encode("AABBCCDDEEFF00112233445566778899", "654-321")
        assertEquals("catbird-pair://v1?s=aabbccddeeff00112233445566778899&c=654321", encoded)

        val decodedCanonical = PairingPayloadCodec.decode(encoded)
        assertNotNull(decodedCanonical)
        assertEquals("aabbccddeeff00112233445566778899", decodedCanonical!!.sessionIdHex)
        assertEquals("654321", decodedCanonical.code)
        assertFalse("toString() must redact the pairing code", decodedCanonical.toString().contains("654321"))

        val decodedLegacy = PairingPayloadCodec.decode("catbird-pair://v1?session=AABBCCDDEEFF0011&code=123456")
        assertNotNull(decodedLegacy)
        assertEquals("aabbccddeeff0011", decodedLegacy!!.sessionIdHex)
        assertEquals("123456", decodedLegacy.code)

        val decodedRaw = PairingPayloadCodec.decode("0123456789abcdef")
        assertNotNull(decodedRaw)
        assertEquals("0123456789abcdef", decodedRaw!!.sessionIdHex)
        assertNull(decodedRaw.code)

        assertNull(PairingPayloadCodec.decode("catbird-pair://v1?s=not-hex&c=123456"))
    }

    // -------------------------------------------------------------------------
    // 4. P1 `/auth/upgrade` progressive OAuth + upfront Partridge scopes
    // -------------------------------------------------------------------------

    @Test
    fun `upfront OAuth scope string bundles Partridge scopes and SpacesRequiredBanner offers Grant Permissions`() {
        val upfront = AuthRepository.buildUpfrontOAuthScopeString()
        assertTrue(upfront.contains("atproto"))
        assertTrue(upfront.contains("transition:generic"))
        assertTrue(upfront.contains("transition:chat.bsky"))
        assertTrue(upfront.contains("repo:blue.catbird.partridge.mailboxKeys"))
        assertTrue(upfront.contains("repo:blue.catbird.chat.device?action=create"))
        assertTrue(upfront.contains("repo:blue.catbird.chat.deviceRevocation?action=create"))
        assertTrue(upfront.contains("collection=blue.catbird.partridge.inviteLinkSecret"))
        assertTrue(upfront.contains("collection=blue.catbird.partridge.authorRedaction"))
        assertFalse(
            "Upfront scopes must not retain retired blue.catbird.labyrinth.* NSIDs",
            upfront.contains("blue.catbird.labyrinth"),
        )

        var grantClicked = false
        val missingStatus =
            SpacesEligibilityStatus(
                eligible = false,
                blueskyDmsAvailable = true,
                reason = SpacesUnavailableReason.MissingOAuthScopes(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES),
                userMessage = "Approve encrypted chat permissions for your account to finish setup.",
            )
        composeTestRule.setContent {
            MaterialTheme {
                SpacesRequiredBanner(
                    status = missingStatus,
                    mlsEnabled = true,
                    onOpenLabyrinthSettings = {},
                    onGrantPermissions = { grantClicked = true },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("spaces_banner_grant_permissions").assertIsDisplayed().performClick()
        assertTrue(grantClicked)
        assertEquals(
            "Must never instruct users to sign out and sign back in",
            0,
            composeTestRule
                .onAllNodesWithText("sign out", substring = true, ignoreCase = true)
                .fetchSemanticsNodes()
                .size,
        )
    }

    @Test
    fun `requestPartridgeSpacesScopeUpgrade delegates to gatewayStartScopeUpgrade`() =
        runTest {
            mockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
            try {
                val atProtoClient = mockk<ATProtoClient>(relaxed = true)
                val gatewayStore = mockk<AndroidGatewaySessionStore>(relaxed = true)
                coEvery { gatewayStore.getAllDids() } returns listOf("did:plc:alice123")
                coEvery { atProtoClient.gatewayAttemptUpgradeRecovery("did:plc:alice123") } returns Unit
                coEvery {
                    atProtoClient.gatewayStartScopeUpgrade(
                        requesting = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.toSet(),
                        expectedDid = "did:plc:alice123",
                    )
                } returns "https://api.catbird.blue/auth/upgrade?state=abc"

                val repo =
                    AuthRepository(
                        context = mockk<Context>(relaxed = true),
                        atProtoClient = atProtoClient,
                        sessionManager = mockk<SessionManager>(relaxed = true),
                        databaseProvider = mockk<DatabaseProvider>(relaxed = true),
                        gatewaySessionStore = gatewayStore,
                        accountManager = mockk<AccountManager>(relaxed = true),
                    )
                val field = AuthRepository::class.java.getDeclaredField("_authState")
                field.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (field.get(repo) as MutableStateFlow<AuthState>).value = AuthState.Authenticated("did:plc:alice123")

                val upgradeUrl = repo.requestPartridgeSpacesScopeUpgrade().getOrThrow()
                assertEquals("https://api.catbird.blue/auth/upgrade?state=abc", upgradeUrl)
                coVerify(exactly = 1) {
                    atProtoClient.gatewayStartScopeUpgrade(
                        requesting = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.toSet(),
                        expectedDid = "did:plc:alice123",
                    )
                }
            } finally {
                unmockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
            }
        }

    // -------------------------------------------------------------------------
    // 5. U3 `VirtualDevice.rpId` filtering (`passkey.catbird.blue`)
    // -------------------------------------------------------------------------

    @Test
    fun `filterPasskeyBundlesForRpId matches passkey catbird blue and excludes mismatched or null rpId`() {
        val bundles =
            listOf(
                PasskeyBundleView(
                    vdeviceId = byteArrayOf(1),
                    credentialId = byteArrayOf(10),
                    rpId = "passkey.catbird.blue",
                    createdAt = "2026-12-14T00:00:00Z",
                    lastUsedAt = null,
                ),
                PasskeyBundleView(
                    vdeviceId = byteArrayOf(2),
                    credentialId = byteArrayOf(20),
                    rpId = "PASSKEY.CATBIRD.BLUE",
                    createdAt = "2026-12-14T00:00:00Z",
                    lastUsedAt = null,
                ),
                PasskeyBundleView(
                    vdeviceId = byteArrayOf(3),
                    credentialId = byteArrayOf(30),
                    rpId = "other-client.example.com",
                    createdAt = "2026-12-14T00:00:00Z",
                    lastUsedAt = null,
                ),
                PasskeyBundleView(
                    vdeviceId = byteArrayOf(4),
                    credentialId = byteArrayOf(40),
                    rpId = null,
                    createdAt = "2026-12-14T00:00:00Z",
                    lastUsedAt = null,
                ),
            )
        val filtered = MlsSdkManager.filterPasskeyBundlesForRpId(bundles, LabyrinthPasskeyManager.RP_ID)
        assertEquals(2, filtered.size)
        assertTrue(filtered.all { it.rpId.equals("passkey.catbird.blue", ignoreCase = true) })
    }

    // -------------------------------------------------------------------------
    // 6. S4 `PlatformChangeEvent`, peer repin, and persistent banners
    // -------------------------------------------------------------------------

    @Test
    fun `PlatformChangeEvent handlers emit S4 alerts, inline notices, and peer repin clearing`() {
        val mockClient = mockk<CatbirdMlsClient>(relaxed = true)
        every { mockClient.proposePeerRepin("did:plc:bob456") } returns samplePeerRepinProposal()
        every { mockClient.repinPeer("did:plc:bob456", any()) } returns Unit
        val manager = createManager(mockClient)

        manager.dispatchChangeEventForTesting(
            PlatformChangeEvent.UnrecognizedOwnDeviceDetected(deviceId = "witness-dev-1", status = "witness_only"),
        )
        assertEquals(1, manager.ownDeviceSecurityAlertsFlow.value.size)
        assertEquals(
            OwnDeviceLifecycleState.WITNESS_ANOMALY,
            manager.ownDeviceSecurityAlertsFlow.value
                .first()
                .status,
        )
        assertNotNull(manager.witnessAnomalyFlow.value)

        manager.dispatchChangeEventForTesting(
            PlatformChangeEvent.UnexpectedOwnLeafAdded(conversationId = "convo-1", deviceId = "rogue-leaf-9"),
        )
        assertTrue(
            manager.conversationSecurityNoticesFlow.value["convo-1"]
                .orEmpty()
                .any { it.systemMessageType == MLS_SECURITY_UNEXPECTED_OWN_LEAF },
        )

        manager.dispatchChangeEventForTesting(
            PlatformChangeEvent.PeerDeviceAdded(
                conversationId = "convo-1",
                peerDid = "did:plc:bob456",
                deviceId = "bob-ipad",
            ),
        )
        assertTrue(
            manager.conversationSecurityNoticesFlow.value["convo-1"]
                .orEmpty()
                .any { it.systemMessageType == MLS_SECURITY_PEER_DEVICE_ADDED },
        )

        manager.dispatchChangeEventForTesting(PlatformChangeEvent.PeerIdentityKeyChanged(peerDid = "did:plc:bob456"))
        assertTrue("did:plc:bob456" in manager.peerRepinAlertsFlow.value)

        assertEquals("99999 88888 77777", manager.proposePeerRepin("did:plc:bob456").safetyNumber)
        manager.repinPeerHex("did:plc:bob456", "0102030405060708")
        verify(exactly = 1) {
            mockClient.repinPeer("did:plc:bob456", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        }
        assertFalse(
            "Peer repin alert must clear after repinPeer succeeds",
            "did:plc:bob456" in manager.peerRepinAlertsFlow.value,
        )
    }

    private fun samplePeerRepinProposal(): PeerRepinProposalInfo =
        PeerRepinProposalInfo(
            did = "did:plc:bob456",
            previousSeq = 4uL,
            oldSafetyNumber = "11111 22222 33333",
            offeredSeq = 1uL,
            offeredHeadHex = "0102030405060708",
            safetyNumber = "99999 88888 77777",
            eligibleAtMs = 1_800_000_000_000L,
            holdRemainingMs = 0L,
        )

    @Test
    fun `ConversationInboxContent renders non-dismissible S4 OwnDeviceSecurityBanner and pending approval gate`() {
        var reviewClicked = false
        val uiState =
            ConversationListUiState(
                isLoading = false,
                mlsEnabled = true,
                isCurrentDevicePendingApproval = true,
                ownDeviceSecurityAlerts =
                    listOf(
                        OwnDeviceSecurityAlert(
                            deviceId = "pds-orphan-1",
                            status = OwnDeviceLifecycleState.PDS_ONLY,
                            unrecognized = true,
                        ),
                    ),
                spacesStatus =
                    SpacesEligibilityStatus(
                        eligible = true,
                        blueskyDmsAvailable = true,
                        reason = SpacesUnavailableReason.Available,
                        userMessage = "Available",
                    ),
            )

        composeTestRule.setContent {
            MaterialTheme {
                ConversationInboxContent(
                    uiState = uiState,
                    onNewConversation = {},
                    onRequestsClick = {},
                    onRefresh = {},
                    onOpen = {},
                    onLongPress = {},
                    onOpenDeviceManagement = { reviewClicked = true },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("own_device_security_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_list_pending_approval_gate").assertIsDisplayed()
        // Non-dismissible: must not show a Dismiss action on the S4 security banner
        assertEquals(
            0,
            composeTestRule.onAllNodesWithText("Dismiss", ignoreCase = true).fetchSemanticsNodes().size,
        )
        composeTestRule.onNodeWithTag("review_and_revoke_devices_button").performClick()
        assertTrue(reviewClicked)
    }

    @Test
    fun `DeviceManagementScreen displays PDS_ONLY as revocable Unlinked record with Unrecognized badge`() {
        val mockClient = mockk<CatbirdMlsClient>(relaxed = true)
        val manager = createManager(mockClient)
        val labyrinthVm = LabyrinthViewModel(manager, mockk<AuthRepository>(relaxed = true), Dispatchers.Main.immediate)

        val pdsOnlyDevice =
            DeviceManagementDevice(
                deviceId = "orphan-pds-7",
                deviceName = "Unlinked Laptop",
                mlsDid = "did:plc:alice123#orphan-pds-7",
                registeredAt = "2026-12-14",
                isCurrentDevice = false,
                status = OwnDeviceLifecycleState.PDS_ONLY,
                unrecognized = true,
                canRevoke = true,
            )
        val gateway =
            object : DeviceManagementGateway {
                override val recoveryNoticeFlow = MutableStateFlow<PendingLabyrinthRecoveryNotice?>(null)

                override suspend fun listDevices() = Result.success(listOf(pdsOnlyDevice))

                override suspend fun approveDevice(deviceId: String) = Result.success(Unit)

                override suspend fun removeDevice(deviceId: String) = Result.success(null)

                override suspend fun generateReplacementRecoveryCode(): Result<PendingLabyrinthRecoveryNotice> =
                    Result.failure(UnsupportedOperationException())

                override suspend fun acknowledgeRecoveryNotice(expected: PendingLabyrinthRecoveryNotice) = Result.success(Unit)
            }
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
        composeTestRule.onNodeWithTag("own_device_security_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("unrecognized_device_badge_orphan-pds-7").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Unlinked record").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("remove_device_orphan-pds-7").performScrollTo().assertIsDisplayed()
    }
}

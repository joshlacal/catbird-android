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
import blue.catbird.data.auth.DelegatedQrLoginOutcome
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.DatabaseProvider
import blue.catbird.feature.auth.LoginContent
import blue.catbird.feature.auth.LoginUiState
import blue.catbird.feature.chat.ConversationInboxContent
import blue.catbird.feature.chat.ConversationListUiState
import blue.catbird.feature.settings.DeviceManagementDevice
import blue.catbird.feature.settings.DeviceManagementGateway
import blue.catbird.feature.settings.DeviceManagementScreen
import blue.catbird.feature.settings.DeviceManagementViewModel
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.navigation.Routes
import blue.catbird.petrel.auth.oauth.DeviceDelegationResponse
import blue.catbird.petrel.auth.oauth.OAuthDeviceDelegation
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
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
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
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class PartridgeHardeningAndQrLoginTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testWrappingKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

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
        val nowMs = java.time.Instant.parse("2026-12-14T12:00:00.000Z").toEpochMilli()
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
    fun `upfront OAuth scope string bundles Partridge scopes and requestPartridgeSpacesScopeUpgrade uses auth upgrade`() =
        runTest {
            val upfront = AuthRepository.buildUpfrontOAuthScopeString()
            assertTrue(upfront.contains("atproto"))
            assertTrue(upfront.contains("transition:generic"))
            assertTrue(upfront.contains("transition:chat.bsky"))
            assertTrue(upfront.contains("repo:blue.catbird.partridge.mailboxKeys"))
            assertTrue(upfront.contains("repo:blue.catbird.chat.device?action=create"))
            assertTrue(upfront.contains("repo:blue.catbird.chat.deviceRevocation?action=create"))
            assertTrue(upfront.contains("collection=blue.catbird.partridge.inviteLinkSecret"))
            assertTrue(upfront.contains("collection=blue.catbird.partridge.authorRedaction"))
            assertFalse("Upfront scopes must not retain retired blue.catbird.labyrinth.* NSIDs", upfront.contains("blue.catbird.labyrinth"))

            // Verify SpacesRequiredBanner renders Grant Permissions CTA for MissingOAuthScopes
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
                composeTestRule.onAllNodesWithText("sign out", substring = true, ignoreCase = true).fetchSemanticsNodes().size,
            )

            // Verify AuthRepository.requestPartridgeSpacesScopeUpgrade delegates to gatewayStartScopeUpgrade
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
                // Force authenticated state via reflection on private _authState for unit isolation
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
        val expectedProposal =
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
        every { mockClient.proposePeerRepin("did:plc:bob456") } returns expectedProposal
        every { mockClient.repinPeer("did:plc:bob456", any()) } returns Unit

        val manager = createManager(mockClient)

        manager.dispatchChangeEventForTesting(
            PlatformChangeEvent.UnrecognizedOwnDeviceDetected(
                deviceId = "witness-dev-1",
                status = "witness_only",
            ),
        )
        assertEquals(1, manager.ownDeviceSecurityAlertsFlow.value.size)
        assertEquals(OwnDeviceLifecycleState.WITNESS_ANOMALY, manager.ownDeviceSecurityAlertsFlow.value.first().status)
        assertNotNull(manager.witnessAnomalyFlow.value)

        manager.dispatchChangeEventForTesting(
            PlatformChangeEvent.UnexpectedOwnLeafAdded(
                conversationId = "convo-1",
                deviceId = "rogue-leaf-9",
            ),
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

        manager.dispatchChangeEventForTesting(
            PlatformChangeEvent.PeerIdentityKeyChanged(peerDid = "did:plc:bob456"),
        )
        assertTrue("did:plc:bob456" in manager.peerRepinAlertsFlow.value)

        val proposal = manager.proposePeerRepin("did:plc:bob456")
        assertEquals("99999 88888 77777", proposal.safetyNumber)

        manager.repinPeerHex("did:plc:bob456", "0102030405060708")
        verify(exactly = 1) {
            mockClient.repinPeer(
                "did:plc:bob456",
                byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            )
        }
        assertFalse("Peer repin alert must clear after repinPeer succeeds", "did:plc:bob456" in manager.peerRepinAlertsFlow.value)
    }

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
                override suspend fun acknowledgeRecoveryNotice(expected: PendingLabyrinthRecoveryNotice) =
                    Result.success(Unit)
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

    // -------------------------------------------------------------------------
    // 7. P2 `.well-known` AS Delegation Probe, Relay Client, QR Coordinator & Login UI
    // -------------------------------------------------------------------------

    @Test
    fun `probeDeviceDelegationSupport detects delegating AS and cleanly falls back on non-delegating PDS`() =
        runTest {
            val repo =
                AuthRepository(
                    context = mockk<Context>(relaxed = true),
                    atProtoClient = mockk<ATProtoClient>(relaxed = true),
                    sessionManager = mockk<SessionManager>(relaxed = true),
                    databaseProvider = mockk<DatabaseProvider>(relaxed = true),
                    gatewaySessionStore = mockk<AndroidGatewaySessionStore>(relaxed = true),
                    accountManager = mockk<AccountManager>(relaxed = true),
                )

            val delegatingFixtures =
                mapOf(
                    "https://swan.catbird.blue/.well-known/oauth-protected-resource" to
                        """{"resource":"https://swan.catbird.blue","authorization_servers":["https://swan.catbird.blue"]}""",
                    "https://swan.catbird.blue/.well-known/oauth-authorization-server" to
                        """{
                          "issuer":"https://swan.catbird.blue",
                          "authorization_endpoint":"https://swan.catbird.blue/oauth/authorize",
                          "token_endpoint":"https://swan.catbird.blue/oauth/token",
                          "pushed_authorization_request_endpoint":"https://swan.catbird.blue/oauth/par",
                          "atproto_device_delegation_endpoint":"https://swan.catbird.blue/oauth/device-delegation",
                          "response_types_supported":["code"],
                          "grant_types_supported":["authorization_code","refresh_token","${OAuthDeviceDelegation.GRANT_TYPE}"],
                          "code_challenge_methods_supported":["S256"],
                          "token_endpoint_auth_methods_supported":["none","private_key_jwt"],
                          "token_endpoint_auth_signing_alg_values_supported":["ES256"],
                          "scopes_supported":["atproto"],
                          "dpop_signing_alg_values_supported":["ES256"],
                          "authorization_response_iss_parameter_supported":true,
                          "require_pushed_authorization_requests":true,
                          "client_id_metadata_document_supported":true,
                          "require_request_uri_registration":true,
                          "protected_resources":["https://swan.catbird.blue"]
                        }""",
                )

            val supported =
                repo.probeDeviceDelegationSupport(
                    pdsUrlOrDid = "https://swan.catbird.blue",
                    fetchJson = { url -> delegatingFixtures[url] },
                )
            assertTrue(supported.supportsDeviceDelegation)
            assertEquals("https://swan.catbird.blue/oauth/device-delegation", supported.deviceDelegationEndpoint)

            val nonDelegatingFixtures =
                mapOf(
                    "https://bsky.social/.well-known/oauth-protected-resource" to
                        """{"resource":"https://bsky.social","authorization_servers":["https://bsky.social"]}""",
                    "https://bsky.social/.well-known/oauth-authorization-server" to
                        """{
                          "issuer":"https://bsky.social",
                          "authorization_endpoint":"https://bsky.social/oauth/authorize",
                          "token_endpoint":"https://bsky.social/oauth/token",
                          "pushed_authorization_request_endpoint":"https://bsky.social/oauth/par",
                          "response_types_supported":["code"],
                          "grant_types_supported":["authorization_code","refresh_token"],
                          "code_challenge_methods_supported":["S256"],
                          "token_endpoint_auth_methods_supported":["none","private_key_jwt"],
                          "token_endpoint_auth_signing_alg_values_supported":["ES256"],
                          "scopes_supported":["atproto"],
                          "dpop_signing_alg_values_supported":["ES256"],
                          "authorization_response_iss_parameter_supported":true,
                          "require_pushed_authorization_requests":true,
                          "client_id_metadata_document_supported":true,
                          "require_request_uri_registration":true,
                          "protected_resources":["https://bsky.social"]
                        }""",
                )
            val unsupported =
                repo.probeDeviceDelegationSupport(
                    pdsUrlOrDid = "https://bsky.social",
                    fetchJson = { url -> nonDelegatingFixtures[url] },
                )
            assertFalse(unsupported.supportsDeviceDelegation)
            assertNull(unsupported.deviceDelegationEndpoint)
        }

    @Test
    fun `OkHttpRendezvousRelayClient enforces zero auth headers, HTTPS, and ETag roundtrip`() =
        runTest {
            var storedPayload = ByteArray(0)
            var storedEtag = "\"1\""
            var deleted = false
            val seenAuthHeaders = mutableListOf<String?>()

            val mockOkHttp =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val req = chain.request()
                        seenAuthHeaders += req.header("Authorization")
                        seenAuthHeaders += req.header("Cookie")
                        when (req.method) {
                            "POST" -> {
                                val buf = Buffer()
                                req.body!!.writeTo(buf)
                                storedPayload = buf.readByteArray()
                                storedEtag = "\"1\""
                                Response
                                    .Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(201)
                                    .message("Created")
                                    .headers(
                                        Headers.headersOf(
                                            "ETag",
                                            "\"1\"",
                                            "X-Rendezvous-Expires-In",
                                            "180",
                                            "Location",
                                            "/rendezvous/chan43charsaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                                        ),
                                    ).body(
                                        """{"id":"chan43charsaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","url":"https://chat.catbird.blue/rendezvous/chan43charsaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","expires_in":180,"etag":"\"1\""}"""
                                            .toResponseBody("application/json".toMediaType()),
                                    ).build()
                            }
                            "GET" -> {
                                if (deleted) {
                                    Response
                                        .Builder()
                                        .request(req)
                                        .protocol(Protocol.HTTP_1_1)
                                        .code(404)
                                        .message("Not Found")
                                        .body(ByteArray(0).toResponseBody(null))
                                        .build()
                                } else if (req.header("If-None-Match") == storedEtag) {
                                    Response
                                        .Builder()
                                        .request(req)
                                        .protocol(Protocol.HTTP_1_1)
                                        .code(304)
                                        .message("Not Modified")
                                        .headers(Headers.headersOf("ETag", storedEtag))
                                        .body(ByteArray(0).toResponseBody(null))
                                        .build()
                                } else {
                                    Response
                                        .Builder()
                                        .request(req)
                                        .protocol(Protocol.HTTP_1_1)
                                        .code(200)
                                        .message("OK")
                                        .headers(Headers.headersOf("ETag", storedEtag, "X-Rendezvous-Expires-In", "170"))
                                        .body(storedPayload.toResponseBody("application/octet-stream".toMediaType()))
                                        .build()
                                }
                            }
                            "PUT" -> {
                                val buf = Buffer()
                                req.body!!.writeTo(buf)
                                storedPayload = buf.readByteArray()
                                storedEtag = "\"2\""
                                Response
                                    .Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .headers(Headers.headersOf("ETag", "\"2\"", "X-Rendezvous-Expires-In", "160"))
                                    .body("""{"etag":"\"2\"","expires_in":160}""".toResponseBody("application/json".toMediaType()))
                                    .build()
                            }
                            "DELETE" -> {
                                deleted = true
                                Response
                                    .Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(204)
                                    .message("No Content")
                                    .body(ByteArray(0).toResponseBody(null))
                                    .build()
                            }
                            else -> error("Unexpected method ${req.method}")
                        }
                    }.build()

            val client = OkHttpRendezvousRelayClient(mockOkHttp)
            val created = client.createChannel("https://chat.catbird.blue", byteArrayOf(1, 2, 3, 4))
            assertEquals("\"1\"", created.etag)
            assertEquals(RendezvousPollResult.NotModified, client.getChannel(created.channelUrl, ifNoneMatch = "\"1\""))

            val updated = client.updateChannel(created.channelUrl, byteArrayOf(9, 8, 7), ifMatch = "\"1\"")
            assertEquals("\"2\"", updated.etag)
            val fetched = client.getChannel(created.channelUrl, ifNoneMatch = "\"1\"") as RendezvousPollResult.Payload
            assertArrayEquals(byteArrayOf(9, 8, 7), fetched.bytes)
            assertEquals("\"2\"", fetched.etag)

            assertTrue(client.deleteChannel(created.channelUrl))
            assertEquals(RendezvousPollResult.NotFound, client.getChannel(created.channelUrl))
            assertTrue("Relay client must never attach auth or cookie headers", seenAuthHeaders.all { it == null })

            // Non-HTTPS rejected
            assertTrue(runCatching { client.createChannel("http://evil.example", byteArrayOf(1)) }.isFailure)
            // Oversized (>16 KiB) rejected
            assertTrue(runCatching { client.createChannel("https://chat.catbird.blue", ByteArray(16 * 1024 + 1)) }.isFailure)
        }

    @Test
    fun `QrRendezvousCoordinator enforces biometric and check-code gates and supports delegation plus OAuth fallback`() =
        runTest {
            val relay = InMemoryRelayTransport()
            val sdkManager = mockk<MlsSdkManager>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val coordinator = QrRendezvousCoordinator(sdkManager, authRepository, relay)

            val jkt = "0123456789abcdef0123456789abcdef0123456789a"
            val qrJson = """{"v":1,"r":"https://chat.catbird.blue/rendezvous/ch-1","k":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}"""
            val created = relay.createChannel("https://chat.catbird.blue", byteArrayOf(11, 22))
            val actualQrJson = """{"v":1,"r":"${created.channelUrl}","k":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}"""

            every { sdkManager.parseQrRendezvous(actualQrJson) } returns
                QrRendezvousQrPayload(v = 1u, r = created.channelUrl, k = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")

            val mockResponder = mockk<QrRendezvousResponderHandle>(relaxed = true)
            every { mockResponder.kemAcceptBytes() } returns byteArrayOf(33, 44)
            every { mockResponder.deviceLabel() } returns "Pixel 9 (Android)"
            every { mockResponder.requestedJkt() } returns jkt
            every { mockResponder.checkCode() } returns "47"
            every { mockResponder.sealConfirmedHandoff("47", any()) } returns byteArrayOf(55, 66)
            every { sdkManager.acceptQrRendezvousOffer(actualQrJson, any()) } returns mockResponder

            // 1. Responder prepares approval (writes stage 2, ZERO secrets)
            val session = coordinator.prepareResponderApproval(actualQrJson).getOrThrow()
            assertEquals("Pixel 9 (Android)", session.deviceLabel)
            assertEquals("47", session.expectedCheckCode)
            assertEquals("\"2\"", relay.currentEtag(created.channelUrl))

            // 2. Biometric failure aborts and DELETES channel without requesting delegation or sealing secrets
            val bioFail =
                coordinator.confirmResponderApproval(
                    session = session,
                    enteredCheckCode = "47",
                    biometricVerified = false,
                )
            assertTrue(bioFail.isFailure)
            assertTrue(bioFail.exceptionOrNull() is SecurityException)
            assertTrue("Channel must be deleted on biometric abort", relay.isDeleted(created.channelUrl))
            coVerify(exactly = 0) { authRepository.requestDeviceDelegationForQr(any(), any(), any(), any()) }
            verify(exactly = 0) { mockResponder.sealConfirmedHandoff(any(), any()) }

            // 3. Check-code mismatch aborts and DELETES channel without requesting delegation or sealing secrets
            val ch2 = relay.createChannel("https://chat.catbird.blue", byteArrayOf(11, 22))
            val qr2 = """{"v":1,"r":"${ch2.channelUrl}","k":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}"""
            every { sdkManager.parseQrRendezvous(qr2) } returns
                QrRendezvousQrPayload(v = 1u, r = ch2.channelUrl, k = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
            every { sdkManager.acceptQrRendezvousOffer(qr2, any()) } returns mockResponder
            val session2 = coordinator.prepareResponderApproval(qr2).getOrThrow()
            val mismatch =
                coordinator.confirmResponderApproval(
                    session = session2,
                    enteredCheckCode = "99",
                    biometricVerified = true,
                )
            assertTrue(mismatch.isFailure)
            assertTrue("Channel must be deleted on check-code mismatch", relay.isDeleted(ch2.channelUrl))
            coVerify(exactly = 0) { authRepository.requestDeviceDelegationForQr(any(), any(), any(), any()) }
            verify(exactly = 0) { mockResponder.sealConfirmedHandoff(any(), any()) }

            // 4. Biometric OK + matching check code + delegating AS -> seals & posts stage 3 with delegated code
            val ch3 = relay.createChannel("https://chat.catbird.blue", byteArrayOf(11, 22))
            val qr3 = """{"v":1,"r":"${ch3.channelUrl}","k":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}"""
            every { sdkManager.parseQrRendezvous(qr3) } returns
                QrRendezvousQrPayload(v = 1u, r = ch3.channelUrl, k = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
            every { sdkManager.acceptQrRendezvousOffer(qr3, any()) } returns mockResponder
            every { authRepository.currentAuthenticatedDidOrNull() } returns "did:plc:alice123"
            coEvery { authRepository.requestDeviceDelegationForQr(jkt, "Pixel 9 (Android)", any(), any()) } returns
                Result.success(
                    DeviceDelegationResponse(
                        code = "delegated-code-xyz",
                        expires_in = 60,
                        scope = AuthRepository.buildUpfrontOAuthScopeString(),
                        jkt = jkt,
                        issuer = "https://swan.catbird.blue",
                        token_endpoint = "https://swan.catbird.blue/oauth/token",
                    ),
                )
            val session3 = coordinator.prepareResponderApproval(qr3).getOrThrow()
            val delegatedOutcome =
                coordinator.confirmResponderApproval(
                    session = session3,
                    enteredCheckCode = "47",
                    biometricVerified = true,
                ).getOrThrow()
            assertTrue(delegatedOutcome.delegatedOAuth)
            assertEquals("did:plc:alice123", delegatedOutcome.targetDid)
            assertEquals("\"3\"", relay.currentEtag(ch3.channelUrl))
            verify(exactly = 1) { mockResponder.sealConfirmedHandoff("47", match { it.delegatedAuthCode == "delegated-code-xyz" }) }

            // 5. Non-delegating PDS fallback (requestDeviceDelegationForQr returns null) -> seals bundle cleanly with null code
            val ch4 = relay.createChannel("https://chat.catbird.blue", byteArrayOf(11, 22))
            val qr4 = """{"v":1,"r":"${ch4.channelUrl}","k":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}"""
            every { sdkManager.parseQrRendezvous(qr4) } returns
                QrRendezvousQrPayload(v = 1u, r = ch4.channelUrl, k = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
            every { sdkManager.acceptQrRendezvousOffer(qr4, any()) } returns mockResponder
            coEvery { authRepository.requestDeviceDelegationForQr(jkt, "Pixel 9 (Android)", any(), any()) } returns
                Result.success(null)
            val session4 = coordinator.prepareResponderApproval(qr4).getOrThrow()
            val fallbackOutcome =
                coordinator.confirmResponderApproval(
                    session = session4,
                    enteredCheckCode = "47",
                    biometricVerified = true,
                ).getOrThrow()
            assertFalse(fallbackOutcome.delegatedOAuth)
            assertEquals("\"3\"", relay.currentEtag(ch4.channelUrl))
            verify(exactly = 1) { mockResponder.sealConfirmedHandoff("47", match { it.delegatedAuthCode == null && it.did == "did:plc:alice123" }) }

            // Silence unused local warning for sample qrJson
            assertTrue(qrJson.contains("\"v\":1"))

            // 6. AuthRepository.completeDelegatedQrLogin falls back cleanly when AS did not delegate
            val realAuthRepo =
                AuthRepository(
                    context = mockk<Context>(relaxed = true),
                    atProtoClient = mockk<ATProtoClient>(relaxed = true),
                    sessionManager = mockk<SessionManager>(relaxed = true),
                    databaseProvider = mockk<DatabaseProvider>(relaxed = true),
                    gatewaySessionStore = mockk<AndroidGatewaySessionStore>(relaxed = true),
                    accountManager = mockk<AccountManager>(relaxed = true),
                )
            val fallbackBundle =
                RendezvousHandoffBundle(
                    v = 1u,
                    did = "did:plc:alice123",
                    issuer = null,
                    tokenEndpoint = null,
                    delegatedAuthCode = null,
                    scope = null,
                    appHandoff =
                        PartridgeAppHandoff(
                            partridgeEpochRoot = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                            siblingApproveSig = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB",
                            siblingLeafCertJson = """{"deviceId":"new-dev-1"}""",
                        ),
                )
            val ephKey = blue.catbird.petrel.auth.oauth.EphemeralDpopKey.generate()
            val loginOutcome = realAuthRepo.completeDelegatedQrLogin(fallbackBundle, ephKey).getOrThrow()
            assertTrue(
                "Expected RequiresStandardOAuthFallback when delegatedAuthCode is absent",
                loginOutcome is DelegatedQrLoginOutcome.RequiresStandardOAuthFallback,
            )
            val fallbackData = loginOutcome as DelegatedQrLoginOutcome.RequiresStandardOAuthFallback
            assertEquals("did:plc:alice123", fallbackData.did)
            assertEquals("""{"deviceId":"new-dev-1"}""", fallbackData.pendingAppHandoff?.siblingLeafCertJson)
        }

    @Test
    fun `LoginContent shows Sign in with QR Code button and renders 2-digit check code dialog`() {
        var qrClicked = false
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState =
                        LoginUiState(
                            showQrLoginDialog = true,
                            qrLoginState =
                                InitiatorQrState.ShowingCheckCode(
                                    checkCode = "47",
                                    channelUrl = "https://chat.catbird.blue/rendezvous/abc",
                                ),
                        ),
                    onSubmit = {},
                    onStartQrLogin = { qrClicked = true },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("login_qr_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("login_qr_check_code").assertIsDisplayed()
        composeTestRule.onNodeWithText("47").assertIsDisplayed()
        assertFalse(qrClicked)
    }

    private class InMemoryRelayTransport : RendezvousRelayTransport {
        private data class Entry(
            var bytes: ByteArray,
            var seq: Int,
        )

        private val channels = ConcurrentHashMap<String, Entry>()
        private var counter = 0

        override suspend fun createChannel(
            relayBaseUrl: String,
            offerBytes: ByteArray,
        ): RendezvousChannelCreated {
            counter += 1
            val id = "test-channel-$counter"
            val url = "${relayBaseUrl.trimEnd('/')}/rendezvous/$id"
            channels[url] = Entry(offerBytes.copyOf(), 1)
            return RendezvousChannelCreated(id = id, channelUrl = url, etag = "\"1\"", expiresInSeconds = 180L)
        }

        override suspend fun getChannel(
            channelUrl: String,
            ifNoneMatch: String?,
        ): RendezvousPollResult {
            val entry = channels[channelUrl] ?: return RendezvousPollResult.NotFound
            val etag = "\"${entry.seq}\""
            if (ifNoneMatch == etag) return RendezvousPollResult.NotModified
            return RendezvousPollResult.Payload(entry.bytes.copyOf(), etag, 170L)
        }

        override suspend fun updateChannel(
            channelUrl: String,
            payloadBytes: ByteArray,
            ifMatch: String,
        ): RendezvousUpdateResult {
            val entry = channels[channelUrl] ?: error("Channel not found")
            require("\"${entry.seq}\"" == ifMatch) { "ETag mismatch" }
            entry.bytes = payloadBytes.copyOf()
            entry.seq += 1
            return RendezvousUpdateResult("\"${entry.seq}\"", 160L)
        }

        override suspend fun deleteChannel(channelUrl: String): Boolean = channels.remove(channelUrl) != null

        fun currentEtag(channelUrl: String): String? = channels[channelUrl]?.let { "\"${it.seq}\"" }

        fun isDeleted(channelUrl: String): Boolean = !channels.containsKey(channelUrl)
    }
}

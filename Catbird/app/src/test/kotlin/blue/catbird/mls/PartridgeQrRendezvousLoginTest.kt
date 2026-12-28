package blue.catbird.mls

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.QrPartridgeHandoffOutcome
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.DatabaseProvider
import blue.catbird.feature.auth.LoginContent
import blue.catbird.feature.auth.LoginUiState
import blue.catbird.feature.settings.QrCodeScannerDialog
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class PartridgeQrRendezvousLoginTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testWrappingKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun createRealMlsManager(
        mockClient: CatbirdMlsClient?,
        mlsOptIn: Boolean = true,
        eligible: Boolean = true,
    ): MlsSdkManager {
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("qr-files-${System.nanoTime()}"),
                databasesDir = tempFolder.newFolder("qr-dbs-${System.nanoTime()}"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { mlsOptIn },
            )
        if (mockClient != null) {
            every { mockClient.labyrinthStatus() } returns
                LabyrinthBackupStatus(
                    backupEnabled = true,
                    mailboxSpaceUri = "at:space/did:plc:alice123/blue.catbird.partridge.mailbox/self",
                    hasRecoveryCode = false,
                    hasPasskeyPrf = false,
                    recoveryNeedsAttention = false,
                    epochSeq = 7uL,
                    activeDeviceIds = listOf("self-dev"),
                    recoveryMethodStale = false,
                    rotationExclusions = emptyList(),
                    pendingDirectoryEpoch = null,
                    directoryPublicationStalled = false,
                    directoryPublicationRetryCount = 0uL,
                    directoryPublicationError = null,
                )
            manager.setActiveClientForTesting(mockClient, "did:plc:alice123", eligible = eligible)
        }
        return manager
    }

    @Test
    fun `generateBindingNonceBase64Url produces unique 32-byte unpadded base64url nonces`() {
        val nonceA = QrRendezvousCoordinator.generateBindingNonceBase64Url()
        val nonceB = QrRendezvousCoordinator.generateBindingNonceBase64Url()
        assertEquals(43, nonceA.length)
        assertFalse(nonceA.contains('='))
        val decoded =
            java.util.Base64
                .getUrlDecoder()
                .decode(nonceA)
        assertEquals(32, decoded.size)
        assertTrue("Binding nonces must be random per session", nonceA != nonceB)
    }

    @Test
    fun `OkHttpRendezvousRelayClient enforces zero auth headers, HTTPS, and ETag roundtrip`() =
        runTest {
            val seenAuthHeaders = mutableListOf<String?>()
            val client = OkHttpRendezvousRelayClient(buildMockRelayOkHttpClient(seenAuthHeaders))

            val created = client.createChannel("https://chat.catbird.blue", byteArrayOf(1, 2, 3, 4))
            assertEquals("\"1\"", created.etag)
            assertEquals(
                RendezvousPollResult.NotModified,
                client.getChannel(created.channelUrl, ifNoneMatch = "\"1\""),
            )

            val updated = client.updateChannel(created.channelUrl, byteArrayOf(9, 8, 7), ifMatch = "\"1\"")
            assertEquals("\"2\"", updated.etag)
            val fetched =
                client.getChannel(created.channelUrl, ifNoneMatch = "\"1\"") as RendezvousPollResult.Payload
            assertArrayEquals(byteArrayOf(9, 8, 7), fetched.bytes)
            assertEquals("\"2\"", fetched.etag)

            assertTrue(client.deleteChannel(created.channelUrl))
            assertEquals(RendezvousPollResult.NotFound, client.getChannel(created.channelUrl))
            assertTrue(
                "Relay client must never attach auth or cookie headers",
                seenAuthHeaders.all { it == null },
            )

            // Non-HTTPS rejected
            assertTrue(runCatching { client.createChannel("http://evil.example", byteArrayOf(1)) }.isFailure)
            // Oversized (>16 KiB) rejected
            assertTrue(
                runCatching {
                    client.createChannel("https://chat.catbird.blue", ByteArray(16 * 1024 + 1))
                }.isFailure,
            )
        }

    @Test
    fun `QrRendezvousCoordinator aborts and deletes channel on biometric failure or check-code mismatch`() =
        runTest {
            val relay = InMemoryRelayTransport()
            val sdkManager = mockk<MlsSdkManager>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val coordinator = QrRendezvousCoordinator(sdkManager, authRepository, relay)
            val mockResponder = createMockResponder()

            // 1. Responder prepares approval (writes stage 2, ZERO secrets)
            val ch1 = createStubbedChannel(relay, sdkManager, mockResponder)
            val session1 = coordinator.prepareResponderApproval(ch1.second).getOrThrow()
            assertEquals("Pixel 9 (Android)", session1.deviceLabel)
            assertEquals("47", session1.expectedCheckCode)
            assertEquals("\"2\"", relay.currentEtag(ch1.first))

            // 2. Biometric failure aborts and DELETES channel without sealing secrets
            val bioFail =
                coordinator.confirmResponderApproval(
                    session = session1,
                    enteredCheckCode = "47",
                    biometricVerified = false,
                )
            assertTrue(bioFail.isFailure)
            assertTrue(bioFail.exceptionOrNull() is SecurityException)
            assertTrue("Channel must be deleted on biometric abort", relay.isDeleted(ch1.first))
            verify(exactly = 0) { mockResponder.sealConfirmedHandoff(any(), any()) }

            // 3. Check-code mismatch aborts and DELETES channel without sealing secrets
            val ch2 = createStubbedChannel(relay, sdkManager, mockResponder)
            val session2 = coordinator.prepareResponderApproval(ch2.second).getOrThrow()
            val mismatch =
                coordinator.confirmResponderApproval(
                    session = session2,
                    enteredCheckCode = "99",
                    biometricVerified = true,
                )
            assertTrue(mismatch.isFailure)
            assertTrue("Channel must be deleted on check-code mismatch", relay.isDeleted(ch2.first))
            verify(exactly = 0) { mockResponder.sealConfirmedHandoff(any(), any()) }
        }

    @Test
    fun `QrRendezvousCoordinator seals Partridge handoff without AS delegation`() =
        runTest {
            val relay = InMemoryRelayTransport()
            val sdkManager = mockk<MlsSdkManager>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val coordinator = QrRendezvousCoordinator(sdkManager, authRepository, relay)
            val mockResponder = createMockResponder()
            val (channelUrl, qrJson) = createStubbedChannel(relay, sdkManager, mockResponder)
            every { authRepository.currentAuthenticatedDidOrNull() } returns "did:plc:alice123"
            val sampleHandoff = samplePartridgeHandoff()

            val session = coordinator.prepareResponderApproval(qrJson).getOrThrow()
            val approvedOutcome =
                coordinator
                    .confirmResponderApproval(
                        session = session,
                        enteredCheckCode = "47",
                        biometricVerified = true,
                        appHandoffProvider = { sampleHandoff },
                    ).getOrThrow()
            assertTrue(approvedOutcome.includedPartridgeHandoff)
            assertEquals("did:plc:alice123", approvedOutcome.targetDid)
            assertEquals("\"3\"", relay.currentEtag(channelUrl))
            verify(exactly = 1) {
                mockResponder.sealConfirmedHandoff(
                    "47",
                    match {
                        it.delegatedAuthCode == null &&
                            it.issuer == null &&
                            it.tokenEndpoint == null &&
                            it.did == "did:plc:alice123" &&
                            it.appHandoff == sampleHandoff
                    },
                )
            }
        }

    @Test
    fun `AuthRepository stageQrPartridgeHandoff caches handoff and routes to standard OAuth when signed out`() =
        runTest {
            val sampleHandoff = samplePartridgeHandoff()
            val realAuthRepo =
                AuthRepository(
                    context = mockk<Context>(relaxed = true),
                    atProtoClient = mockk<ATProtoClient>(relaxed = true),
                    sessionManager = mockk<SessionManager>(relaxed = true),
                    databaseProvider = mockk<DatabaseProvider>(relaxed = true),
                    gatewaySessionStore = mockk<AndroidGatewaySessionStore>(relaxed = true),
                    accountManager = mockk<AccountManager>(relaxed = true),
                )
            val handoffBundle =
                RendezvousHandoffBundle(
                    v = 1u,
                    did = "did:plc:alice123",
                    issuer = null,
                    tokenEndpoint = null,
                    delegatedAuthCode = null,
                    scope = null,
                    appHandoff = sampleHandoff,
                )
            val handoffOutcome = realAuthRepo.stageQrPartridgeHandoff(handoffBundle).getOrThrow()
            assertTrue(
                "Expected RequiresStandardOAuth when signed out",
                handoffOutcome is QrPartridgeHandoffOutcome.RequiresStandardOAuth,
            )
            val staged = handoffOutcome as QrPartridgeHandoffOutcome.RequiresStandardOAuth
            assertEquals("did:plc:alice123", staged.did)
            assertEquals("""{"deviceId":"new-dev-1"}""", staged.pendingAppHandoff?.siblingLeafCertJson)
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

    @Test
    fun `LabyrinthViewModel confirmPendingQrApproval sends Partridge handoff when MLS is active`() =
        runTest {
            val relay = InMemoryRelayTransport()
            val mockClient = mockk<CatbirdMlsClient>(relaxed = true)
            val approvalCertJson =
                """{"approverDeviceId":"self-dev","signature":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"}"""
            every { mockClient.issuedSiblingLeafApproval(any()) } returns null
            every { mockClient.signSiblingLeafApproval(any(), any(), any()) } returns approvalCertJson

            val sdkManager = createRealMlsManager(mockClient, mlsOptIn = true, eligible = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            every { authRepository.currentAuthenticatedDidOrNull() } returns "did:plc:alice123"

            val mockResponder = createMockResponder()
            val (channelUrl, qrJson) = createStubbedChannelForRealManager(relay, mockResponder)
            val spiedSdk = io.mockk.spyk(sdkManager)
            every { spiedSdk.parseQrRendezvous(qrJson) } returns
                QrRendezvousQrPayload(v = 1u, r = channelUrl, k = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
            every { spiedSdk.acceptQrRendezvousOffer(qrJson, any()) } returns mockResponder

            val wiredCoordinator = QrRendezvousCoordinator(spiedSdk, authRepository, relay)
            val viewModel =
                LabyrinthViewModel(
                    sdkManager = spiedSdk,
                    authRepository = authRepository,
                    ioDispatcher = Dispatchers.Unconfined,
                    qrCoordinator = wiredCoordinator,
                )

            viewModel.handleScannedQrOnTrustedDevice(qrJson)
            assertNotNull(viewModel.feedback.value.pendingQrApproval)

            var approvedCallbackInvoked = false
            viewModel.confirmPendingQrApproval(
                enteredCheckCode = "47",
                biometricVerified = true,
                onApproved = { approvedCallbackInvoked = true },
            )

            assertTrue(approvedCallbackInvoked)
            assertEquals(
                "Approved Pixel 9 (Android). Encrypted chat handoff sent.",
                viewModel.feedback.value.statusBanner,
            )
            assertEquals("\"3\"", relay.currentEtag(channelUrl))
            verify(exactly = 1) {
                mockResponder.sealConfirmedHandoff(
                    "47",
                    match {
                        it.delegatedAuthCode == null &&
                            it.did == "did:plc:alice123" &&
                            it.appHandoff != null &&
                            it.appHandoff?.siblingLeafCertJson == approvalCertJson
                    },
                )
            }
        }

    @Test
    fun `LabyrinthViewModel confirmPendingQrApproval degrades cleanly when MLS is inactive`() =
        runTest {
            val relay = InMemoryRelayTransport()
            val sdkManager = createRealMlsManager(mockClient = null, mlsOptIn = false, eligible = false)
            val spiedSdk = io.mockk.spyk(sdkManager)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            every { authRepository.currentAuthenticatedDidOrNull() } returns "did:plc:alice123"

            val mockResponder = createMockResponder()
            val (channelUrl, qrJson) = createStubbedChannelForRealManager(relay, mockResponder)
            every { spiedSdk.parseQrRendezvous(qrJson) } returns
                QrRendezvousQrPayload(v = 1u, r = channelUrl, k = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
            every { spiedSdk.acceptQrRendezvousOffer(qrJson, any()) } returns mockResponder

            val wiredCoordinator = QrRendezvousCoordinator(spiedSdk, authRepository, relay)
            val viewModel =
                LabyrinthViewModel(
                    sdkManager = spiedSdk,
                    authRepository = authRepository,
                    ioDispatcher = Dispatchers.Unconfined,
                    qrCoordinator = wiredCoordinator,
                )

            viewModel.handleScannedQrOnTrustedDevice(qrJson)
            viewModel.confirmPendingQrApproval(enteredCheckCode = "47", biometricVerified = true)

            assertEquals(
                "Approved Pixel 9 (Android). Continue browser sign-in on your new device " +
                    "(encrypted chat handoff not included).",
                viewModel.feedback.value.statusBanner,
            )
            assertEquals("\"3\"", relay.currentEtag(channelUrl))
            verify(exactly = 1) {
                mockResponder.sealConfirmedHandoff(
                    "47",
                    match {
                        it.delegatedAuthCode == null &&
                            it.did == "did:plc:alice123" &&
                            it.appHandoff == null
                    },
                )
            }
        }

    @Test
    fun `QrRendezvousCoordinator propagates hasPendingPartridgeHandoff on ContinueWithStandardOAuth`() =
        runTest {
            suspend fun runWithHandoff(handoff: PartridgeAppHandoff?): InitiatorQrState.ContinueWithStandardOAuth {
                val relay = InMemoryRelayTransport()
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val authRepository = mockk<AuthRepository>(relaxed = true)
                val initiator = mockk<QrRendezvousInitiatorHandle>(relaxed = true)
                every { initiator.offerBytes() } returns byteArrayOf(1, 2)
                every { initiator.qrPayloadJson(any()) } returns """{"v":1,"r":"https://chat.catbird.blue/rendezvous/test","k":"abc"}"""
                every { initiator.acceptKemReply(any()) } returns "47"
                val bundle =
                    RendezvousHandoffBundle(
                        v = 1u,
                        did = "did:plc:alice123",
                        issuer = null,
                        tokenEndpoint = null,
                        delegatedAuthCode = null,
                        scope = null,
                        appHandoff = handoff,
                    )
                every { initiator.finishHandoff(any()) } returns bundle
                every { sdkManager.startQrRendezvousInitiator(any(), any(), any()) } returns initiator
                coEvery { authRepository.stageQrPartridgeHandoff(bundle) } returns
                    Result.success(
                        QrPartridgeHandoffOutcome.RequiresStandardOAuth(
                            did = "did:plc:alice123",
                            pendingAppHandoff = handoff,
                        ),
                    )

                val coordinator = QrRendezvousCoordinator(sdkManager, authRepository, relay)
                val states = mutableListOf<InitiatorQrState>()
                coordinator.runInitiatorSession(
                    relayBaseUrl = "https://chat.catbird.blue",
                    pollIntervalMs = 5L,
                    maxPollDurationMs = 5_000L,
                ) { state ->
                    states += state
                    when (state) {
                        is InitiatorQrState.ShowingQr -> {
                            relay.advanceForTest(state.channelUrl, byteArrayOf(3, 4))
                        }
                        is InitiatorQrState.ShowingCheckCode -> {
                            relay.advanceForTest(state.channelUrl, byteArrayOf(5, 6))
                        }
                        else -> Unit
                    }
                }
                return states.filterIsInstance<InitiatorQrState.ContinueWithStandardOAuth>().single()
            }

            val withHandoff = runWithHandoff(samplePartridgeHandoff())
            assertEquals("did:plc:alice123", withHandoff.did)
            assertTrue(withHandoff.hasPendingPartridgeHandoff)

            val withoutHandoff = runWithHandoff(null)
            assertEquals("did:plc:alice123", withoutHandoff.did)
            assertFalse(withoutHandoff.hasPendingPartridgeHandoff)
        }

    @Test
    fun `AuthRepository applyPendingQrAppHandoffIfMatched stores proof after OAuth and handles failure non-fatally`() =
        runTest {
            val sampleHandoff = samplePartridgeHandoff()
            val mockMls = mockk<MlsSdkManager>(relaxed = true)
            val realAuthRepo =
                AuthRepository(
                    context = mockk<Context>(relaxed = true),
                    atProtoClient = mockk<ATProtoClient>(relaxed = true),
                    sessionManager = mockk<SessionManager>(relaxed = true),
                    databaseProvider = mockk<DatabaseProvider>(relaxed = true),
                    gatewaySessionStore = mockk<AndroidGatewaySessionStore>(relaxed = true),
                    accountManager = mockk<AccountManager>(relaxed = true),
                ).apply {
                    mlsSdkManagerOverrideForTesting = mockMls
                }
            val bundle =
                RendezvousHandoffBundle(
                    v = 1u,
                    did = "did:plc:alice123",
                    issuer = null,
                    tokenEndpoint = null,
                    delegatedAuthCode = null,
                    scope = null,
                    appHandoff = sampleHandoff,
                )
            realAuthRepo.stageQrPartridgeHandoff(bundle).getOrThrow()

            // Non-matching account leaves staged proof untouched
            assertFalse(realAuthRepo.applyPendingQrAppHandoffIfMatched("did:plc:other999"))
            verify(exactly = 0) { mockMls.storeOwnAdmissionProof(any()) }

            // Non-fatal failure does not throw and keeps proof for retry
            every { mockMls.storeOwnAdmissionProof(any()) } throws IllegalStateException("MLS not ready")
            assertFalse(realAuthRepo.applyPendingQrAppHandoffIfMatched("did:plc:alice123"))

            // Subsequent call succeeds and clears pending handoff
            every { mockMls.storeOwnAdmissionProof(any()) } returns Unit
            assertTrue(realAuthRepo.applyPendingQrAppHandoffIfMatched("did:plc:alice123"))
            verify(exactly = 2) { mockMls.storeOwnAdmissionProof("""{"deviceId":"new-dev-1"}""") }
            assertFalse(realAuthRepo.applyPendingQrAppHandoffIfMatched("did:plc:alice123"))
        }

    @Test
    fun `QrLoginDialog renders truthful copy for ContinueWithStandardOAuth with and without handoff`() {
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState =
                        LoginUiState(
                            showQrLoginDialog = true,
                            qrLoginState =
                                InitiatorQrState.ContinueWithStandardOAuth(
                                    did = "did:plc:alice123",
                                    hasPendingPartridgeHandoff = true,
                                ),
                        ),
                    onSubmit = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText("Continuing to sign in with encrypted chat linking ready…")
            .assertIsDisplayed()
    }

    @Test
    fun `QrLoginDialog omits encrypted linking copy when ContinueWithStandardOAuth has no handoff`() {
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState =
                        LoginUiState(
                            showQrLoginDialog = true,
                            qrLoginState =
                                InitiatorQrState.ContinueWithStandardOAuth(
                                    did = "did:plc:alice123",
                                    hasPendingPartridgeHandoff = false,
                                ),
                        ),
                    onSubmit = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText("Continuing to browser sign-in without an encrypted chat handoff bundle…")
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Continuing to sign in with encrypted chat linking ready…")
            .assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `QrLoginDialog scrolls cleanly without clipping on compact viewport and 2x font scale`() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 2.0f)) {
                MaterialTheme {
                    LoginContent(
                        uiState =
                            LoginUiState(
                                showQrLoginDialog = true,
                                qrLoginState =
                                    InitiatorQrState.ShowingQr(
                                        qrJson = """{"v":1,"r":"https://chat.catbird.blue/rendezvous/abc","k":"def"}""",
                                        channelUrl = "https://chat.catbird.blue/rendezvous/abc",
                                        expiresInSeconds = 180L,
                                    ),
                            ),
                        onSubmit = {},
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("login_qr_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("login_qr_image").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("login_qr_cancel_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun `QrCodeScannerDialog keeps pinned footer visible and body scrollable in landscape with 2x font scale and IME constraint`() {
        var submittedPayload: String? = null
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 2.0f)) {
                MaterialTheme {
                    Box(modifier = Modifier.size(width = 640.dp, height = 300.dp)) {
                        QrCodeScannerDialog(
                            encryptedHandoffReady = true,
                            onScanned = { submittedPayload = it },
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("qr_scanner_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("qr_scanner_handoff_indicator").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Encrypted chat handoff ready. Your new device will receive encrypted chat access after approval.")
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("qr_scanner_pick_photo_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("qr_scanner_manual_input").performScrollTo().performTextInput("catbird-pair://v1?s=aabbccdd&c=123456")
        composeTestRule
            .onNodeWithTag("qr_scanner_submit_manual_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals("catbird-pair://v1?s=aabbccdd&c=123456", submittedPayload)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `QrCodeScannerDialog shows standard browser sign-in indicator when MLS handoff is off`() {
        composeTestRule.setContent {
            MaterialTheme {
                QrCodeScannerDialog(
                    encryptedHandoffReady = false,
                    onScanned = {},
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("qr_scanner_handoff_indicator").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Standard browser sign-in only. Encrypted chat handoff is off on this device.")
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("qr_scanner_submit_manual_button").assertIsDisplayed()
    }

    private suspend fun createStubbedChannelForRealManager(
        relay: InMemoryRelayTransport,
        @Suppress("UNUSED_PARAMETER") mockResponder: QrRendezvousResponderHandle,
    ): Pair<String, String> {
        val created = relay.createChannel("https://chat.catbird.blue", byteArrayOf(11, 22))
        val commitment = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val qrJson = """{"v":1,"r":"${created.channelUrl}","k":"$commitment"}"""
        return created.channelUrl to qrJson
    }

    private fun createMockResponder(): QrRendezvousResponderHandle {
        val bindingNonce = QrRendezvousCoordinator.generateBindingNonceBase64Url()
        val mockResponder = mockk<QrRendezvousResponderHandle>(relaxed = true)
        every { mockResponder.kemAcceptBytes() } returns byteArrayOf(33, 44)
        every { mockResponder.deviceLabel() } returns "Pixel 9 (Android)"
        every { mockResponder.requestedJkt() } returns bindingNonce
        every { mockResponder.checkCode() } returns "47"
        every { mockResponder.sealConfirmedHandoff("47", any()) } returns byteArrayOf(55, 66)
        return mockResponder
    }

    private suspend fun createStubbedChannel(
        relay: InMemoryRelayTransport,
        sdkManager: MlsSdkManager,
        mockResponder: QrRendezvousResponderHandle,
    ): Pair<String, String> {
        val created = relay.createChannel("https://chat.catbird.blue", byteArrayOf(11, 22))
        val commitment = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val qrJson = """{"v":1,"r":"${created.channelUrl}","k":"$commitment"}"""
        every { sdkManager.parseQrRendezvous(qrJson) } returns
            QrRendezvousQrPayload(v = 1u, r = created.channelUrl, k = commitment)
        every { sdkManager.acceptQrRendezvousOffer(qrJson, any()) } returns mockResponder
        return created.channelUrl to qrJson
    }

    private fun samplePartridgeHandoff(): PartridgeAppHandoff =
        PartridgeAppHandoff(
            partridgeEpochRoot = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            siblingApproveSig =
                "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB",
            siblingLeafCertJson = """{"deviceId":"new-dev-1"}""",
        )

    private fun buildMockRelayOkHttpClient(seenAuthHeaders: MutableList<String?>): OkHttpClient {
        val state = MockRelayServerState()
        return OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                seenAuthHeaders += req.header("Authorization")
                seenAuthHeaders += req.header("Cookie")
                when (req.method) {
                    "POST" -> state.handlePost(req)
                    "GET" -> state.handleGet(req)
                    "PUT" -> state.handlePut(req)
                    "DELETE" -> state.handleDelete(req)
                    else -> error("Unexpected method ${req.method}")
                }
            }.build()
    }

    private class MockRelayServerState {
        private var storedPayload = ByteArray(0)
        private var storedEtag = "\"1\""
        private var deleted = false

        fun handlePost(req: Request): Response {
            val buf = Buffer()
            req.body!!.writeTo(buf)
            storedPayload = buf.readByteArray()
            storedEtag = "\"1\""
            val channelId = "chan43charsaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            val json =
                """{"id":"$channelId","url":"https://chat.catbird.blue/rendezvous/$channelId",""" +
                    """"expires_in":180,"etag":"\"1\""}"""
            return Response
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
                        "/rendezvous/$channelId",
                    ),
                ).body(json.toResponseBody("application/json".toMediaType()))
                .build()
        }

        fun handleGet(req: Request): Response =
            when {
                deleted ->
                    Response
                        .Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body(ByteArray(0).toResponseBody(null))
                        .build()
                req.header("If-None-Match") == storedEtag ->
                    Response
                        .Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .headers(Headers.headersOf("ETag", storedEtag))
                        .body(ByteArray(0).toResponseBody(null))
                        .build()
                else ->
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

        fun handlePut(req: Request): Response {
            val buf = Buffer()
            req.body!!.writeTo(buf)
            storedPayload = buf.readByteArray()
            storedEtag = "\"2\""
            return Response
                .Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .headers(Headers.headersOf("ETag", "\"2\"", "X-Rendezvous-Expires-In", "160"))
                .body("""{"etag":"\"2\"","expires_in":160}""".toResponseBody("application/json".toMediaType()))
                .build()
        }

        fun handleDelete(req: Request): Response {
            deleted = true
            return Response
                .Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(204)
                .message("No Content")
                .body(ByteArray(0).toResponseBody(null))
                .build()
        }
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
        ): RelayRendezvousChannelCreated {
            counter += 1
            val id = "test-channel-$counter"
            val url = "${relayBaseUrl.trimEnd('/')}/rendezvous/$id"
            channels[url] = Entry(offerBytes.copyOf(), 1)
            return RelayRendezvousChannelCreated(id = id, channelUrl = url, etag = "\"1\"", expiresInSeconds = 180L)
        }

        override suspend fun getChannel(
            channelUrl: String,
            ifNoneMatch: String?,
        ): RendezvousPollResult {
            val entry = channels[channelUrl]
            val etag = entry?.let { "\"${it.seq}\"" }
            return when {
                entry == null -> RendezvousPollResult.NotFound
                ifNoneMatch == etag -> RendezvousPollResult.NotModified
                else -> RendezvousPollResult.Payload(entry.bytes.copyOf(), requireNotNull(etag), 170L)
            }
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

        fun advanceForTest(
            channelUrl: String,
            payloadBytes: ByteArray,
        ) {
            val entry = channels[channelUrl] ?: error("Channel not found")
            entry.bytes = payloadBytes.copyOf()
            entry.seq += 1
        }
    }
}

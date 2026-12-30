package blue.catbird.mls

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class PartridgeQrRendezvousLoginTest {
    @get:Rule
    val composeTestRule = createComposeRule()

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
    fun `QrLoginDialog renders standard browser sign-in copy without promising encrypted chat access`() {
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState =
                        LoginUiState(
                            showQrLoginDialog = true,
                            qrLoginState =
                                InitiatorQrState.ContinueWithStandardOAuth(
                                    did = "did:plc:alice123",
                                ),
                        ),
                    onSubmit = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText("Continuing to browser sign-in…")
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Completing sign-in and linking encrypted chat…")
            .assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `QrLoginDialog scrolls cleanly without clipping on compact viewport with 2x font scale and invokes cancel`() {
        var dismissed = 0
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
                        onCancelQrLogin = { dismissed++ },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("login_qr_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("login_qr_image").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithTag("login_qr_cancel_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, dismissed)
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
                            onScanned = { submittedPayload = it },
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("qr_scanner_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("qr_scanner_pick_photo_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("qr_scanner_manual_input").performScrollTo().performTextInput("catbird-pair://v1?s=aabbccdd&c=123456")
        composeTestRule
            .onNodeWithTag("qr_scanner_submit_manual_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("catbird-pair://v1?s=aabbccdd&c=123456", submittedPayload)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `QrCodeScannerDialog invokes dismiss from close button and cancel button on compact viewport`() {
        var dismissCount = 0
        composeTestRule.setContent {
            MaterialTheme {
                QrCodeScannerDialog(
                    onScanned = {},
                    onDismiss = { dismissCount++ },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithContentDescription("Close scanner")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule
            .onNodeWithTag("qr_scanner_cancel_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(2, dismissCount)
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

package blue.catbird.mls

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.MessageDraftStore
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.di.MLSModule
import blue.catbird.feature.chat.ConversationDetailViewModel
import blue.catbird.feature.chat.ReplyTarget
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import blue.catbird.petrel.generated.BlueCatbirdChatSubscribeEventsMessage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException

/**
 * Adversarial stress and empirical challenge suite for:
 * 1. OkHttp WebSocket client in [DefaultSubscriptionSocketFactory]:
 *    - Binary frame decoding rejects text frames with [CanonicalSubscriptionProtocolException] and close code 1003.
 *    - Remote disconnection and failures cleanly propagate through the callbackFlow.
 *    - Flow cancellation closes the WebSocket with code 1000 ("Normal closure").
 *    - 30s ping interval is configured and verified over wire framing.
 * 2. User-facing error message sanitization in [ConversationDetailViewModel]:
 *    - Raw `message=` exception strings are cleanly stripped across all variants and nesting.
 * 3. Message draft preservation in [ConversationDetailViewModel]:
 *    - Draft text is preserved in SavedStateHandle and MessageDraftStore across errors and failures.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CanonicalSubscriptionAndDraftStressTest {

    private val testDispatcher = StandardTestDispatcher()

    private val messageDao: MessageDao = mockk(relaxed = true)
    private val conversationDao: ConversationDao = mockk(relaxed = true)
    private val memberDao: MemberDao = mockk(relaxed = true)
    private val reactionDao: ReactionDao = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val messageProcessor: MLSMessageProcessor = mockk(relaxed = true)
    private val mlsClient: MLSClient = mockk(relaxed = true)
    private val mlsImageSender: MLSImageSender = mockk(relaxed = true)
    private val mlsImageCache: MLSImageCache = mockk(relaxed = true)
    private val blockCoordinator: MLSBlockCoordinator = mockk(relaxed = true)
    private val moderationRepository: ModerationRepository = mockk(relaxed = true)
    private val clientBridge: CatbirdClientBridge = mockk(relaxed = true)

    private val draftStore = MessageDraftStore()
    private val convoId = "adversarial-convo-999"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns mockk(relaxed = true) {
            every { did } returns "did:plc:challenger"
        }
        every { conversationDao.observeConversation(any()) } returns emptyFlow()
        every { reactionDao.getReactionsForConversation(any()) } returns emptyFlow()
        coEvery { conversationDao.getConversation(any()) } returns null
        coEvery { mlsClient.getClientBridge() } returns clientBridge
        every { messageDao.getRecentMessages(any(), any()) } returns flowOf(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(mapOf("conversationId" to convoId))
    ): ConversationDetailViewModel {
        return ConversationDetailViewModel(
            savedStateHandle = savedStateHandle,
            messageDao = messageDao,
            conversationDao = conversationDao,
            memberDao = memberDao,
            reactionDao = reactionDao,
            sessionManager = sessionManager,
            messageProcessor = messageProcessor,
            mlsClient = mlsClient,
            mlsImageSender = mlsImageSender,
            mlsImageCache = mlsImageCache,
            blockCoordinator = blockCoordinator,
            moderationRepository = moderationRepository,
            ioDispatcher = testDispatcher,
            applicationScope = CoroutineScope(testDispatcher),
            draftStore = draftStore,
        )
    }

    // =========================================================================
    // SECTION 1: OkHttp WebSocket Binary & Text Frame Handling
    // =========================================================================

    @Test
    fun `text frame with JSON payload is rejected with CanonicalSubscriptionProtocolException and closes with 1003`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var caught: Throwable? = null
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
            } catch (t: Throwable) {
                caught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        // Inject malicious or misconfigured text JSON frame
        listener.onMessage(webSocket, "{\"type\":\"blue.catbird.chat.defs#subscriptionMessage\",\"body\":\"text\"}")

        job.join()
        assertTrue("Expected CanonicalSubscriptionProtocolException, got: $caught", caught is CanonicalSubscriptionProtocolException)
        assertEquals("Expected a binary canonical subscription frame", caught?.message)
        verify(exactly = 1) { webSocket.close(1003, "Unsupported data") }
    }

    @Test
    fun `text frame with empty string is rejected with CanonicalSubscriptionProtocolException and closes with 1003`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var caught: Throwable? = null
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
            } catch (t: Throwable) {
                caught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        // Inject empty text frame
        listener.onMessage(webSocket, "")

        job.join()
        assertTrue(caught is CanonicalSubscriptionProtocolException)
        verify(exactly = 1) { webSocket.close(1003, "Unsupported data") }
    }

    @Test
    fun `text frame with arbitrary unicode and binary-like string is rejected with code 1003`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var caught: Throwable? = null
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
            } catch (t: Throwable) {
                caught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        // Inject unicode control characters and adversarial text
        listener.onMessage(webSocket, "\u0000\u0001\uFFFD\uD83D\uDCA9\uFFFF")

        job.join()
        assertTrue(caught is CanonicalSubscriptionProtocolException)
        verify(exactly = 1) { webSocket.close(1003, "Unsupported data") }
    }

    @Test
    fun `malformed binary frame triggers policy violation and closes with code 1008`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var caught: Throwable? = null
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
            } catch (t: Throwable) {
                caught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        // Send invalid binary data (corrupt CBOR header)
        listener.onMessage(webSocket, ByteString.of(*byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x01)))

        job.join()
        assertTrue(caught is CanonicalSubscriptionProtocolException)
        verify(exactly = 1) { webSocket.close(1008, "Policy violation") }
    }

    @Test
    fun `valid binary frame is emitted and leaves flow receptive for further messages`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        val received = mutableListOf<BlueCatbirdChatSubscribeEventsMessage>()
        val job = launch(Dispatchers.IO) {
            flow.collect { received += it }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        val envelopeBytes = fixture("event-envelope.cbor")
        listener.onMessage(webSocket, ByteString.of(*envelopeBytes))

        withTimeout(2_000) {
            while (received.isEmpty()) {
                delay(10)
            }
        }

        assertEquals(1, received.size)
        val envelope = received.first() as BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope
        assertEquals("synthetic-current-cursor", envelope.value.cursor)

        job.cancelAndJoin()
    }

    // =========================================================================
    // SECTION 2: Disconnection & Remote Close Propagation
    // =========================================================================

    @Test
    fun `remote normal close code 1000 cleanly completes callbackFlow without exception`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var completionCaught: Throwable? = null
        var completedNormally = false
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
                completedNormally = true
            } catch (t: Throwable) {
                completionCaught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        // Server initiates clean close
        listener.onClosed(webSocket, 1000, "Normal closure")

        job.join()
        assertTrue("Flow should complete normally", completedNormally)
        assertNull("No exception should be thrown on clean close", completionCaught)
    }

    @Test
    fun `remote going away close code 1001 completes callbackFlow cleanly`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var completedNormally = false
        val job = launch(Dispatchers.IO) {
            flow.collect {}
            completedNormally = true
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        // Server sends 1001 (e.g. server restart / restart recovery)
        listener.onClosed(webSocket, 1001, "Server restarting")

        job.join()
        assertTrue("Flow should terminate normally on remote close", completedNormally)
    }

    @Test
    fun `server onClosing triggers client reciprocal close acknowledgment`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        val job = launch(Dispatchers.IO) {
            flow.collect {}
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        listener.onClosing(webSocket, 1000, "Server shutting down")

        verify(exactly = 1) { webSocket.close(1000, "Server shutting down") }

        job.cancelAndJoin()
    }

    @Test
    fun `network disconnection SocketTimeoutException propagates directly to flow collector`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var caught: Throwable? = null
        val expected = SocketTimeoutException("Read timed out after 30s")
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
            } catch (t: Throwable) {
                caught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        listener.onFailure(webSocket, expected, null)

        job.join()
        assertTrue(caught is SocketTimeoutException)
        assertEquals("Read timed out after 30s", caught?.message)
    }

    @Test
    fun `network connection reset IOException propagates cleanly to flow collector`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var caught: Throwable? = null
        val expected = IOException("Connection reset by peer")
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
            } catch (t: Throwable) {
                caught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        listener.onFailure(webSocket, expected, null)

        job.join()
        assertTrue(caught is IOException)
        assertEquals("Connection reset by peer", caught?.message)
    }

    @Test
    fun `SSL handshake failure propagates SSLHandshakeException to flow collector`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        var caught: Throwable? = null
        val expected = SSLHandshakeException("Certificate path validation failed")
        val job = launch(Dispatchers.IO) {
            try {
                flow.collect {}
            } catch (t: Throwable) {
                caught = t
            }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured

        listener.onFailure(webSocket, expected, null)

        job.join()
        assertTrue(caught is SSLHandshakeException)
        assertEquals("Certificate path validation failed", caught?.message)
    }

    // =========================================================================
    // SECTION 3: Flow Cancellation Clean Closure
    // =========================================================================

    @Test
    fun `flow cancellation closes WebSocket with code 1000 Normal closure`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        val job = launch(Dispatchers.IO) {
            flow.collect {}
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        job.cancelAndJoin()

        verify(atLeast = 1) { webSocket.close(1000, "Normal closure") }
    }

    @Test
    fun `flow take operator cancellation cleanly closes WebSocket with code 1000`() = runBlocking {
        val okHttpClient = mockk<OkHttpClient>()
        val webSocket = mockk<WebSocket>(relaxed = true)
        val listenerSlot = slot<WebSocketListener>()
        val latch = CountDownLatch(1)
        every { okHttpClient.newWebSocket(any(), capture(listenerSlot)) } answers {
            latch.countDown()
            webSocket
        }

        val factory = DefaultSubscriptionSocketFactory(okHttpClient)
        val flow = factory.open("wss://chat.catbird.blue/xrpc/blue.catbird.chat.subscribeEvents")

        val received = mutableListOf<BlueCatbirdChatSubscribeEventsMessage>()
        val job = launch(Dispatchers.IO) {
            flow.take(1).collect { received += it }
        }

        assertTrue(latch.await(2, TimeUnit.SECONDS))
        val listener = listenerSlot.captured
        listener.onMessage(webSocket, ByteString.of(*fixture("event-envelope.cbor")))

        job.join()
        assertEquals(1, received.size)
        verify(atLeast = 1) { webSocket.close(1000, "Normal closure") }
    }

    // =========================================================================
    // SECTION 4: Keepalive & Ping Interval Verification
    // =========================================================================

    @Test
    fun `DefaultSubscriptionSocketFactory default constructor configures exactly 30s ping interval`() {
        val factory = DefaultSubscriptionSocketFactory()
        val field = DefaultSubscriptionSocketFactory::class.java.getDeclaredField("okHttpClient")
        field.isAccessible = true
        val client = field.get(factory) as OkHttpClient

        assertEquals(
            "DefaultSubscriptionSocketFactory must configure 30,000ms (30s) ping interval",
            30_000,
            client.pingIntervalMillis
        )
    }

    @Test
    fun `MLSModule provideSubscriptionSocketFactory injects exactly 30s ping interval from base client`() {
        val baseClient = OkHttpClient.Builder().pingInterval(0, TimeUnit.MILLISECONDS).build()
        assertEquals(0, baseClient.pingIntervalMillis)

        val factory = MLSModule.provideSubscriptionSocketFactory(baseClient)
        val field = DefaultSubscriptionSocketFactory::class.java.getDeclaredField("okHttpClient")
        field.isAccessible = true
        val client = field.get(factory) as OkHttpClient

        assertEquals(
            "MLSModule provider must override ping interval to 30,000ms (30s)",
            30_000,
            client.pingIntervalMillis
        )
    }

    @Test
    fun `live loopback WebSocket server receives RFC 6455 Ping frame within configured interval`() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5_000
        val worker = Executors.newSingleThreadExecutor()

        val pingReceivedLatch = CountDownLatch(1)
        val serverTask = worker.submit<Boolean> {
            server.accept().use { socket ->
                socket.soTimeout = 5_000
                val input = socket.getInputStream()
                val output = socket.getOutputStream()

                // Read HTTP Upgrade Request
                val headerBytes = ByteArrayOutputStream()
                while (headerBytes.size() < 8_192) {
                    val value = input.read()
                    check(value >= 0) { "Socket closed before handshake" }
                    headerBytes.write(value)
                    if (headerBytes.toString(Charsets.US_ASCII).endsWith("\r\n\r\n")) break
                }
                val headers = headerBytes.toString(Charsets.US_ASCII)
                val key = headers.lineSequence().first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    .substringAfter(':').trim()
                val accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest(
                        (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)
                    )
                )
                output.write(
                    ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n")
                        .toByteArray(Charsets.US_ASCII)
                )
                output.flush()

                // Now wait for RFC 6455 frames. OkHttp with pingInterval will send a Ping frame (opcode 0x9).
                val frameHeader = input.read()
                if (frameHeader == 0x89) { // FIN bit (0x80) + Ping opcode (0x09)
                    val maskAndLength = input.read()
                    val isMasked = (maskAndLength and 0x80) != 0
                    val payloadLen = maskAndLength and 0x7F
                    if (isMasked) {
                        val mask = ByteArray(4)
                        input.read(mask)
                    }
                    if (payloadLen > 0) {
                        val payload = ByteArray(payloadLen)
                        input.read(payload)
                    }
                    pingReceivedLatch.countDown()

                    // Reply with Pong frame: opcode 0x0A (FIN bit set = 0x8A)
                    output.write(byteArrayOf(0x8A.toByte(), 0x00))
                    output.flush()
                    true
                } else {
                    false
                }
            }
        }

        try {
            // Configure custom OkHttpClient with 500ms ping interval for fast empirical verification
            val fastPingClient = OkHttpClient.Builder()
                .pingInterval(500, TimeUnit.MILLISECONDS)
                .build()
            val factory = DefaultSubscriptionSocketFactory(fastPingClient)
            val endpoint = "ws://127.0.0.1:${server.localPort}/xrpc/blue.catbird.chat.subscribeEvents"

            val job = launch(Dispatchers.IO) {
                try {
                    factory.open(endpoint).collect {}
                } catch (_: Throwable) {}
            }

            assertTrue("Server must receive RFC 6455 Ping frame (opcode 0x89)", pingReceivedLatch.await(3, TimeUnit.SECONDS))
            assertTrue("Server task must complete successfully", serverTask.get(2, TimeUnit.SECONDS))

            job.cancelAndJoin()
        } finally {
            server.close()
            serverTask.cancel(true)
            worker.shutdownNow()
        }
    }

    // =========================================================================
    // SECTION 5: Error Message Sanitization Stress
    // =========================================================================

    @Test
    fun `cleanErrorMessage cleanly strips single, nested, and mixed-case message= prefixes`() {
        assertEquals(
            "Accept this invitation before sending messages.",
            ConversationDetailViewModel.cleanErrorMessage("message=Accept this invitation before sending messages.")
        )
        assertEquals(
            "Nested error message",
            ConversationDetailViewModel.cleanErrorMessage("message=message=message=Nested error message")
        )
        assertEquals(
            "Upper case prefix stripped",
            ConversationDetailViewModel.cleanErrorMessage("MESSAGE=Upper case prefix stripped")
        )
        assertEquals(
            "Mixed case prefix stripped",
            ConversationDetailViewModel.cleanErrorMessage("Message=Mixed case prefix stripped")
        )
        assertEquals(
            "Whitespace padded message",
            ConversationDetailViewModel.cleanErrorMessage("   message=   Whitespace padded message   ")
        )
    }

    @Test
    fun `cleanErrorMessage safely falls back to default on empty or blank inputs`() {
        assertEquals("An error occurred", ConversationDetailViewModel.cleanErrorMessage(""))
        assertEquals("An error occurred", ConversationDetailViewModel.cleanErrorMessage("   "))
        assertEquals("An error occurred", ConversationDetailViewModel.cleanErrorMessage(null as String?))
        assertEquals("An error occurred", ConversationDetailViewModel.cleanErrorMessage("message="))
        assertEquals("An error occurred", ConversationDetailViewModel.cleanErrorMessage("message=    "))
        assertEquals("An error occurred", ConversationDetailViewModel.cleanErrorMessage("message=message=  "))
    }

    @Test
    fun `cleanErrorMessage maps all OrchestratorBridgeException types and strips message= prefixes`() {
        assertEquals(
            "Invalid argument provided",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.InvalidInput("message=Invalid argument provided")
            )
        )
        assertEquals(
            "Database disk image is malformed",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.Storage("message=Database disk image is malformed")
            )
        )
        assertEquals(
            "HTTP 400 Bad Request",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.Api("message=HTTP 400 Bad Request")
            )
        )
        assertEquals(
            "Key package expired",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.Credential("message=Key package expired")
            )
        )
        assertEquals(
            "Commit epoch mismatch",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.Mls("message=Commit epoch mismatch")
            )
        )
        assertEquals(
            "External rejoin failed",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.RecoveryFailed("message=External rejoin failed")
            )
        )
        assertEquals(
            "Conversation paused. Reset to continue.",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.ConversationQuarantined("convo-1", "bad-leaf")
            )
        )
        assertEquals(
            "Epoch mismatch. Please sync and try again.",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.EpochMismatch(5uL, 10uL)
            )
        )
        assertEquals(
            "Not authenticated",
            ConversationDetailViewModel.cleanErrorMessage(
                OrchestratorBridgeException.NotAuthenticated()
            )
        )
    }

    @Test
    fun `cleanErrorMessage sanitizes MlsFfiPanicException without leaking internal Rust traces`() {
        val panic = MlsFfiPanicException(
            "groups.rs",
            RuntimeException("panicked at src/orchestrator/groups.rs:4102: assertion failed: key_package.is_valid()")
        )
        assertEquals(
            "Secure messaging engine error",
            ConversationDetailViewModel.cleanErrorMessage(panic)
        )
    }

    @Test
    fun `cleanErrorMessage sanitizes standard exceptions with message= prefixes`() {
        val rt = RuntimeException("message=Failed to establish TLS connection")
        assertEquals(
            "Failed to establish TLS connection",
            ConversationDetailViewModel.cleanErrorMessage(rt)
        )
        val io = IOException("message=Network unreachable")
        assertEquals(
            "Network unreachable",
            ConversationDetailViewModel.cleanErrorMessage(io)
        )
    }

    // =========================================================================
    // SECTION 6: Draft Retention & Isolation Stress
    // =========================================================================

    @Test
    fun `sendMessage blocked by pending invitation preserves draft in SavedStateHandle and DraftStore`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns true
        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isPendingInvitation)

        val draftText = "Adversarial draft awaiting invitation acceptance"
        vm.sendMessage(draftText)
        advanceUntilIdle()

        // Send was blocked: messageProcessor not invoked
        coVerify(exactly = 0) { messageProcessor.sendMessage(any(), any(), any()) }

        // State displays error and restored draft
        assertEquals("Accept this invitation before sending messages.", vm.uiState.value.error)
        assertEquals(draftText, vm.uiState.value.draftRestored)

        // Storage preserves draft text
        assertEquals(draftText, savedState.get<String>("draft_$convoId"))
        assertEquals(draftText, savedState.get<String>("draft_text"))
        assertEquals(draftText, draftStore.get(convoId))
    }

    @Test
    fun `sendMessage during network timeout preserves draft in SavedStateHandle and DraftStore`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, any(), any()) } throws SocketTimeoutException(
            "message=Read timed out after 15000ms"
        )

        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        val draftText = "Draft that survived network timeout"
        vm.sendMessage(draftText)
        advanceUntilIdle()

        // Message failed: draft restored and error sanitized
        assertEquals(draftText, vm.uiState.value.draftRestored)
        assertEquals(draftText, savedState.get<String>("draft_$convoId"))
        assertEquals(draftText, savedState.get<String>("draft_text"))
        assertEquals(draftText, draftStore.get(convoId))
        assertEquals("Read timed out after 15000ms", vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSending)
    }

    @Test
    fun `sendMessage with server 500 failure preserves draft in SavedStateHandle and DraftStore`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, any(), any()) } throws IOException(
            "message=HTTP 500 Internal Server Error"
        )

        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        val draftText = "Draft that survived HTTP 500"
        vm.sendMessage(draftText)
        advanceUntilIdle()

        assertEquals(draftText, vm.uiState.value.draftRestored)
        assertEquals(draftText, savedState.get<String>("draft_$convoId"))
        assertEquals(draftText, draftStore.get(convoId))
        assertEquals("HTTP 500 Internal Server Error", vm.uiState.value.error)
    }

    @Test
    fun `sendMessage failure with invitation rejection flips isPendingInvitation and preserves draft`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, any(), any()) } throws OrchestratorBridgeException.InvalidInput(
            "message=Accept this invitation before sending messages."
        )

        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isPendingInvitation)

        val draftText = "Draft sent before pending status was known"
        vm.sendMessage(draftText)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isPendingInvitation)
        assertEquals(draftText, vm.uiState.value.draftRestored)
        assertEquals(draftText, savedState.get<String>("draft_$convoId"))
        assertEquals(draftText, draftStore.get(convoId))
        assertEquals("Accept this invitation before sending messages.", vm.uiState.value.error)
    }

    @Test
    fun `failed send with reply target preserves both draft text and replyTarget`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, any(), any()) } throws IOException("Network failed")

        val reply = ReplyTarget(messageId = "parent-42", senderName = "Alice", textPreview = "Original text")
        val savedState = SavedStateHandle(mapOf("conversationId" to convoId, "reply_target" to reply))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        assertEquals("parent-42", vm.uiState.value.replyTarget?.messageId)

        vm.sendMessage("Replying to Alice")
        advanceUntilIdle()

        // On failure, replyTarget is preserved alongside draft
        assertEquals("Replying to Alice", vm.uiState.value.draftRestored)
        assertNotNull(vm.uiState.value.replyTarget)
        assertEquals("parent-42", vm.uiState.value.replyTarget?.messageId)
        assertEquals("Alice", vm.uiState.value.replyTarget?.senderName)
        assertEquals("Replying to Alice", savedState.get<String>("draft_$convoId"))
        assertEquals("Replying to Alice", draftStore.get(convoId))
    }

    @Test
    fun `successful send clears draft from SavedStateHandle and DraftStore`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, any(), any()) } returns mockk(relaxed = true)

        val savedState = SavedStateHandle(mapOf("conversationId" to convoId))
        val vm = createViewModel(savedState)
        advanceUntilIdle()

        vm.sendMessage("Message that will succeed")
        advanceUntilIdle()

        // On success, draft keys are cleared
        assertNull(savedState.get<String>("draft_$convoId"))
        assertNull(savedState.get<String>("draft_text"))
        assertNull(savedState.get<ReplyTarget>("reply_target"))
        assertEquals("", draftStore.get(convoId))
        assertNull(vm.uiState.value.draftRestored)
        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSending)
    }

    @Test
    fun `draft survives simulated process death and recreation from SavedStateHandle`() = runTest {
        coEvery { mlsClient.isConversationPendingInvitation(convoId) } returns false
        coEvery { messageProcessor.sendMessage(convoId, any(), any()) } throws IOException("Connection drop")

        val stateMap = mutableMapOf<String, Any?>("conversationId" to convoId)
        val savedState1 = SavedStateHandle(stateMap)
        val vm1 = createViewModel(savedState1)
        advanceUntilIdle()

        val draftText = "Important draft message needing preservation"
        vm1.sendMessage(draftText)
        advanceUntilIdle()

        // Emulate process death: copy current saved state map to new SavedStateHandle
        for (key in savedState1.keys()) {
            stateMap[key] = savedState1.get(key)
        }

        val restoredSavedState = SavedStateHandle(stateMap)
        val vm2 = createViewModel(restoredSavedState)
        advanceUntilIdle()

        // Verify draft was retained in both the reconstructed SavedStateHandle and the DraftStore
        assertEquals(draftText, restoredSavedState.get<String>("draft_$convoId"))
        assertEquals(draftText, restoredSavedState.get<String>("draft_text"))
        assertEquals(draftText, draftStore.get(convoId))
    }
}

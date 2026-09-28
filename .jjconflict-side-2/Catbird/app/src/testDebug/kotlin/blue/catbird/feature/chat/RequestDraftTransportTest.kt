package blue.catbird.feature.chat

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.FakeBlueskyConversationRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.SearchRepositoryImpl
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.mls.CanonicalBlobUploadRequest
import blue.catbird.mls.CanonicalBlobUploader
import blue.catbird.mls.CatbirdClientBridge
import blue.catbird.mls.DirectRequestRepository
import blue.catbird.mls.DirectRequestView
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSCredentialStore
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageEmbedData
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsAccountOperation
import blue.catbird.mls.MlsCallbackAccountFence
import blue.catbird.mls.MlsContext
import blue.catbird.mls.OrchestratorBridge
import blue.catbird.mls.PetrelCanonicalBlobReader
import blue.catbird.mls.RequestCapabilities
import blue.catbird.mls.RequestConsent
import blue.catbird.mls.RequestCrypto
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.NetworkService
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * C29 on Android: real ViewModels, real DirectRequestRepository over Room and
 * real Ktor/Petrel clients whose only engine is one OkHttp client. Its
 * application interceptor records every request at the transport boundary;
 * MockWebServer independently records every request that reached a socket.
 * The native MLS bridge is the only non-JVM seam and is a strict fake: an
 * unexpected call fails the test instead of silently succeeding.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class RequestDraftTransportTest {
    private val alice = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
    private val bob = "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb"
    private val conversation = "11111111-1111-4111-8111-111111111111"

    private val transport = CopyOnWriteArrayList<String>()
    private lateinit var server: MockWebServer
    private lateinit var http: HttpClient
    private lateinit var db: MLSDatabase
    private lateinit var atProto: ATProtoClient
    private lateinit var directRequests: DirectRequestRepository
    private lateinit var mlsClient: MLSClient
    private lateinit var bridge: CatbirdClientBridge
    private lateinit var orchestrator: OrchestratorBridge
    @Volatile private var view: DirectRequestView = view(RequestConsent.INCOMING_PENDING, canSend = false, version = 1u)

    private fun view(consent: RequestConsent, canSend: Boolean, version: ULong) = DirectRequestView(
        introduction = null, conversationId = conversation, firstMessageId = null, consent = consent,
        crypto = RequestCrypto.READY, preview = null,
        capabilities = RequestCapabilities(canPreview = false, canAccept = consent == RequestConsent.INCOMING_PENDING,
            canClose = true, canSend = canSend, canEmitReceipts = false, canAdminister = false),
        stateVersion = version, generation = 1u,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.path.orEmpty().startsWith("/xrpc/app.bsky.actor.searchActorsTypeahead")) {
                        MockResponse().setHeader("content-type", "application/json")
                            .setBody("""{"actors":[{"did":"$bob","handle":"bob.test"}]}""")
                    } else MockResponse().setResponseCode(503)
            }
            start()
        }
        val okHttp = OkHttpClient.Builder().addInterceptor { chain ->
            transport += "${chain.request().method} ${chain.request().url.encodedPath}"
            chain.proceed(chain.request())
        }.build()
        http = HttpClient(OkHttp) {
            engine { preconfigured = okHttp }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; encodeDefaults = true }) }
            expectSuccess = false
        }
        atProto = ATProtoClient(NetworkService(baseUrl = server.url("/").toString().trimEnd('/'),
            logLevel = LogLevel.NONE, client = http))
        val app = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(app, MLSDatabase::class.java).build()
        val provider = mockk<DatabaseProvider> { every { getDatabase(alice) } returns db }
        val accounts = mockk<AccountManager> { every { currentDid } returns MutableStateFlow(alice) }
        bridge = mockk {
            every { listDirectRequestViews() } answers { listOf(view) }
            every { refreshRequestPreview(conversation) } answers { view }
        }
        orchestrator = mockk()
        val context = mockk<MlsContext>()
        mlsClient = mockk {
            every { captureAccountOperation(any()) } answers {
                MlsAccountOperation(MlsCallbackAccountFence(alice) {}, bridge, orchestrator, context)
            }
            // Same account-bound handle set the real client returns for alice.
            every { requestBridgeFor(alice) } returns bridge
            every { requestOrchestratorFor(alice) } returns orchestrator
        }
        directRequests = DirectRequestRepository(accounts, provider, mlsClient, Dispatchers.IO)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        db.close()
        http.close()
        server.shutdown()
    }
    private fun <T : Any> eventually(what: String, probe: () -> T?): T = runBlocking {
        try {
            withTimeout(15_000) {
                var value = probe()
                while (value == null) {
                    delay(50)
                    value = probe()
                }
                value
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("timed out waiting for $what", timeout)
        }
    }

    @Test
    fun `contact selection and composer persist only a local draft with zero transport requests`() {
        val search = SearchRepositoryImpl(atProto,
            mockk<PreferencesRepository> { every { preferences } returns MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS) },
            mockk<SettingsRepository> { every { contentLanguages } returns emptyList() })
        val bluesky = FakeBlueskyConversationRepository()
        val vm = NewConversationViewModel(search, bluesky, mlsClient, Dispatchers.IO, directRequests, SavedStateHandle())

        // Positive control: the contact search is a real read through the counted transport.
        vm.updateQuery("bob")
        val bobProfile = eventually("typeahead result") { vm.uiState.value.searchResults.firstOrNull { it.did == bob } }
        assertEquals(listOf("GET /xrpc/app.bsky.actor.searchActorsTypeahead"), transport.toList())
        assertEquals(1, server.requestCount)

        val mark = transport.size
        val socketMark = server.requestCount
        vm.selectParticipant(bobProfile)
        vm.updateFirstMessage("Synthetic Android draft-only introduction")
        val draft = eventually("persisted draft") {
            runBlocking { vm.uiState.value.requestDraftId?.let { directRequests.draft(it, alice) } }
                ?.takeIf { it.text == "Synthetic Android draft-only introduction" }
        }
        Thread.sleep(1_000) // deferred effects would have to land inside this window
        assertEquals(bob, draft.recipientDID)
        assertEquals("draft", draft.phase)
        assertEquals(null, draft.requestID)
        assertEquals(emptyList<String>(), transport.drop(mark))
        assertEquals(socketMark, server.requestCount)
        assertEquals(null, vm.uiState.value.createdConversationId)
        verify(exactly = 0) { mlsClient.captureAccountOperation(any()) }
        verify(exactly = 0) { mlsClient.requestBridgeFor(any()) }
    }

    @Test
    fun `attachment first on a pending request uploads nothing until acceptance`() {
        val app = RuntimeEnvironment.getApplication()
        val uploads = object : CanonicalBlobUploader {
            // Request signing is native; this uploader forwards the exact
            // ciphertext through the same counted transport as the real one.
            override suspend fun upload(request: CanonicalBlobUploadRequest): String {
                val response = http.post(server.url("/xrpc/blue.catbird.chat.uploadBlob").toString()) {
                    setBody(request.ciphertext)
                }
                check(response.status.isSuccess()) { "uploadBlob failed with HTTP ${response.status.value}" }
                return "blob"
            }
        }
        val credentials = mockk<MLSCredentialStore>()
        val sessions = mockk<SessionManager> {
            every { getSession() } returns SessionData(did = alice, email = null, handle = null)
        }
        val messageProcessor = mockk<MLSMessageProcessor>()
        val blocks = mockk<MLSBlockCoordinator>()
        val moderation = mockk<ModerationRepository>()
        val vm = ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to conversation, "requestHint" to true)),
            messageDao = db.messageDao(), conversationDao = db.conversationDao(), memberDao = db.memberDao(),
            reactionDao = db.reactionDao(), sessionManager = sessions, messageProcessor = messageProcessor,
            mlsClient = mlsClient,
            mlsImageSender = MLSImageSender(mlsClient, uploads, db.pendingMessageDao(), Dispatchers.IO, Dispatchers.Default),
            mlsImageCache = MLSImageCache(PetrelCanonicalBlobReader(atProto, credentials), Dispatchers.IO, Dispatchers.Default),
            blockCoordinator = blocks, moderationRepository = moderation,
            ioDispatcher = Dispatchers.IO, applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            directRequests = directRequests,
        )
        try {
            eventually("pending policy") {
                vm.uiState.value.takeIf { it.requestPolicyLoaded && it.directRequest?.consent == "INCOMING_PENDING" }
            }
        } catch (failure: AssertionError) {
            throw AssertionError("pending policy not loaded; state=${vm.uiState.value}", failure)
        }
        assertFalse(vm.uiState.value.canSend)

        val image = File(app.cacheDir, "attachment.jpg").apply {
            outputStream().use { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
        val mark = transport.size
        val socketMark = server.requestCount
        vm.sendImageMessage(Uri.fromFile(image), app.contentResolver, null, "caption")
        val rejected = runCatching {
            runBlocking {
                vm.loadImageBytes(MLSImageEmbedData("blob-before-consent", "AAAA", "AAAA", "00", "image/jpeg", 4, 1, 1))
            }
        }.exceptionOrNull()
        Thread.sleep(1_000)
        assertEquals("Accept the message request before loading attachments", rejected?.message)
        assertFalse(vm.uiState.value.isSending)
        assertEquals(emptyList<String>(), transport.drop(mark))
        assertEquals(socketMark, server.requestCount)
        verify(exactly = 0) { orchestrator.sendPayloadResultJson(any(), any()) }

        // Positive control: after authoritative acceptance the same entry point
        // reaches the upload at the counted transport.
        view = view(RequestConsent.ACCEPTED, canSend = true, version = 2u)
        vm.refreshDirectRequest()
        eventually("accepted policy") { vm.uiState.value.takeIf { it.canSend } }
        vm.sendImageMessage(Uri.fromFile(image), app.contentResolver, null, "caption")
        eventually("upload at transport") { transport.drop(mark).takeIf { it.isNotEmpty() } }
        assertEquals(listOf("POST /xrpc/blue.catbird.chat.uploadBlob"), transport.drop(mark))
        eventually("upload at socket") { server.requestCount.takeIf { it > socketMark } }
        assertEquals("/xrpc/blue.catbird.chat.uploadBlob", server.takeRequest().path)
    }
}

package blue.catbird

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.feature.chat.ConversationDetailScreen
import blue.catbird.feature.chat.ConversationDetailViewModel
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CatbirdMlsClientConfig
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSGraphBlockPublisher
import blue.catbird.mls.MLSGroupEnumerator
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.PlatformKeyStore
import blue.catbird.services.media.ImageCompressor
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.UUID
import javax.crypto.KeyGenerator

/** An independent native peer reads the reply; requires the loopback mobile_peer::round_trip fixture. */
@RunWith(AndroidJUnit4::class)
class ForegroundPeerInstrumentedTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sendThroughShippingClient() = foregroundRoundTrip(shipping = true)

    @Test
    fun receiveAndReplyThroughForegroundChat() = foregroundRoundTrip(shipping = false)

    private fun foregroundRoundTrip(shipping: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        assumeNotNull(args.getString("peerPort"), args.getString("peerNonce"))
        check((args.getString("shippingNative") == "true") == shipping)
        val port = args.getString("peerPort")!!.toInt()
        val nonce = args.getString("peerNonce")!!

        fun call(
            op: String,
            request: JSONObject? = null,
        ): JSONObject =
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
                socket.soTimeout = 30_000
                val command = JSONObject().put("op", op).put("nonce", nonce).put("request", request)
                socket.getOutputStream().bufferedWriter().apply {
                    write(command.toString())
                    newLine()
                    flush()
                }
                JSONObject(socket.getInputStream().bufferedReader().readLine())
            }
        val snapshot = call("snapshot")
        val did = snapshot.getString("actorDid")
        val conversation = snapshot.getString("conversationId")
        val hash = snapshot.getString("accountHash")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "foreground-peer-${UUID.randomUUID()}")
        val dbDir = File(root, "catbird-mls").apply { mkdirs() }
        val key = Base64.getDecoder().decode(snapshot.getString("dbKey"))
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(KeyGenerator.getInstance("AES").generateKey())
        val keys =
            object : PlatformKeyStore by bridge {
                override fun loadOrCreateDbKey(accountDidHash: String) = key.also { check(accountDidHash == hash) }
            }
        val http = createPeerFixtureHttpClient { op, request -> call(op, request) }
        val transport = AndroidPlatformTransport(http, { "Bearer synthetic-peer-session" }, snapshot.getString("dsUrl"))
        val manager = MlsSdkManager.forTesting(root, File(root, "databases"), bridge, transport, { true })
        try {
            File(dbDir, "$hash.db").writeBytes(Base64.getDecoder().decode(snapshot.getString("database")))
            val config =
                CatbirdMlsClientConfig(
                    root.absolutePath,
                    did,
                    snapshot.getString("deviceId"),
                    snapshot.getString("dsDid"),
                    snapshot.getString("dsUrl"),
                    snapshot.getString("pdsUrl"),
                )
            val client =
                if (shipping) {
                    CatbirdMlsClient.open(config, keys, transport, manager.changeObserver)
                } else {
                    uniffi.catbird_android_fixture.openFixture(config, keys, transport, manager.changeObserver)
                }
            manager.setActiveClientForTesting(client, did)
            val chat = MLSClient(manager)
            if (shipping) {
                val sent = runBlocking { chat.sendMessage(conversation, REPLY) }
                assertEquals(did, sent.senderDID)
                assertTrue(sent.sequenceNumber > 0)
            } else {
                call("greet")
                chatThroughConversationScreen(context, manager, chat, conversation, did)
            }
            assertTrue(call("confirm").getBoolean("decrypted"))
        } finally {
            manager.closeActiveClient()
            root.deleteRecursively()
        }
    }

    private fun createPeerFixtureHttpClient(call: (String, JSONObject?) -> JSONObject): OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val buffer = Buffer()
                request.body?.writeTo(buffer)
                val headers = JSONArray()
                for ((name, value) in request.headers) headers.put(JSONObject().put("name", name).put("value", value))
                val wire = JSONObject().put("method", request.method).put("url", request.url.toString()).put("headers", headers)
                if (request.body != null) wire.put("body", bytesJson(buffer.readByteArray()))
                val reply = call("exchange", wire)
                val response =
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(reply.getInt("status"))
                        .message("fixture")
                val replyHeaders = reply.getJSONArray("headers")
                for (i in 0 until replyHeaders.length()) {
                    val header = replyHeaders.getJSONObject(i)
                    response.addHeader(header.getString("name"), header.getString("value"))
                }
                val bytes = reply.getJSONArray("body")
                response.body(ByteArray(bytes.length()) { bytes.getInt(it).toByte() }.toResponseBody()).build()
            }.build()

    private fun chatThroughConversationScreen(
        context: Context,
        manager: MlsSdkManager,
        chat: MLSClient,
        conversation: String,
        did: String,
    ) {
        val prefsName = "foreground-test-${UUID.randomUUID()}"
        val privateContext =
            object : ContextWrapper(context) {
                override fun getApplicationContext(): Context = this

                override fun getSharedPreferences(
                    name: String,
                    mode: Int,
                ) = context.getSharedPreferences(prefsName, mode)
            }
        val session = SessionManager(privateContext)
        session.saveGatewaySession(did, "synthetic-ui-session", "bob.test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val compressor = ImageCompressor(context, Dispatchers.Default, Dispatchers.IO)
            val model =
                ConversationDetailViewModel(
                    SavedStateHandle(mapOf("conversationId" to conversation)),
                    manager,
                    session,
                    MLSMessageProcessor(chat),
                    chat,
                    MLSImageSender(context, chat, compressor),
                    MLSImageCache(manager),
                    MLSBlockCoordinator(unusedService(MLSGroupEnumerator::class.java), unusedService(MLSGraphBlockPublisher::class.java)),
                    unusedService(ModerationRepository::class.java),
                    Dispatchers.IO,
                    scope,
                )
            compose.setContent { CatbirdTheme { ConversationDetailScreen(conversation, onBack = {}, viewModel = model) } }
            waitForText("foreground hello from Alice")
            compose.onNode(hasSetTextAction()).performTextInput(REPLY)
            compose.onNodeWithContentDescription("Send").performClick()
            waitForText(REPLY)
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            compose.runOnUiThread {
                val window = compose.activity.window
                androidx.core.view.WindowCompat
                    .getInsetsController(window, window.decorView)
                    .hide(
                        androidx.core.view.WindowInsetsCompat.Type
                            .ime(),
                    )
            }
            device.waitForIdle()
            val greeting = compose.onAllNodesWithText("foreground hello from Alice").fetchSemanticsNodes().single()
            val reply = compose.onAllNodesWithText(REPLY).fetchSemanticsNodes().single()
            assertTrue("The reply must follow the greeting on screen", greeting.boundsInRoot.bottom <= reply.boundsInRoot.top)
            device.executeShellCommand("screencap -p /sdcard/Download/catbird-foreground-chat.png")
        } finally {
            scope.cancel()
            context.deleteSharedPreferences(prefsName)
        }
    }

    private fun waitForText(text: String) {
        try {
            compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Missing fixture message in visible conversation: ${compose.onRoot().printToString()}", e)
        }
    }

    // Image, moderation and graph workflows are outside this text-only conversation.
    private fun <T> unusedService(type: Class<T>): T =
        type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                error("Unexpected call to ${type.simpleName}.${method.name}")
            },
        )!!

    private companion object {
        const val REPLY = "foreground reply from Android"
    }

    private fun bytesJson(bytes: ByteArray) =
        JSONArray().apply {
            for (byte in bytes) put(byte.toInt() and 255)
        }
}

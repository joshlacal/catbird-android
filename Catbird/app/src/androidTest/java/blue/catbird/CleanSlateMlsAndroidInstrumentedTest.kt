package blue.catbird

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CatbirdMlsClientConfig
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.PlatformChangeEvent
import blue.catbird.mls.PlatformChangeObserver
import blue.catbird.mls.PlatformHttpHeader
import blue.catbird.mls.PlatformHttpRequest
import blue.catbird.mls.PlatformHttpResponse
import blue.catbird.mls.PlatformTransport
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Clean-slate on-device Android instrumented qualification test (`Plan 08 Task 3 Step 2`,
 * `Spec §5 I8, I9, I15, I16`).
 *
 * Exercises the packaged `libcatbird_mls.so` JNI library, Android Keystore AES-256-GCM
 * key wrapping ([AndroidKeyStoreBridge]), `sqlite3mc` SQLCipher per-DID hashed database
 * isolation (`sha256(normalized_did).db`), `I9` background close/reopen, and `I16`
 * post-quantum CPace + ML-KEM-768 OTC pairing on a real Android runtime.
 */
@RunWith(AndroidJUnit4::class)
class CleanSlateMlsAndroidInstrumentedTest {

    private lateinit var storageRoot: File
    private lateinit var keyStoreBridge: AndroidKeyStoreBridge
    private val createdHashes = mutableListOf<String>()

    private class OfflineSpacesStubTransport : PlatformTransport {
        private data class RecordKey(val space: String, val collection: String, val rkey: String)
        private val lock = Any()
        private val records = LinkedHashMap<RecordKey, JSONObject>()

        override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse = synchronized(lock) {
            val uri = Uri.parse(request.url)
            val path = uri.path.orEmpty()
            when {
                path.endsWith("/xrpc/com.atproto.space.getSpace") -> PlatformHttpResponse(
                    status = 401u,
                    headers = emptyList<PlatformHttpHeader>(),
                    body = """{"error":"AuthMissing"}""".encodeToByteArray(),
                )
                path.endsWith("/xrpc/com.atproto.space.applyWrites") -> {
                    val bodyJson = request.body?.toString(Charsets.UTF_8).orEmpty().ifBlank { "{}" }
                    val parsed = JSONObject(bodyJson)
                    val space = parsed.optString("space", "")
                    val writes = parsed.optJSONArray("writes") ?: JSONArray()
                    for (i in 0 until writes.length()) {
                        val w = writes.optJSONObject(i) ?: continue
                        val op = w.optString("\$type", "")
                        val col = w.optString("collection", "")
                        val rkey = w.optString("rkey", "")
                        val key = RecordKey(space, col, rkey)
                        if (op.endsWith("#delete")) {
                            records.remove(key)
                        } else {
                            w.optJSONObject("value")?.let { records[key] = it }
                        }
                    }
                    PlatformHttpResponse(
                        status = 200u,
                        headers = emptyList<PlatformHttpHeader>(),
                        body = """{"results":[]}""".encodeToByteArray(),
                    )
                }
                path.endsWith("/xrpc/com.atproto.space.putRecord") ||
                    path.endsWith("/xrpc/com.atproto.space.createRecord") -> {
                    val bodyJson = request.body?.toString(Charsets.UTF_8).orEmpty().ifBlank { "{}" }
                    val parsed = JSONObject(bodyJson)
                    val space = parsed.optString("space", "")
                    val col = parsed.optString("collection", "")
                    val rkey = parsed.optString("rkey", "self")
                    parsed.optJSONObject("record")?.let {
                        records[RecordKey(space, col, rkey)] = it
                    }
                    val resp = JSONObject().put("uri", "$space/$col/$rkey")
                    PlatformHttpResponse(
                        status = 200u,
                        headers = emptyList<PlatformHttpHeader>(),
                        body = resp.toString().encodeToByteArray(),
                    )
                }
                path.endsWith("/xrpc/com.atproto.space.listRecords") -> {
                    val space = uri.getQueryParameter("space").orEmpty()
                    val col = uri.getQueryParameter("collection").orEmpty()
                    val arr = JSONArray()
                    for ((key, value) in records.entries) {
                        if (key.space == space && key.collection == col) {
                            arr.put(
                                JSONObject()
                                    .put("uri", "${key.space}/${key.collection}/${key.rkey}")
                                    .put("value", value)
                            )
                        }
                    }
                    val resp = JSONObject().put("records", arr)
                    PlatformHttpResponse(
                        status = 200u,
                        headers = emptyList<PlatformHttpHeader>(),
                        body = resp.toString().encodeToByteArray(),
                    )
                }
                path.endsWith("/xrpc/com.atproto.space.getRecord") -> {
                    val space = uri.getQueryParameter("space").orEmpty()
                    val col = uri.getQueryParameter("collection").orEmpty()
                    val rkey = uri.getQueryParameter("rkey").orEmpty()
                    val found = records[RecordKey(space, col, rkey)]
                    if (found != null) {
                        val resp = JSONObject()
                            .put("uri", "$space/$col/$rkey")
                            .put("value", found)
                        PlatformHttpResponse(
                            status = 200u,
                            headers = emptyList<PlatformHttpHeader>(),
                            body = resp.toString().encodeToByteArray(),
                        )
                    } else {
                        PlatformHttpResponse(
                            status = 404u,
                            headers = emptyList<PlatformHttpHeader>(),
                            body = """{"error":"RecordNotFound"}""".encodeToByteArray(),
                        )
                    }
                }
                else -> PlatformHttpResponse(
                    status = 200u,
                    headers = emptyList<PlatformHttpHeader>(),
                    body = "{}".encodeToByteArray(),
                )
            }
        }

        override fun connectRealtimeStream(homeDsEndpoint: String, cursorSeq: Long?) = Unit

        override fun disconnectRealtimeStream() = Unit
    }

    private val noopObserver = object : PlatformChangeObserver {
        override fun onChange(event: PlatformChangeEvent) = Unit
    }

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        storageRoot = File(context.cacheDir, "clean-slate-inst-${UUID.randomUUID()}").apply {
            mkdirs()
        }
        keyStoreBridge = AndroidKeyStoreBridge(context)
    }

    @After
    fun tearDown() {
        for (hash in createdHashes) {
            runCatching { keyStoreBridge.deleteAccountKeys(hash) }
        }
        createdHashes.clear()
        runCatching { storageRoot.deleteRecursively() }
    }

    @Test
    fun nativeJniSqlCipherKeystoreAndPostQuantumLabyrinthRoundTripOnDevice() {
        val aliceDid = "did:plc:aliceandroid${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val bobDid = "did:plc:bobandroid${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid).also(createdHashes::add)
        val bobHash = MlsSdkManager.accountDidHashHex(bobDid).also(createdHashes::add)
        val aliceDeviceId = "6f1c2a4e-8b3d-4c7a-9e21-5d0b8f3a7c14"
        val bobDeviceId = "a3e9d7b2-4f6c-4e18-b5a0-c2d1f8e6b937"

        val transport = OfflineSpacesStubTransport()

        val aliceClient = CatbirdMlsClient.open(
            config = CatbirdMlsClientConfig(
                storageRoot = storageRoot.absolutePath,
                accountDid = aliceDid,
                deviceId = aliceDeviceId,
                homeDsDid = "did:web:mlschat.catbird.blue",
                homeDsEndpoint = "https://mlschat.catbird.blue",
                pdsEndpoint = "https://swan.catbird.blue",
            ),
            keystore = keyStoreBridge,
            transport = transport,
            observer = noopObserver,
        )

        val bobClient = CatbirdMlsClient.open(
            config = CatbirdMlsClientConfig(
                storageRoot = storageRoot.absolutePath,
                accountDid = bobDid,
                deviceId = bobDeviceId,
                homeDsDid = "did:web:mlschat.catbird.blue",
                homeDsEndpoint = "https://mlschat.catbird.blue",
                pdsEndpoint = "https://swan.catbird.blue",
            ),
            keystore = keyStoreBridge,
            transport = transport,
            observer = noopObserver,
        )

        try {
            val mlsDir = File(storageRoot, "catbird-mls")
            val aliceDb = File(mlsDir, "$aliceHash.db")
            val bobDb = File(mlsDir, "$bobHash.db")
            assertTrue("Alice hashed SQLCipher DB must exist on disk", aliceDb.exists())
            assertTrue("Bob hashed SQLCipher DB must exist on disk", bobDb.exists())

            val fileNames = storageRoot.walkTopDown().map { it.name }.toList()
            assertFalse(
                "Zero raw DID substrings permitted on disk (I8)",
                fileNames.any { it.contains("aliceandroid") || it.contains("bobandroid") },
            )

            // Enroll Labyrinth + verify I16 hybrid CPace + ML-KEM-768 OTC over JNI.
            val receipt = aliceClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue("Labyrinth backup must activate on enrollment", receipt.labyrinthBackupEnabled)
            val status = aliceClient.labyrinthStatus()
            assertEquals(1uL, status.epochSeq)

            val offer = aliceClient.initiateOtcPairing()
            assertEquals(6, offer.sixDigitCode.filter { it.isDigit() }.length)
            val completion = aliceClient.completeOtcPairing(offer.sixDigitCode)
            assertEquals(1184u, completion.initiatorMlkem768EkLen)
            assertEquals(1088u, completion.responderMlkem768CtLen)
            assertEquals(2uL, completion.newEpochSeq)

            // Verify I9 PASSIVE background checkpoint/close + foreground reopen on-device.
            val bgReport = aliceClient.prepareForBackground()
            assertTrue("I9 prepareForBackground must close DB handle", bgReport.handleClosed)

            // Verify I8 SQLCipher 4 layout on disk after checkpoint:
            // - Bytes 0..16 are plaintext "SQLite format 3\u0000" (`cipher_plaintext_header_size = 32`),
            // - Table names (`openmls_kv`), `owner_did` (`aliceDid`), and `device_id` (`aliceDeviceId`)
            //   NEVER appear in plaintext in `.db` or `.db-wal`.
            val rawDbText = aliceDb.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(
                "Bytes 0..16 must carry 32-byte plaintext SQLite header for WAL compatibility (I8)",
                rawDbText.startsWith("SQLite format 3\u0000"),
            )
            val walFile = File(mlsDir, "$aliceHash.db-wal")
            val rawWalText = if (walFile.exists()) walFile.readBytes().toString(Charsets.ISO_8859_1) else ""
            for (secretSubstring in listOf(aliceDid, "openmls_kv", "labyrinth_state", aliceDeviceId)) {
                assertFalse(
                    "SQLCipher page encryption must hide '$secretSubstring' in .db (I8)",
                    rawDbText.contains(secretSubstring),
                )
                assertFalse(
                    "SQLCipher WAL encryption must hide '$secretSubstring' in .db-wal (I8)",
                    rawWalText.contains(secretSubstring),
                )
            }

            aliceClient.resumeFromBackground()
            assertEquals(2uL, aliceClient.labyrinthStatus().epochSeq)
            aliceClient.close()

            // Deleting the wrapped key in AndroidKeyStore and attempting to reopen the encrypted
            // DB with a newly generated key MUST fail authentication (`SQLITE_NOTADB`).
            keyStoreBridge.deleteAccountKeys(aliceHash)
            val wrongKeyOpen = runCatching {
                CatbirdMlsClient.open(
                    config = CatbirdMlsClientConfig(
                        storageRoot = storageRoot.absolutePath,
                        accountDid = aliceDid,
                        deviceId = aliceDeviceId,
                        homeDsDid = "did:web:mlschat.catbird.blue",
                        homeDsEndpoint = "https://mlschat.catbird.blue",
                        pdsEndpoint = "https://swan.catbird.blue",
                    ),
                    keystore = keyStoreBridge,
                    transport = transport,
                    observer = noopObserver,
                )
            }
            assertTrue(
                "Opening SQLCipher DB after wiping AndroidKeyStore key must fail authentication (I8)",
                wrongKeyOpen.isFailure,
            )
        } finally {
            runCatching { aliceClient.close() }
            runCatching { bobClient.close() }
        }
    }
}

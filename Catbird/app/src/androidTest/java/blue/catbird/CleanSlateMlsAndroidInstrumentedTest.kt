package blue.catbird

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.AndroidPlatformTransport
import blue.catbird.mls.CatbirdFirebaseMessagingService
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CatbirdMlsClientConfig
import blue.catbird.mls.CircleKeyWrapRequest
import blue.catbird.mls.CirclePostOpenRequest
import blue.catbird.mls.CirclePostSealRequest
import blue.catbird.mls.CircleRosterConfirmRequest
import blue.catbird.mls.MlsProtocolTestTransport
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.PlatformChangeEvent
import blue.catbird.mls.PlatformChangeObserver
import blue.catbird.mls.PlatformHttpRequest
import blue.catbird.mls.PushWakePayload
import com.google.crypto.tink.subtle.Ed25519Verify
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator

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

    private val noopObserver =
        object : PlatformChangeObserver {
            override fun onChange(event: PlatformChangeEvent) = Unit
        }

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        storageRoot =
            File(context.cacheDir, "clean-slate-inst-${UUID.randomUUID()}").apply {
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
    fun packagedNativeLibraryReopensEncryptedAccountOnDevice() {
        val did = "did:plc:cccccccccccccccccccccccc"
        val hash = MlsSdkManager.accountDidHashHex(did).also(createdHashes::add)
        val config =
            CatbirdMlsClientConfig(
                storageRoot = storageRoot.absolutePath,
                accountDid = did,
                deviceId = "8e0d642a-52ba-418d-8084-73f82ee955ba",
                homeDsDid = "did:web:ds.example.invalid",
                homeDsEndpoint = "https://ds.example.invalid",
                pdsEndpoint = "https://pds.example.invalid",
            )
        val transport =
            MlsProtocolTestTransport(
                pdsHostToDid = mapOf("pds.example.invalid" to did),
                didToPdsEndpoint = mapOf(did to config.pdsEndpoint),
            )

        fun open() = CatbirdMlsClient.open(config, keyStoreBridge, transport, noopObserver)

        open().use { client ->
            assertEquals(did, client.accountDid())
            assertEquals(hash, client.accountDidHash())
            assertTrue(client.prepareForBackground().handleClosed)
            val db = File(storageRoot, "catbird-mls/$hash.db")
            assertTrue(db.isFile)
            assertFalse(db.readBytes().toString(Charsets.ISO_8859_1).contains(did))
            client.resumeFromBackground()
            assertFalse(client.isHandleClosed())
        }

        open().use { client ->
            assertTrue(client.listConversations(null, 10u).isEmpty())
        }
        keyStoreBridge.deleteAccountKeys(hash)
        val error = runCatching { open().close() }.exceptionOrNull()
        assertTrue(
            "SQLCipher must reject a replacement key: $error",
            error is blue.catbird.mls.MlsException.InvalidInput && error.message.orEmpty().contains("SQLCipher"),
        )
    }

    @Test
    fun optedInSessionPublishesDeviceAndKeyPackagesAndEstablishesBackup() {
        val did = "did:plc:dddddddddddddddddddddddd"
        val pds = "https://opt-in.pds.example.invalid"
        createdHashes += MlsSdkManager.accountDidHashHex(did)
        val fixture = MlsProtocolTestTransport(mapOf("opt-in.pds.example.invalid" to did), mapOf(did to pds))
        val manager =
            MlsSdkManager.forTesting(
                storageRoot,
                File(storageRoot, "databases"),
                keyStoreBridge,
                AndroidPlatformTransport(OkHttpClient(), { null }),
                { false },
            )
        manager.openClientOverride = { config, keys, _, observer ->
            uniffi.catbird_android_fixture.openFixture(config, keys, fixture, observer)
        }
        val evidence = blue.catbird.mls.MlsSessionEvidence(pds, pds, true, MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
        try {
            assertTrue(manager.onAccountSessionAvailable(did, evidence))
            assertTrue(fixture.exercisedRoutes().isEmpty())
            manager.setMlsChatEnabled(true)
            assertTrue(manager.onAccountSessionAvailable(did, evidence))
            manager.enrollChatDeviceIfEligible(did)
            assertTrue(
                fixture.exercisedRoutes().containsAll(
                    listOf(
                        "blue.catbird.chat.enrollDevice",
                        "com.atproto.repo.createRecord",
                        "blue.catbird.chat.publishDirectRequestKeys",
                        "blue.catbird.chat.replenishKeyPackages",
                    ),
                ),
            )
            assertTrue(manager.fetchOwnDeviceInventory().any { it.isCurrentDevice })
            assertTrue(manager.enableLabyrinthBackup().archiveEstablished)
            fixture.assertLiveProtocolExercised()
        } finally {
            manager.closeActiveClient()
        }
    }

    @Test
    fun nativeJniSqlCipherKeystoreAndPostQuantumLabyrinthRoundTripOnDevice() {
        val aliceDid = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
        val bobDid = "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid).also(createdHashes::add)
        val bobHash = MlsSdkManager.accountDidHashHex(bobDid).also(createdHashes::add)
        val aliceDeviceId = "6f1c2a4e-8b3d-4c7a-9e21-5d0b8f3a7c14"
        val bobDeviceId = "a3e9d7b2-4f6c-4e18-b5a0-c2d1f8e6b937"

        val transport =
            MlsProtocolTestTransport(
                pdsHostToDid = mapOf("alice.pds.example.invalid" to aliceDid, "bob.pds.example.invalid" to bobDid),
                didToPdsEndpoint =
                    mapOf(
                        aliceDid to "https://alice.pds.example.invalid",
                        bobDid to "https://bob.pds.example.invalid",
                    ),
            )

        val aliceClient =
            uniffi.catbird_android_fixture.openFixture(
                config =
                    CatbirdMlsClientConfig(
                        storageRoot = storageRoot.absolutePath,
                        accountDid = aliceDid,
                        deviceId = aliceDeviceId,
                        homeDsDid = "did:web:mlschat.catbird.blue",
                        homeDsEndpoint = "https://mlschat.catbird.blue",
                        pdsEndpoint = "https://alice.pds.example.invalid",
                    ),
                keystore = keyStoreBridge,
                transport = transport,
                observer = noopObserver,
            )

        val bobClient =
            uniffi.catbird_android_fixture.openFixture(
                config =
                    CatbirdMlsClientConfig(
                        storageRoot = storageRoot.absolutePath,
                        accountDid = bobDid,
                        deviceId = bobDeviceId,
                        homeDsDid = "did:web:mlschat.catbird.blue",
                        homeDsEndpoint = "https://mlschat.catbird.blue",
                        pdsEndpoint = "https://bob.pds.example.invalid",
                    ),
                keystore = keyStoreBridge,
                transport = transport.forAccount(bobDid),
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
                fileNames.any { it.contains(aliceDid) || it.contains(bobDid) },
            )

            // Enroll Labyrinth + verify I16 hybrid CPace + ML-KEM-768 OTC over JNI.
            val receipt = aliceClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue("Labyrinth backup must activate on enrollment", receipt.labyrinthBackupEnabled)
            val status = aliceClient.labyrinthStatus()
            assertEquals(1uL, status.epochSeq)

            assertTrue(aliceClient.listDevices().any { it.deviceId == aliceDeviceId && it.isCurrentDevice })
            assertTrue(bobClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES).labyrinthBackupEnabled)
            assertTrue(requireNotNull(aliceClient.prepareLabyrinthArchive()).archiveEstablished)
            assertTrue(requireNotNull(bobClient.prepareLabyrinthArchive()).archiveEstablished)
            verifyCirclePost(aliceClient, bobClient, aliceDid, bobDid, transport)

            val offer = aliceClient.initiateOtcPairing()
            assertEquals(6, offer.sixDigitCode.filter { it.isDigit() }.length)
            // A second device for the same account needs its own directory and key material.
            val companionKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val completion =
                uniffi.catbird_android_fixture
                    .openFixture(
                        config =
                            CatbirdMlsClientConfig(
                                storageRoot = File(storageRoot, "companion").absolutePath,
                                accountDid = aliceDid,
                                deviceId = "a11ce005-0000-4000-8000-000000000099",
                                homeDsDid = "did:web:mlschat.catbird.blue",
                                homeDsEndpoint = "https://mlschat.catbird.blue",
                                pdsEndpoint = "https://alice.pds.example.invalid",
                            ),
                        keystore = AndroidKeyStoreBridge.inMemoryForTesting(companionKey),
                        transport = transport,
                        observer = noopObserver,
                    ).use { companion ->
                        assertTrue(companion.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES).labyrinthBackupEnabled)
                        val session = companion.startOtcPairing(offer.sixDigitCode)
                        aliceClient.respondOtcPairing(session.sessionIdHex, null)
                        companion.completeOtcPairing(offer.sixDigitCode)
                    }
            assertEquals(1184u, completion.initiatorMlkem768EkLen)
            assertEquals(1088u, completion.responderMlkem768CtLen)
            assertEquals(1uL, completion.newEpochSeq)
            transport.assertLiveProtocolExercised()

            // Verify I9 PASSIVE background checkpoint/close + foreground reopen on-device.
            val responderEpoch = aliceClient.labyrinthStatus().epochSeq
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
            assertEquals(responderEpoch, aliceClient.labyrinthStatus().epochSeq)
            aliceClient.close()

            // Deleting the wrapped key in AndroidKeyStore and attempting to reopen the encrypted
            // DB with a newly generated key MUST fail authentication (`SQLITE_NOTADB`).
            keyStoreBridge.deleteAccountKeys(aliceHash)
            val wrongKeyOpen =
                runCatching {
                    uniffi.catbird_android_fixture.openFixture(
                        config =
                            CatbirdMlsClientConfig(
                                storageRoot = storageRoot.absolutePath,
                                accountDid = aliceDid,
                                deviceId = aliceDeviceId,
                                homeDsDid = "did:web:mlschat.catbird.blue",
                                homeDsEndpoint = "https://mlschat.catbird.blue",
                                pdsEndpoint = "https://alice.pds.example.invalid",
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

    @Test
    fun signedBackgroundCatchUpVerifiesGenuineEntryAndRejectsForgedReceipt() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val fixture = JSONObject(assets.open("signed-push/wake.json").bufferedReader().use { it.readText() })
        val hash = fixture.getString("accountHash")
        val device = fixture.getString("deviceId")
        val conversation = fixture.getString("conversationId")
        val cursor = fixture.getLong("afterSeq")
        val directory = File(storageRoot, "catbird-mls").also { it.mkdirs() }
        assets.open("signed-push/receiver.db").use { input ->
            File(directory, "$hash.db").outputStream().use { input.copyTo(it) }
        }
        val keystore =
            object : blue.catbird.mls.PushKeystore {
                override fun loadDbKey(accountDidHash: String): ByteArray {
                    check(accountDidHash == hash)
                    return Base64.getDecoder().decode(fixture.getString("dbKey"))
                }

                override fun loadSignatureKeypair(keyId: String): ByteArray? = null

                override fun loadCachedChatDpopToken(accountDidHash: String) = "fixture-service-token".takeIf { accountDidHash == hash }
            }
        val wake =
            PushWakePayload(
                "application",
                conversation,
                0,
                cursor + 1,
                fixture.getString("messageId"),
                hash,
                true,
                fixture.getString("senderDid"),
                null,
            )
        val signer = Ed25519Verify(Base64.getDecoder().decode(fixture.getString("readerKey")))
        val query = "actorDeviceId=$device&afterSeq=$cursor&conversationId=$conversation&limit=25"
        for (forged in listOf(true, false)) {
            verifySignedCatchUpAttempt(
                fixture = fixture,
                directory = directory,
                keystore = keystore,
                wake = wake,
                signer = signer,
                query = query,
                device = device,
                forged = forged,
            )
        }
    }

    private fun verifySignedCatchUpAttempt(
        fixture: JSONObject,
        directory: File,
        keystore: blue.catbird.mls.PushKeystore,
        wake: PushWakePayload,
        signer: Ed25519Verify,
        query: String,
        device: String,
        forged: Boolean,
    ) {
        val captured = AtomicReference<Request>()
        val entries = org.json.JSONArray(fixture.getJSONArray("entries").toString())
        if (forged) {
            entries.getJSONObject(0).getJSONObject("sequencerReceipt").put(
                "signature",
                Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(64)),
            )
        }
        val http =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    captured.set(request)
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(JSONObject().put("entries", entries).toString().toResponseBody())
                        .build()
                }.build()
        val transport = AndroidPlatformTransport(http, { error("Push must use its cached token") }, "https://push.example.invalid")
        val preview =
            CatbirdFirebaseMessagingService.processWakeSafely(
                storageRoot = directory.absolutePath,
                keystore = keystore,
                transport = transport,
                wake = wake,
                timeoutMs = 10_000,
            )
        val request = checkNotNull(captured.get()) { "Background notification did not request an entry" }
        assertEquals("https://push.example.invalid/xrpc/blue.catbird.chat.getEntries?$query", request.url.toString())
        assertEquals("Bearer fixture-service-token", request.header("Authorization"))
        val claimBytes = Base64.getUrlDecoder().decode(checkNotNull(request.header("catbird-chat-read")))
        val claim = JSONObject(claimBytes.decodeToString())
        assertEquals(query, claim.getString("query"))
        assertEquals("blue.catbird.chat.getEntries", claim.getString("nsid"))
        assertEquals(fixture.getString("actorDid"), claim.getString("did"))
        assertEquals(device, claim.getString("deviceId"))
        val sig = Base64.getUrlDecoder().decode(checkNotNull(request.header("catbird-chat-read-signature")))
        signer.verify(sig, "CATBIRD-CHAT-READ\u0000".encodeToByteArray() + claimBytes)
        assertEquals(!forged, preview.receiptVerified)
        assertEquals(forged, preview.fallbackGeneric)
        assertEquals(!forged, preview.body.contains("genuine-receipt-verified-body"))
    }

    private fun verifyCirclePost(
        owner: CatbirdMlsClient,
        member: CatbirdMlsClient,
        ownerDid: String,
        memberDid: String,
        transport: MlsProtocolTestTransport,
    ) {
        val circleId = "3kcircleid22a"
        val space = "at:space/$ownerDid/blue.catbird.circle.encrypted/$circleId"
        val postUri = "at://$ownerDid/blue.catbird.circle.post/3kpost0000001"
        val created = "2026-11-07T12:00:00.000Z"
        owner.confirmCircleRoster(
            CircleRosterConfirmRequest(
                circleId = circleId,
                spaceUri = space,
                approvedDids = listOf(memberDid),
                rejectedDids = emptyList(),
                serverMemberDids = emptyList(),
                newMembersSeeHistory = true,
                serverHighestKeyVersion = 0uL,
            ),
        )
        val key = owner.circleKeyGenerate()
        val wrapped =
            owner.circleKeyWrap(
                CircleKeyWrapRequest(
                    circleId = circleId,
                    keyVersion = null,
                    spaceUri = space,
                    reason = "created",
                    serverMemberDids = listOf(memberDid),
                    serverHighestKeyVersion = 0uL,
                    createdAt = created,
                ),
                key,
            )
        assertEquals(1uL, wrapped.keyVersion)
        assertTrue(wrapped.excludedDids.isEmpty())
        val memberKey = requireNotNull(member.circleKeyOpen(wrapped.recordJson, space, ownerDid)).circleKey
        assertArrayEquals(key, memberKey)

        val text = "Private circle post from Android"
        val post = JSONObject().put("\$type", "app.bsky.feed.post").put("text", text).put("createdAt", created)
        val payload = JSONObject().put("post", post).put("media", org.json.JSONArray()).put("created_at", created)
        val encrypted =
            owner.circlePostSeal(
                CirclePostSealRequest(circleId, 1uL, key, postUri, ownerDid, created, payload.toString(), null, emptyList()),
            )
        assertFalse(encrypted.contains(text))
        val mailboxUrl =
            "https://alice.pds.example.invalid/xrpc/com.atproto.repo.getRecord" +
                "?repo=$ownerDid&collection=blue.catbird.partridge.mailboxKeys&rkey=self"
        val mailbox = transport.executeHttp(PlatformHttpRequest("GET", mailboxUrl, emptyList(), null))
        assertEquals(200, mailbox.status.toInt())
        val epoch = JSONObject(mailbox.body.decodeToString()).getJSONObject("value").toString()
        val open = CirclePostOpenRequest(encrypted, postUri, ownerDid, memberKey, epoch)
        assertEquals(text, JSONObject(member.circlePostOpen(open)).getJSONObject("post").getString("text"))
        assertTrue(runCatching { member.circlePostOpen(open.copy(circleKey = member.circleKeyGenerate())) }.isFailure)
    }
}

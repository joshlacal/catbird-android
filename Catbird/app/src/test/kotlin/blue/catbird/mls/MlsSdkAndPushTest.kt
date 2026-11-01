package blue.catbird.mls

import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class MlsSdkAndPushTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testWrappingKey(): SecretKey {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256)
        return generator.generateKey()
    }

    @Test
    fun `pre-cutover wipe deletes Room mls_database and legacy sqlite artifacts while preserving catbird_app_db`() {
        val filesRoot = tempFolder.newFolder("files")
        val databasesDir = tempFolder.newFolder("databases")

        val appDb = File(databasesDir, "catbird_app.db").apply { writeText("keep-app-db") }
        val appDbWal = File(databasesDir, "catbird_app.db-wal").apply { writeText("keep-app-wal") }
        val roomMlsDb = File(databasesDir, "mls_database_did_plc_alice.db").apply { writeText("legacy-room") }
        val roomMlsWal = File(databasesDir, "mls_database_did_plc_alice.db-wal").apply { writeText("legacy-wal") }
        val legacyDir = File(filesRoot, "mls-state").apply { mkdirs() }
        val legacySqlite = File(legacyDir, "old.sqlite").apply { writeText("legacy-sqlite") }
        val catbirdMlsDir = File(filesRoot, "catbird-mls").apply { mkdirs() }
        val legacyLease = File(catbirdMlsDir, "did.lease").apply { writeText("lease") }
        val legacyAccounts = File(catbirdMlsDir, "accounts.json").apply { writeText("{}") }

        val wipedCount = MlsSdkManager.wipePreCutoverAndroidArtifacts(
            filesDir = filesRoot,
            databasesDir = databasesDir,
        )

        assertTrue("expected pre-cutover artifacts to be removed", wipedCount >= 5)
        assertTrue("catbird_app.db must survive", appDb.exists())
        assertTrue("catbird_app.db-wal must survive", appDbWal.exists())
        assertFalse("Room mls_database must be deleted", roomMlsDb.exists())
        assertFalse("Room mls_database-wal must be deleted", roomMlsWal.exists())
        assertFalse("legacy mls-state sqlite must be deleted", legacySqlite.exists())
        assertFalse("legacy .lease file must be deleted", legacyLease.exists())
        assertFalse("legacy accounts.json must be deleted", legacyAccounts.exists())
    }

    @Test
    fun `default-off ctl2 gate prevents any SDK open or HTTP call until user opts in`() {
        val filesRoot = tempFolder.newFolder("ctl2-files")
        var httpCalls = 0
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                httpCalls += 1
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val transport = AndroidPlatformTransport(okHttpClient = okHttp, authHeaderProvider = { null })
        val manager = MlsSdkManager.forTesting(
            filesDir = filesRoot,
            databasesDir = tempFolder.newFolder("ctl2-dbs"),
            keyStore = keyStore,
            transport = transport,
            mlsOptInProvider = { false },
        )

        assertFalse("MLS must default to off per ctl #2", manager.isMlsChatEnabled())
        manager.onAccountSessionAvailable(
            did = "did:plc:alice123",
            pdsEndpoint = "https://pds.example",
            grantedScopes = listOf("atproto"),
        )

        assertEquals("zero HTTP calls when MLS is off", 0, httpCalls)
        val mlsDir = File(filesRoot, "catbird-mls")
        assertTrue(
            "zero SQLite DB files created when MLS is off",
            !mlsDir.exists() || mlsDir.listFiles().orEmpty().isEmpty(),
        )
    }

    @Test
    fun `I15 Spaces eligibility returns unavailable with Bluesky DMs active when PDS or scopes lack Spaces`() {
        val noPdsSpaces = MlsSdkManager.evaluateAccountSpacesEligibility(
            accountDid = "did:plc:alice123",
            pdsEndpoint = "https://bsky.social",
            pdsSupportsSpaces = false,
            grantedOauthScopes = listOf("atproto", "transition:chat.bsky"),
        )
        assertFalse(noPdsSpaces.eligible)
        assertTrue("Bluesky DMs must remain available when Spaces is unsupported", noPdsSpaces.blueskyDmsAvailable)
        assertEquals(SpacesUnavailableReason.PdsDoesNotSupportSpaces, noPdsSpaces.reason)
        assertTrue(noPdsSpaces.userMessage.isNotBlank())

        val missingScopes = MlsSdkManager.evaluateAccountSpacesEligibility(
            accountDid = "did:plc:alice123",
            pdsEndpoint = "https://swan.catbird.blue",
            pdsSupportsSpaces = true,
            grantedOauthScopes = listOf("atproto", "transition:chat.bsky"),
        )
        assertFalse(missingScopes.eligible)
        assertTrue(missingScopes.blueskyDmsAvailable)
        assertTrue(missingScopes.reason is SpacesUnavailableReason.MissingOAuthScopes)

        val fullEligible = MlsSdkManager.evaluateAccountSpacesEligibility(
            accountDid = "did:plc:alice123",
            pdsEndpoint = "https://swan.catbird.blue",
            pdsSupportsSpaces = true,
            grantedOauthScopes = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES,
        )
        assertTrue("Full Spaces PDS + scopes must be eligible", fullEligible.eligible)
        assertEquals(SpacesUnavailableReason.Available, fullEligible.reason)
    }

    @Test
    fun `AndroidPlatformTransport preserves Atproto-Space-Mac and Atproto-Space-Credential headers`() {
        var observedCredentialHeader: String? = null
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                observedCredentialHeader = chain.request().header("Atproto-Space-Credential")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .headers(
                        Headers.headersOf(
                            "atproto-space-mac",
                            "v1:deadbeefcafebabe",
                            "Content-Type",
                            "application/json",
                        )
                    )
                    .body("""{"ok":true}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val transport = AndroidPlatformTransport(
            okHttpClient = okHttp,
            authHeaderProvider = { "DPoP token-xyz" },
        )

        val response = transport.executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = "https://swan.catbird.blue/xrpc/com.atproto.space.getRecord",
                headers = listOf(
                    PlatformHttpHeader(name = "Atproto-Space-Credential", value = "cred-123"),
                ),
                body = null,
            )
        )

        assertEquals("cred-123", observedCredentialHeader)
        assertEquals(200.toUShort(), response.status)
        val spaceMacHeader = response.headers.firstOrNull {
            it.name.equals("Atproto-Space-Mac", ignoreCase = true)
        }
        assertNotNull("Atproto-Space-Mac header must survive OkHttp bridge", spaceMacHeader)
        assertEquals("v1:deadbeefcafebabe", spaceMacHeader?.value)
    }

    @Test
    fun `AndroidKeyStoreBridge wraps 32-byte DB keys per account hash and enforces I10 token expiry`() {
        var nowMs = 1_700_000_000_000L
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(
            wrappingKey = testWrappingKey(),
            clockMs = { nowMs },
        )

        val aliceHash = MlsSdkManager.accountDidHashHex("DID:PLC:Alice123")
        val bobHash = MlsSdkManager.accountDidHashHex("did:plc:bob456")

        val aliceKey1 = bridge.loadOrCreateDbKey(aliceHash)
        val aliceKey2 = bridge.loadDbKey(aliceHash)
        val bobKey = bridge.loadOrCreateDbKey(bobHash)

        assertEquals(32, aliceKey1.size)
        assertArrayEquals("DB key must round-trip deterministically after AES-GCM unwrap", aliceKey1, aliceKey2)
        assertFalse("Different DIDs must never share DB keys", aliceKey1.contentEquals(bobKey))

        bridge.storeCachedChatDpopToken(aliceHash, "jwt-valid", expiresAtMs = nowMs + 60_000L)
        assertEquals("jwt-valid", bridge.loadCachedChatDpopToken(aliceHash))

        // Advance past expiry (I10: expired chat-dpop tokens must never be returned or refreshed in push path).
        nowMs += 61_000L
        assertNull("Expired chat-dpop token must return null (I10)", bridge.loadCachedChatDpopToken(aliceHash))

        bridge.deleteAccountKeys(aliceHash)
        bridge.storeSignatureKeypair("$aliceHash:sig", byteArrayOf(1, 2, 3, 4))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), bridge.loadSignatureKeypair("$aliceHash:sig"))
        bridge.deleteAccountKeys(aliceHash)
        assertNull(bridge.loadSignatureKeypair("$aliceHash:sig"))
    }

    @Test
    fun `FCM push wake payload parsing, push gateway domain separation, and I10 generic fallback`() {
        val accountHash = MlsSdkManager.accountDidHashHex("did:plc:alice123")
        val data = mapOf(
            "kind" to "chat.entry",
            "conversation_id" to "convo-1",
            "generation" to "2",
            "entry_seq" to "42",
            "message_id" to "msg-42",
            "recipient_account_hash" to accountHash,
            "fetch_required" to "true",
            "sender_did" to "did:plc:bob456",
        )

        val wake = CatbirdFirebaseMessagingService.parsePushWakePayload(data)
        assertNotNull(wake)
        assertEquals("convo-1", wake!!.conversationId)
        assertEquals(2L, wake.generation)
        assertEquals(42L, wake.entrySeq)
        assertEquals("msg-42", wake.messageId)
        assertEquals(accountHash, wake.recipientAccountHash)
        assertTrue(wake.fetchRequired)

        // Domain-separated CATBIRD-CHAT-PUSH-GATEWAY\0 signing input (Spec §6.2).
        val signingInput = MlsSdkManager.buildPushGatewaySigningPayload(
            gatewayDid = "did:web:api.catbird.blue",
            pushKeyId = "pk-123",
            accountDid = "did:plc:alice123",
            deviceId = "dev-1",
        )
        val prefix = "CATBIRD-CHAT-PUSH-GATEWAY\u0000".encodeToByteArray()
        assertTrue(
            "Signing input must begin with CATBIRD-CHAT-PUSH-GATEWAY\\0 domain separator",
            signingInput.copyOfRange(0, prefix.size).contentEquals(prefix),
        )

        // I10 fallback when cached chat-dpop token is missing/expired and no native .so is loaded in JVM test:
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val fallback = CatbirdFirebaseMessagingService.processWakeSafely(
            storageRoot = tempFolder.newFolder("push-root").absolutePath,
            keystore = keyStore,
            transport = null,
            wake = wake,
        )
        assertTrue("Missing token/DB in push path must cleanly render generic fallback", fallback.fallbackGeneric)
        assertEquals("New encrypted message", fallback.body)
    }

    @Test
    fun `Labyrinth outbox queue, kick rescue, and mailbox restore APIs compile and fail closed when inactive`() {
        val payload = QueuedLabyrinthArchivePayload(
            version = 1u.toUByte(),
            messageId = "msg-1",
            conversationId = "convo-1",
            groupIdHex = "010203",
            epoch = 0L,
            seq = 1L,
            senderDid = "did:plc:alice123",
            senderDeviceId = "dev-1",
            sequencerDid = "did:web:chat.catbird.blue",
            spaceUri = null,
            plaintextJson = """{"text":"hello"}""",
            labyrinthFrameJson = """{"text":"hello"}""",
            mlsCiphertextB64 = "AQID",
            frameNonceB64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            createdAtMs = 1_700_000_000_000L,
        )
        assertEquals("msg-1", payload.messageId)

        var httpCalls = 0
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                httpCalls += 1
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val manager = MlsSdkManager.forTesting(
            filesDir = tempFolder.newFolder("labyrinth-inactive-files"),
            databasesDir = tempFolder.newFolder("labyrinth-inactive-dbs"),
            keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
            transport = AndroidPlatformTransport(okHttpClient = okHttp, authHeaderProvider = { null }),
            mlsOptInProvider = { false },
        )

        assertTrue(manager.listPendingLabyrinthQueue("convo-1", 25u).isEmpty())
        manager.resumeFromBackground()
        assertEquals("resumeFromBackground when disabled must make zero HTTP calls", 0, httpCalls)

        for (call in listOf<() -> Any>(
            { manager.flushLabyrinthQueue() },
            { manager.rescueConversationOnKick("convo-1") },
            { manager.restoreConversationFromOwnerMailbox("convo-1") },
        )) {
            val err = runCatching(call).exceptionOrNull()
            assertTrue("Expected IllegalStateException when client is inactive, got $err", err is IllegalStateException)
        }
    }

    @Test
    fun `OutboxDrainCoalescer preserves post-resume drain wakeup when pre-background pass races resume`() {
        val coalescer = OutboxDrainCoalescer()
        var handleClosed = false

        // 1. Initial send schedules worker W1.
        assertTrue(coalescer.requestDrain { handleClosed })
        assertFalse("Concurrent send must coalesce onto active worker", coalescer.requestDrain { handleClosed })
        assertTrue(coalescer.beginFirstIteration { handleClosed })

        // 2. App backgrounds while W1 is mid-HTTP: handle closes and coalescer suspends.
        coalescer.setSuspended(true)
        handleClosed = true
        assertFalse("Suspended coalescer must reject drain requests", coalescer.requestDrain { handleClosed })

        // 3. App immediately resumes on main thread BEFORE W1 finishes completeAndShouldRepeat:
        //    DB reopens (handleClosed = false), setSuspended(false), and resume schedules drain.
        handleClosed = false
        coalescer.setSuspended(false)
        assertFalse(
            "Resume while W1 is still finishing must set needsAnotherPass instead of spawning duplicate worker",
            coalescer.requestDrain { handleClosed },
        )

        // 4. W1 finishes its pre-background pass and checks live handle state atomically inside the lock:
        //    must observe reopened handle + needsAnotherPass == true and run the post-resume pass!
        assertTrue(
            "Post-resume drain wakeup must not be dropped when handle reopened before completeAndShouldRepeat",
            coalescer.completeAndShouldRepeat { handleClosed },
        )

        // 5. After the post-resume pass completes with no further requests, worker exits cleanly.
        assertFalse(coalescer.completeAndShouldRepeat { handleClosed })

        // 6. A fresh send after worker exit launches a new worker cleanly.
        assertTrue(coalescer.requestDrain { handleClosed })
    }
}

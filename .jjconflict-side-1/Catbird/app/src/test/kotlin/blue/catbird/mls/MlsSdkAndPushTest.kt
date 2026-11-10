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

        val oldScopeSession = MlsSdkManager.evaluateAccountSpacesEligibility(
            accountDid = "did:plc:alice123",
            pdsEndpoint = "https://swan.catbird.blue",
            pdsSupportsSpaces = true,
            grantedOauthScopes = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.take(4) + listOf(
                "space:blue.catbird.labyrinth.mailbox?manage=create&manage=delete",
                "space:blue.catbird.labyrinth.conversation?authority=*",
            ),
        )
        assertFalse("Sessions holding only retired Labyrinth scopes must re-authorize", oldScopeSession.eligible)
        assertEquals(
            SpacesUnavailableReason.MissingOAuthScopes(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.takeLast(2)),
            oldScopeSession.reason,
        )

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
            deviceId = "550e8400-e29b-41d4-a716-446655440000",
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
            expectedMemberDids = listOf("did:plc:alice123", "did:plc:bob456"),
            seq = 1L,
            senderDid = "did:plc:alice123",
            senderDeviceId = "550e8400-e29b-41d4-a716-446655440000",
            sequencerDid = "did:web:chat.catbird.blue",
            spaceUri = null,
            plaintextJson = """{"text":"hello"}""",
            labyrinthFrameJson = """{"text":"hello"}""",
            mlsCiphertextB64 = "AQID",
            frameNonceB64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            sequencerReceiptJson = null,
            originalSenderAttestationJson = null,
            createdAtMs = 1_700_000_000_000L,
        )
        assertEquals("msg-1", payload.messageId)
        assertTrue("Send-time roster must include the sender", payload.senderDid in payload.expectedMemberDids)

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

    @Test
    fun `CatbirdFirebaseMessagingService unwraps canonical nest FCM data catbird JSON envelope`() {
        val accountHash = MlsSdkManager.accountDidHashHex("did:plc:alice123")
        val nestData = mapOf(
            "catbird" to """
                {
                  "wakeKind": "applicationMessage",
                  "recipientAccountHash": "$accountHash",
                  "conversationId": "11111111-1111-4111-8111-111111111111",
                  "generation": 1,
                  "seq": 77,
                  "epoch": 4,
                  "ciphertext": "AQIDBA=="
                }
            """.trimIndent(),
        )

        val wake = CatbirdFirebaseMessagingService.parsePushWakePayload(nestData)
        assertNotNull("nest FCM data['catbird'] JSON must parse into PushWakePayload", wake)
        assertEquals("applicationMessage", wake!!.kind)
        assertEquals("11111111-1111-4111-8111-111111111111", wake.conversationId)
        assertEquals(1L, wake.generation)
        assertEquals(77L, wake.entrySeq)
        assertEquals(accountHash, wake.recipientAccountHash)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), wake.inlineCiphertext)
        assertFalse("inline ciphertext <=2200B must set fetchRequired=false", wake.fetchRequired)
    }

    @Test
    fun `CatbirdFirebaseMessagingService opens a sealed version 2 wake for the account its kid maps to`() {
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val alicePushKey = SealedWakeTestSupport.VECTOR_PUSH_KEY
        val bobPushKey = "Zm9yLWJvYi1vbmx5LXB1c2gta2V5LTAxMjM0NTY3ODk"
        bridge.storePushWakeKey("did:plc:alice123", alicePushKey)
        bridge.storePushWakeKey("did:plc:bob456", bobPushKey)

        val conversationId = "11111111-1111-4111-8111-111111111111"
        val inline = SealedWakeTestSupport.envelope(
            pushKey = bobPushKey,
            header = SealedWakeTestSupport.header(conversationId, seq = 77, fetchRequired = false, generation = 1),
            ciphertext = byteArrayOf(1, 2, 3, 4),
        )
        val wireData = mapOf("catbird" to inline.toString())
        assertFalse(
            "nothing the provider sees may name the conversation or the account",
            wireData.getValue("catbird").contains(conversationId) ||
                wireData.getValue("catbird").contains(MlsSdkManager.accountDidHashHex("did:plc:bob456")),
        )

        val wake = CatbirdFirebaseMessagingService.parsePushWakePayload(wireData, bridge::loadPushWakeKeyForKid)
        assertNotNull("a sealed wake for a stored pushKey must open", wake)
        assertEquals("applicationMessage", wake!!.kind)
        assertEquals(conversationId, wake.conversationId)
        assertEquals(1L, wake.generation)
        assertEquals(77L, wake.entrySeq)
        assertEquals("msg-77", wake.messageId)
        assertEquals(
            "recipientAccountHash is computed locally from the DID the kid maps to",
            MlsSdkManager.accountDidHashHex("did:plc:bob456"),
            wake.recipientAccountHash,
        )
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), wake.inlineCiphertext)
        assertFalse(wake.fetchRequired)
        assertNull(wake.senderDid)

        val fetchOnly = CatbirdFirebaseMessagingService.parsePushWakePayload(
            mapOf(
                "catbird" to SealedWakeTestSupport.envelope(
                    pushKey = alicePushKey,
                    header = SealedWakeTestSupport.header(conversationId, seq = 78, fetchRequired = true),
                ).toString(),
            ),
            bridge::loadPushWakeKeyForKid,
        )
        assertNotNull(fetchOnly)
        assertEquals(MlsSdkManager.accountDidHashHex("did:plc:alice123"), fetchOnly!!.recipientAccountHash)
        assertTrue(fetchOnly.fetchRequired)
        assertNull(fetchOnly.inlineCiphertext)

        // The opened wake goes down the unchanged version 1 path (I10 generic fallback here: no DB, no JNI).
        val preview = CatbirdFirebaseMessagingService.processWakeSafely(
            storageRoot = tempFolder.newFolder("sealed-push-root").absolutePath,
            keystore = bridge,
            transport = null,
            wake = wake,
        )
        assertTrue(preview.fallbackGeneric)
        assertEquals(conversationId, preview.conversationId)
    }

    @Test
    fun `sealed version 2 wake with an unknown kid or a failed open is dropped like an unparseable payload`() {
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val pushKey = SealedWakeTestSupport.VECTOR_PUSH_KEY
        val envelope = SealedWakeTestSupport.envelope(
            pushKey = pushKey,
            header = SealedWakeTestSupport.header("convo-1", seq = 5, fetchRequired = true),
        )
        val data = mapOf("catbird" to envelope.toString())
        val unparseable = CatbirdFirebaseMessagingService.parsePushWakePayload(mapOf("catbird" to "{not json"))
        assertNull(unparseable)

        assertNull(
            "unknown kid: no key stored yet",
            CatbirdFirebaseMessagingService.parsePushWakePayload(data, bridge::loadPushWakeKeyForKid),
        )
        assertNull(
            "no key lookup supplied",
            CatbirdFirebaseMessagingService.parsePushWakePayload(data),
        )

        bridge.storePushWakeKey("did:plc:alice123", pushKey)
        assertNotNull(CatbirdFirebaseMessagingService.parsePushWakePayload(data, bridge::loadPushWakeKeyForKid))

        // Sealed by the gateway for the iOS app id: known kid, but the open fails.
        val wrongApp = SealedWakeTestSupport.envelope(
            pushKey = pushKey,
            header = SealedWakeTestSupport.header("convo-1", seq = 5, fetchRequired = true),
            appId = "blue.catbird",
        )
        assertNull(
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                mapOf("catbird" to wrongApp.toString()),
                bridge::loadPushWakeKeyForKid,
            ),
        )

        // A version 2 object is never reinterpreted as version 1, even if clear fields are smuggled in.
        val smuggled = kotlinx.serialization.json.JsonObject(
            envelope + mapOf(
                "conversationId" to kotlinx.serialization.json.JsonPrimitive("convo-evil"),
                "recipientAccountHash" to kotlinx.serialization.json.JsonPrimitive("00"),
            ),
        )
        assertNull(
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                mapOf("catbird" to smuggled.toString()),
                bridge::loadPushWakeKeyForKid,
            ),
        )
    }

    @Test
    fun `AndroidKeyStoreBridge keeps one pushKey per account, replaces it on reissue and clears it on sign-out`() {
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val firstKey = SealedWakeTestSupport.VECTOR_PUSH_KEY
        val secondKey = "cmVpc3N1ZWQtcHVzaC1rZXktMDEyMzQ1Njc4OWFiY2RlZg"
        val firstKid = SealedWakeEnvelope.deriveKid(firstKey)
        val secondKid = SealedWakeEnvelope.deriveKid(secondKey)
        assertEquals("147038276a8a4cab", firstKid)

        bridge.storePushWakeKey(" did:plc:Alice123 ", firstKey)
        val stored = bridge.loadPushWakeKeyForKid(firstKid)
        assertNotNull(stored)
        assertEquals("did:plc:Alice123", stored!!.accountDid)
        assertEquals(firstKey, stored.pushKey)
        assertNull(bridge.loadPushWakeKeyForKid("ffffffffffffffff"))
        assertNull(bridge.loadPushWakeKeyForKid("not-a-kid"))

        // registerKey returned a new key: the old kid must stop resolving.
        bridge.storePushWakeKey("did:plc:alice123", secondKey)
        assertNull("replaced key's kid must be gone", bridge.loadPushWakeKeyForKid(firstKid))
        assertEquals(secondKey, bridge.loadPushWakeKeyForKid(secondKid)!!.pushKey)

        // A second account is untouched by the first account's sign-out.
        bridge.storePushWakeKey("did:plc:bob456", firstKey)
        bridge.deleteAccountKeys(MlsSdkManager.accountDidHashHex("did:plc:alice123"))
        assertNull("sign-out clears the pushKey and its kid index", bridge.loadPushWakeKeyForKid(secondKid))
        assertEquals("did:plc:bob456", bridge.loadPushWakeKeyForKid(firstKid)!!.accountDid)

        // Chat pushes disabled for the remaining account.
        bridge.deletePushWakeKey(MlsSdkManager.accountDidHashHex("did:plc:bob456"))
        assertNull(bridge.loadPushWakeKeyForKid(firstKid))
    }

    @Test
    fun `MlsSdkManager drops the pushKey when chat is switched off and when the account is purged`() {
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val manager = MlsSdkManager.forTesting(
            filesDir = tempFolder.newFolder("pushkey-files"),
            databasesDir = tempFolder.newFolder("pushkey-dbs"),
            keyStore = keyStore,
            transport = AndroidPlatformTransport(
                okHttpClient = OkHttpClient(),
                authHeaderProvider = { null },
            ),
            mlsOptInProvider = { false },
        )
        val pushKey = SealedWakeTestSupport.VECTOR_PUSH_KEY
        val kid = SealedWakeEnvelope.deriveKid(pushKey)

        keyStore.storePushWakeKey("did:plc:alice123", pushKey)
        manager.purgeAccountState("did:plc:alice123")
        assertNull("sign-out purge must clear the stored pushKey", keyStore.loadPushWakeKeyForKid(kid))

        keyStore.storePushWakeKey("did:plc:alice123", pushKey)
        manager.onAccountSessionAvailable(did = "did:plc:alice123")
        manager.setMlsChatEnabled(false)
        assertNull("disabling chat must clear the stored pushKey", keyStore.loadPushWakeKeyForKid(kid))
    }

    @Test
    fun `AndroidPlatformTransport decodes canonical mls-ds getEntries union JSON including payloadPruned`() {
        val wireJson = """
            {
              "conversationId": "11111111-1111-4111-8111-111111111111",
              "generation": 1,
              "entries": [
                {
                  "${'$'}type": "blue.catbird.chat.defs#applicationEntry",
                  "entryId": "entry-pruned-1",
                  "seq": 10,
                  "payloadPruned": true,
                  "signedRequest": {
                    "body": {
                      "actorDid": "did:plc:bob456",
                      "messageId": "msg-pruned-1",
                      "prior": { "epoch": 2 }
                    }
                  }
                },
                {
                  "${'$'}type": "blue.catbird.chat.defs#commitEntry",
                  "entryId": "entry-commit-2",
                  "seq": 11,
                  "payloadPruned": false,
                  "signedRequest": {
                    "body": {
                      "actorDid": "did:plc:bob456",
                      "prior": { "epoch": 2 },
                      "next": { "epoch": 3 },
                      "commit": {
                        "bytes": { "${'$'}bytes": "BQYHCA==" }
                      },
                      "metadataSnapshot": {
                        "coordinate": { "epoch": 3 },
                        "metadataVersion": 4,
                        "nonce": { "${'$'}bytes": "AAAAAAAAAAAAAAAA" },
                        "ciphertext": { "${'$'}bytes": "CQ0P" }
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val bundle = AndroidPlatformTransport.decodePushGetEntriesBundle(wireJson)
        assertEquals(2, bundle.entries.size)
        assertEquals(10L, bundle.entries[0].seq)
        assertEquals("entry-pruned-1", bundle.entries[0].entryId)
        assertEquals("did:plc:bob456", bundle.entries[0].senderDid)
        assertEquals(0, bundle.entries[0].mlsBytes.size)

        assertEquals(11L, bundle.entries[1].seq)
        assertEquals("entry-commit-2", bundle.entries[1].entryId)
        assertEquals("commit", bundle.entries[1].entryKind)
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), bundle.entries[1].mlsBytes)

        assertNotNull(bundle.metadataSnapshot)
        assertEquals(3L, bundle.metadataSnapshot!!.epoch)
        assertEquals(4L, bundle.metadataSnapshot!!.metadataVersion)
        assertArrayEquals(byteArrayOf(9, 13, 15), bundle.metadataSnapshot!!.ciphertext)
    }

    @Test
    fun `AndroidPlatformTransport scopes bearer auth by origin mints getServiceAuth for homeDs and normalizes UUIDv4 deviceId`() {
        val observedAuthByUrl = mutableMapOf<String, String?>()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                observedAuthByUrl[url] = chain.request().header("Authorization")
                val bodyJson = if (url.contains("/xrpc/com.atproto.server.getServiceAuth")) {
                    """{"token":"minted-ds-jwt-xyz"}"""
                } else {
                    """{"ok":true}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(bodyJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val aliceDid = "did:plc:alice123"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)
        // Seed legacy "android-<uuid>" to verify transparent migration to canonical 36-char lowercase UUIDv4.
        keyStore.storeSignatureKeypair(
            "$aliceHash:device_id",
            "android-550E8400-E29B-41D4-A716-446655440000".toByteArray(Charsets.UTF_8),
        )

        val transport = AndroidPlatformTransport(
            okHttpClient = okHttp,
            authHeaderProvider = { "Bearer nest-gateway-session-secret" },
            defaultHomeDsEndpoint = "https://chat.catbird.blue",
            pdsEndpointProvider = { "https://api.catbird.blue" },
            homeDsDidProvider = { "did:web:chat.catbird.blue#atproto_mls" },
            actorDeviceIdProvider = { "550e8400-e29b-41d4-a716-446655440000" },
        )

        // 1. Same-origin PDS/gateway call receives nest session token.
        transport.executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = "https://api.catbird.blue/xrpc/com.atproto.space.getRecord",
                headers = emptyList(),
                body = null,
            )
        )
        assertEquals(
            "Bearer nest-gateway-session-secret",
            observedAuthByUrl["https://api.catbird.blue/xrpc/com.atproto.space.getRecord"],
        )

        // 2. Home DS blue.catbird.chat.* call mints getServiceAuth against bare aud=did:web:chat.catbird.blue and sends minted JWT!
        transport.executeHttp(
            PlatformHttpRequest(
                method = "POST",
                url = "https://chat.catbird.blue/xrpc/blue.catbird.chat.acknowledgeEntries",
                headers = emptyList(),
                body = "{}".toByteArray(),
            )
        )
        val serviceAuthCall = observedAuthByUrl.keys.firstOrNull {
            it.startsWith("https://api.catbird.blue/xrpc/com.atproto.server.getServiceAuth?")
        }
        assertNotNull("Home DS call must mint getServiceAuth on pdsEndpoint", serviceAuthCall)
        assertTrue(
            "getServiceAuth aud must be bare service DID without fragment",
            serviceAuthCall!!.contains("aud=did%3Aweb%3Achat.catbird.blue") && !serviceAuthCall.contains("atproto_mls"),
        )
        assertEquals(
            "Bearer minted-ds-jwt-xyz",
            observedAuthByUrl["https://chat.catbird.blue/xrpc/blue.catbird.chat.acknowledgeEntries"],
        )

        // 3. Third-party origin NEVER receives nest session token!
        transport.executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = "https://untrusted.example/xrpc/com.atproto.repo.listRecords",
                headers = emptyList(),
                body = null,
            )
        )
        assertNull(
            "Third-party origin must never receive gateway bearer token",
            observedAuthByUrl["https://untrusted.example/xrpc/com.atproto.repo.listRecords"],
        )

        // 4. Verify MlsSdkManager canonicalizes legacy android-<uuid> deviceId to 36-char lowercase UUIDv4.
        val manager = MlsSdkManager.forTesting(
            filesDir = tempFolder.newFolder("uuid-files"),
            databasesDir = tempFolder.newFolder("uuid-dbs"),
            keyStore = keyStore,
            transport = transport,
            mlsOptInProvider = { false },
        )
        manager.onAccountSessionAvailable(did = aliceDid, pdsEndpoint = "https://api.catbird.blue")
        val normalizedDeviceId = manager.currentActorDeviceIdOrNull()
        assertEquals("550e8400-e29b-41d4-a716-446655440000", normalizedDeviceId)
    }

    @Test
    fun `registerPushKeyWithNestGateway mints getServiceAuth for direct PDS logins without leaking PDS token`() {
        val observedAuthByUrl = mutableMapOf<String, String?>()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                observedAuthByUrl[url] = chain.request().header("Authorization")
                val bodyJson = when {
                    url.contains("/xrpc/com.atproto.server.getServiceAuth") ->
                        """{"token":"minted-push-service-jwt"}"""
                    url.endsWith("/xrpc/blue.catbird.push.registerKey") ->
                        """{"appId":"blue.catbird.android","gatewayUrl":"https://api.catbird.blue","pushKey":"pk-test-1"}"""
                    else -> """{"ok":true}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(bodyJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val directPdsTransport = AndroidPlatformTransport(
            okHttpClient = okHttp,
            authHeaderProvider = { "Bearer direct-pds-access-secret" },
            defaultHomeDsEndpoint = "https://ds-other.example",
            pdsEndpointProvider = { "https://swan.example" },
            homeDsDidProvider = { "did:web:ds-other.example" },
            actorDeviceIdProvider = { "550e8400-e29b-41d4-a716-446655440000" },
        )

        val resp = MlsSdkManager.registerPushKeyWithNestGateway(
            transport = directPdsTransport,
            pdsEndpoint = "https://swan.example",
            deviceId = "550e8400-e29b-41d4-a716-446655440000",
            fcmToken = "fcm-tok-123",
        )
        assertEquals(200.toUShort(), resp.status)

        val serviceAuthCall = observedAuthByUrl.keys.firstOrNull {
            it.startsWith("https://swan.example/xrpc/com.atproto.server.getServiceAuth?")
        }
        assertNotNull("Direct-PDS FCM registration must call getServiceAuth on user PDS", serviceAuthCall)
        assertTrue(
            "getServiceAuth must target aud=did:web:api.catbird.blue and lxm=blue.catbird.push.registerKey",
            serviceAuthCall!!.contains("aud=did%3Aweb%3Aapi.catbird.blue") &&
                serviceAuthCall.contains("lxm=blue.catbird.push.registerKey"),
        )
        assertEquals("Bearer direct-pds-access-secret", observedAuthByUrl[serviceAuthCall])
        assertEquals(
            "Bearer minted-push-service-jwt",
            observedAuthByUrl["https://api.catbird.blue/xrpc/blue.catbird.push.registerKey"],
        )
    }
}


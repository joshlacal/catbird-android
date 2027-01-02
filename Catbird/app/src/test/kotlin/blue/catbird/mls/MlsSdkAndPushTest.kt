package blue.catbird.mls

import io.mockk.every
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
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
    fun `global terminal change replaces the observed room without reading inactive rooms`() =
        runBlocking {
            val manager = messageTestManager()
            val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
            manager.setActiveClientForTesting(client, "did:plc:alice")
            val baseline = messageTestRow("before")
            val guard = messageTestRow("guard")
            every { client.listMessages("active", null, 100u) } returnsMany listOf(listOf(baseline, guard), listOf(guard))
            val emissions = Channel<List<String>>(Channel.UNLIMITED)
            val subscription =
                launch {
                    manager.observeMessages("active").collect { rows -> emissions.send(rows.map { it.messageID }) }
                }
            try {
                withTimeout(5000) {
                    assertEquals(listOf("before", "guard"), emissions.receive())
                    manager.changeObserver.onChange(PlatformChangeEvent.ConversationsUpdated)
                    assertEquals(listOf("guard"), emissions.receive())
                }
            } finally {
                subscription.cancel()
            }
            io.mockk.verify(exactly = 2) { client.listMessages("active", null, 100u) }
            io.mockk.verify(exactly = 0) { client.listMessages("inactive", any(), any()) }
        }

    @Test
    fun `invite link and join request platform change events dispatch cleanly without wedging`() {
        val manager = messageTestManager()
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, "did:plc:alice")
        manager.changeObserver.onChange(
            PlatformChangeEvent.InviteLinksUpdated(conversationId = "convo-1"),
        )
        manager.changeObserver.onChange(
            PlatformChangeEvent.JoinRequestsUpdated(
                conversationId = "convo-1",
                kind = "requested",
                joinRequestId = "req-1",
            ),
        )
    }

    @Test
    fun `message snapshot leaves out control payloads`() {
        val manager = messageTestManager()
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, "did:plc:alice")
        every { client.listMessages("active", null, 100u) } returns
            listOf(
                messageTestRow("text"),
                messageTestRow("ack").copy(
                    seq = 3,
                    plaintextJson = """{"version":1,"messageType":"deliveryAck","deliveryAck":{"messageId":"text"}}""",
                ),
            )

        assertEquals(listOf("text"), manager.getMessagesSnapshot("active").map { it.messageID })

        // The hidden row is still read, so the cursor must pass it.
        manager.markConversationRead("active")
        io.mockk.verify { client.acknowledgeEntriesUpTo("active", 3) }
    }

    @Test
    fun `late snapshot from prior account cannot replace current room messages`() {
        val manager = messageTestManager()
        val alice = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        val bob = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(alice, "did:plc:alice")
        every { bob.listMessages("active", null, 100u) } returns listOf(messageTestRow("current"))
        every { alice.listMessages("active", null, 100u) } answers {
            manager.setActiveClientForTesting(bob, "did:plc:bob")
            manager.getMessagesSnapshot("active")
            listOf(messageTestRow("stale"))
        }
        assertTrue(manager.getMessagesSnapshot("active").isEmpty())
        assertEquals(listOf("current"), manager.peekMessagesSnapshot("active").map { it.messageID })
    }

    private fun messageTestManager() =
        MlsSdkManager.forTesting(
            tempFolder.newFolder(),
            tempFolder.newFolder(),
            AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
            AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
            { true },
        )

    private fun messageTestRow(id: String) =
        MessageRow(
            messageId = id,
            conversationId = "active",
            groupId = byteArrayOf(1),
            epoch = 1,
            seq = 2,
            senderDid = "did:plc:sender",
            senderDeviceId = "remote",
            plaintextJson = """{"text":"message"}""",
            createdAtMs = 1000,
            isOwn = false,
        )

    private fun sessionEvidence(
        pdsEndpoint: String = "https://api.catbird.blue",
        supportsSpaces: Boolean? = true,
        grantedScopes: List<String>? = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES,
        authenticatedApiEndpoint: String = pdsEndpoint,
    ): MlsSessionEvidence =
        MlsSessionEvidence(
            accountPdsEndpoint = pdsEndpoint,
            authenticatedApiEndpoint = authenticatedApiEndpoint,
            pdsSupportsSpaces = supportsSpaces,
            grantedOauthScopes = grantedScopes,
        )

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

        val wipedCount =
            MlsSdkManager.wipePreCutoverAndroidArtifacts(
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
        val okHttp =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    httpCalls += 1
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()

        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val transport = AndroidPlatformTransport(okHttpClient = okHttp, authHeaderProvider = { null })
        val manager =
            MlsSdkManager.forTesting(
                filesDir = filesRoot,
                databasesDir = tempFolder.newFolder("ctl2-dbs"),
                keyStore = keyStore,
                transport = transport,
                mlsOptInProvider = { false },
            )

        assertFalse("MLS must default to off per ctl #2", manager.isMlsChatEnabled())
        manager.onAccountSessionAvailable(
            did = "did:plc:alice123",
            evidence =
                sessionEvidence(
                    pdsEndpoint = "https://pds.example",
                    supportsSpaces = false,
                    grantedScopes = listOf("atproto"),
                ),
        )

        assertEquals("zero HTTP calls when MLS is off", 0, httpCalls)
        val mlsDir = File(filesRoot, "catbird-mls")
        assertTrue(
            "zero SQLite DB files created when MLS is off",
            !mlsDir.exists() || mlsDir.listFiles().orEmpty().isEmpty(),
        )
    }

    @Test
    fun `unknown production session evidence fails closed without opening MLS`() {
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("unknown-evidence-files"),
                databasesDir = tempFolder.newFolder("unknown-evidence-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer unused" }),
                mlsOptInProvider = { true },
            )

        manager.onAccountSessionAvailable(
            did = "did:plc:alice123",
            evidence =
                MlsSessionEvidence(
                    accountPdsEndpoint = null,
                    authenticatedApiEndpoint = "https://api.catbird.blue",
                    pdsSupportsSpaces = null,
                    grantedOauthScopes = null,
                ),
        )

        assertFalse(manager.spacesStatusFlow.value.eligible)
        assertTrue(
            manager.spacesStatusFlow.value.userMessage
                .contains("retry", ignoreCase = true),
        )
        assertNull(manager.clientOrNull())
    }

    @Test
    fun `I15 Spaces eligibility returns unavailable with Bluesky DMs active when PDS or scopes lack Spaces`() {
        val noPdsSpaces =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://bsky.social",
                pdsSupportsSpaces = false,
                grantedOauthScopes = listOf("atproto", "transition:chat.bsky"),
            )
        assertFalse(noPdsSpaces.eligible)
        assertTrue("Bluesky DMs must remain available when Spaces is unsupported", noPdsSpaces.blueskyDmsAvailable)
        assertEquals(SpacesUnavailableReason.PdsDoesNotSupportSpaces, noPdsSpaces.reason)
        assertTrue(noPdsSpaces.userMessage.isNotBlank())

        val missingScopes =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes = listOf("atproto", "transition:chat.bsky"),
            )
        assertFalse(missingScopes.eligible)
        assertTrue(missingScopes.blueskyDmsAvailable)
        assertTrue(missingScopes.reason is SpacesUnavailableReason.MissingOAuthScopes)

        val oldScopeSession =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes =
                    MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.take(4) +
                        listOf(
                            "space:blue.catbird.labyrinth.mailbox?manage=create&manage=delete",
                            "space:blue.catbird.labyrinth.conversation?authority=*",
                        ),
            )
        assertFalse("Sessions holding only retired Labyrinth scopes must re-authorize", oldScopeSession.eligible)
        assertEquals(
            SpacesUnavailableReason.MissingOAuthScopes(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.takeLast(3)),
            oldScopeSession.reason,
        )

        val fullEligible =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES,
            )
        assertTrue("Full Spaces PDS + scopes must be eligible", fullEligible.eligible)
        assertEquals(SpacesUnavailableReason.Available, fullEligible.reason)

        // Verify Wave-2 + invite-link (`3a`) Partridge scope entries (`circleOwnerState`, `inviteLinkSecret`,
        // `readState`, `authorRedaction`, create-only `chat.device` + `chat.deviceRevocation`)
        assertTrue(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.contains("repo:blue.catbird.chat.device?action=create"))
        assertTrue(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.contains("repo:blue.catbird.chat.deviceRevocation?action=create"))
        assertTrue(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[5].contains("collection=blue.catbird.partridge.circleOwnerState"))
        assertTrue(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[5].contains("collection=blue.catbird.partridge.inviteLinkSecret"))
        assertTrue(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[5].contains("collection=blue.catbird.partridge.readState"))
        assertTrue(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[6].contains("collection=blue.catbird.partridge.authorRedaction"))

        val missingInviteLinkSecret =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes =
                    MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.take(5) +
                        listOf(
                            MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[5]
                                .replace("&collection=blue.catbird.partridge.inviteLinkSecret", ""),
                            MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[6],
                        ),
            )
        assertFalse("Missing inviteLinkSecret mailbox scope must fail closed", missingInviteLinkSecret.eligible)
        assertEquals(
            SpacesUnavailableReason.MissingOAuthScopes(listOf(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[5])),
            missingInviteLinkSecret.reason,
        )

        val missingCreateOnlyGrant =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes =
                    MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.filterNot {
                        it == "repo:blue.catbird.chat.device?action=create"
                    },
            )
        assertFalse("Missing create-only device grant must fail closed", missingCreateOnlyGrant.eligible)
        assertEquals(
            SpacesUnavailableReason.MissingOAuthScopes(
                listOf("repo:blue.catbird.chat.device?action=create"),
            ),
            missingCreateOnlyGrant.reason,
        )

        // Query-parameter subsumption: `transition:generic` satisfies `atproto`, while
        // reordered/superset `space:` parameters preserve the exact create-only device grants.
        val (mailboxFamily, mailboxQuery) = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[5].split('?', limit = 2)
        val reorderedSupersetMailbox =
            "$mailboxFamily?${mailboxQuery.split('&').reversed().joinToString("&")}&action=read_self&manage=update"
        val (_, convoQuery) = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[6].split('?', limit = 2)
        val wildcardConvo =
            "space:blue.catbird.partridge.conversation" +
                "?authority=*&action=read&action=create&action=update&action=delete&collection=*"
        assertTrue(convoQuery.contains("authorRedaction"))

        val subsumedWave2Session =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes =
                    listOf(
                        "transition:generic",
                        "blob:*/*",
                        "repo:blue.catbird.partridge.mailboxKeys",
                        "repo:blue.catbird.chat.device?action=create",
                        "repo:blue.catbird.chat.deviceRevocation?action=create",
                        reorderedSupersetMailbox,
                        wildcardConvo,
                    ),
            )
        assertTrue(
            "Wave-2 session with transition:generic and superset/reordered space params must be eligible",
            subsumedWave2Session.eligible,
        )

        // Missing `circleOwnerState` or `authorRedaction`, duplicate `authority=`, or create-only `mailboxKeys` must fail closed.
        val missingCircleOwner =
            MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[5]
                .replace("&collection=blue.catbird.partridge.circleOwnerState", "")
        val missingAuthorRedaction =
            MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[6]
                .replace("&collection=blue.catbird.partridge.authorRedaction", "")
        val preWave2Scopes =
            MlsSdkManager.evaluateAccountSpacesEligibility(
                accountDid = "did:plc:alice123",
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes =
                    MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.take(5) +
                        listOf(
                            missingCircleOwner,
                            missingAuthorRedaction,
                        ),
            )
        assertFalse("Pre-Wave-2 Space scopes missing circleOwnerState/authorRedaction must re-authorize", preWave2Scopes.eligible)
        assertEquals(
            SpacesUnavailableReason.MissingOAuthScopes(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.takeLast(2)),
            preWave2Scopes.reason,
        )

        assertFalse(
            "Duplicate authority parameter must be rejected",
            MlsSdkManager.scopeGranted(
                listOf("${MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[6]}&authority=did:plc:other"),
                MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES[6],
                "did:plc:alice123",
            ),
        )
        assertFalse(
            "Broad device grant must not satisfy the create-only requirement",
            MlsSdkManager.scopeGranted(
                listOf("repo:blue.catbird.chat.device"),
                "repo:blue.catbird.chat.device?action=create",
                "did:plc:alice123",
            ),
        )
        assertFalse(
            "Create-only mailboxKeys must not satisfy full mailboxKeys repo requirement",
            MlsSdkManager.scopeGranted(
                listOf("repo:blue.catbird.partridge.mailboxKeys?action=create"),
                "repo:blue.catbird.partridge.mailboxKeys",
                "did:plc:alice123",
            ),
        )
        assertTrue(
            "Create-only device grant must satisfy the create-only requirement",
            MlsSdkManager.scopeGranted(
                listOf("repo:blue.catbird.chat.device?action=create"),
                "repo:blue.catbird.chat.device?action=create",
                "did:plc:alice123",
            ),
        )
        assertFalse(
            "Create-only device grant must not be widened to update or delete",
            MlsSdkManager.scopeGranted(
                listOf("repo:blue.catbird.chat.device?action=create"),
                "repo:blue.catbird.chat.device",
                "did:plc:alice123",
            ),
        )
    }

    @Test
    fun `push catch-up sends the signed query verbatim with cached authorization`() {
        val query = "actorDeviceId=device&afterSeq=18&conversationId=id%2Fwith%2Bencoding&limit=25"
        val proof =
            listOf(
                PlatformHttpHeader("catbird-chat-read", "claim"),
                PlatformHttpHeader("catbird-chat-read-signature", "proof"),
            )
        var calls = 0
        val http =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    calls++
                    assertEquals("/xrpc/blue.catbird.chat.getEntries", request.url.encodedPath)
                    assertEquals(query, request.url.encodedQuery)
                    assertEquals("chat.example", request.url.host)
                    assertEquals("claim", request.header("catbird-chat-read"))
                    assertEquals("proof", request.header("catbird-chat-read-signature"))
                    assertEquals(listOf("Bearer cached"), request.headers.values("Authorization"))
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"entries":[]}""".toResponseBody())
                        .build()
                }.build()
        val transport =
            AndroidPlatformTransport(
                http,
                authHeaderProvider = { error("Catch-up must use the cached service token") },
                defaultHomeDsEndpoint = "https://chat.example",
            )
        transport.fetchMissingEntries(query, proof, "cached")
        assertEquals(1, calls)
    }

    @Test
    fun `signed personal Space read preserves proof at the account PDS`() {
        val account = "did:web:alice.example"
        val gateway = "https://gateway.example"
        val query = "space=at%3A%2F%2Fdid%3Aweb%3Aalice.example"
        val http =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    assertEquals("https://account.example/xrpc/com.atproto.space.getRecord?$query", request.url.toString())
                    assertEquals("Atproto-Space-Credential fixture", request.header("Authorization"))
                    assertEquals(account, request.header("Atproto-Space-Audience"))
                    assertEquals("fixture-proof", request.header("Signature"))
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody())
                        .build()
                }.build()
        val transport =
            AndroidPlatformTransport(
                http,
                authHeaderProvider = { error("Personal Space reads carry their own credential") },
                pdsEndpointProvider = { gateway },
                accountDid = account,
                accountPdsEndpoint = "https://account.example",
            )
        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "GET",
                    url = "$gateway/xrpc/com.atproto.space.getRecord?$query",
                    headers =
                        listOf(
                            PlatformHttpHeader("Authorization", "Atproto-Space-Credential fixture"),
                            PlatformHttpHeader("Atproto-Space-Audience", account),
                            PlatformHttpHeader("Signature", "fixture-proof"),
                        ),
                    body = null,
                ),
            )
        assertEquals(200u.toUShort(), response.status)
    }

    @Test
    fun `lost HTTP response crosses native callback as an unconfirmed retryable result`() {
        val client = OkHttpClient.Builder().addInterceptor { throw java.io.IOException("connection ended") }.build()
        val transport = AndroidPlatformTransport(client, authHeaderProvider = { null })
        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "POST",
                    url = "https://fixture.example/xrpc/com.example.write",
                    headers = emptyList(),
                    body = "{}".encodeToByteArray(),
                ),
            )
        assertEquals(503u.toUShort(), response.status)
        assertTrue(response.body.decodeToString().contains("ServiceUnavailable"))
    }

    @Test
    fun `AndroidPlatformTransport preserves Atproto-Space-Mac and Atproto-Space-Credential headers`() {
        var observedCredentialHeader: String? = null
        val okHttp =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    observedCredentialHeader = chain.request().header("Atproto-Space-Credential")
                    Response
                        .Builder()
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
                            ),
                        ).body("""{"ok":true}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()

        val transport =
            AndroidPlatformTransport(
                okHttpClient = okHttp,
                authHeaderProvider = { "DPoP token-xyz" },
            )

        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "GET",
                    url = "https://swan.catbird.blue/xrpc/com.atproto.space.getRecord",
                    headers =
                        listOf(
                            PlatformHttpHeader(name = "Atproto-Space-Credential", value = "cred-123"),
                        ),
                    body = null,
                ),
            )

        assertEquals("cred-123", observedCredentialHeader)
        assertEquals(200.toUShort(), response.status)
        val spaceMacHeader =
            response.headers.firstOrNull {
                it.name.equals("Atproto-Space-Mac", ignoreCase = true)
            }
        assertNotNull("Atproto-Space-Mac header must survive OkHttp bridge", spaceMacHeader)
        assertEquals("v1:deadbeefcafebabe", spaceMacHeader?.value)
    }

    @Test
    fun `AndroidKeyStoreBridge wraps 32-byte DB keys per account hash and enforces I10 token expiry`() {
        var nowMs = 1_700_000_000_000L
        val bridge =
            AndroidKeyStoreBridge.inMemoryForTesting(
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
        val data =
            mapOf(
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
        val signingInput =
            MlsSdkManager.buildPushGatewaySigningPayload(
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
        val fallback =
            CatbirdFirebaseMessagingService.processWakeSafely(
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
        val payload =
            QueuedLabyrinthArchivePayload(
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
        val okHttp =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    httpCalls += 1
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()

        val manager =
            MlsSdkManager.forTesting(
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
        val nestData =
            mapOf(
                "catbird" to
                    """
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
    fun `AndroidPlatformTransport decodes canonical mls-ds getEntries union JSON including payloadPruned`() {
        val wireJson =
            """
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
                  },
                  "sequencerReceipt": {
                    "sequencerDid": "did:web:chat.catbird.blue",
                    "seq": 11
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
        assertNotNull(bundle.entries[0].signedRequest)
        assertNull(bundle.entries[0].sequencerReceipt)

        assertEquals(11L, bundle.entries[1].seq)
        assertEquals("entry-commit-2", bundle.entries[1].entryId)
        assertEquals("commit", bundle.entries[1].entryKind)
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), bundle.entries[1].mlsBytes)
        assertNotNull(bundle.entries[1].signedRequest)
        assertTrue(String(bundle.entries[1].sequencerReceipt!!, Charsets.UTF_8).contains("chat.catbird.blue"))

        assertNotNull(bundle.metadataSnapshot)
        assertEquals(3L, bundle.metadataSnapshot!!.epoch)
        assertEquals(4L, bundle.metadataSnapshot!!.metadataVersion)
        assertArrayEquals(byteArrayOf(9, 13, 15), bundle.metadataSnapshot!!.ciphertext)
    }

    @Test
    fun `push reserves a distinct getEntries token and only spends it once`() {
        val did = "did:plc:alice"
        val hash = MlsSdkManager.accountDidHashHex(did)
        val keys = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        var issuer = did
        val minted = mutableListOf<String>()
        val spent = mutableListOf<String?>()
        val http =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val body =
                        if (req.url.encodedPath.endsWith("getServiceAuth")) {
                            val exp = System.currentTimeMillis() / 1000 + 60
                            val claims =
                                """{"iss":"$issuer","aud":"did:web:ds.test#atproto_mls","lxm":"blue.catbird.chat.getEntries",""" +
                                    """"exp":$exp,"jti":${minted.size}}"""
                            val encoded =
                                java.util.Base64
                                    .getUrlEncoder()
                                    .withoutPadding()
                                    .encodeToString(claims.encodeToByteArray())
                            val jwt = "header.$encoded.signature"
                            minted += jwt
                            """{"token":"$jwt"}"""
                        } else {
                            spent += req.header("Authorization")
                            "{}"
                        }
                    Response
                        .Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody())
                        .build()
                }.build()
        val transport =
            AndroidPlatformTransport(
                http,
                { "Bearer gateway" },
                "https://ds.test",
                pdsEndpointProvider = { "https://pds.test" },
                homeDsDidProvider = { "did:web:ds.test" },
                accountDid = did,
                cachePushReadToken = { token, expires -> keys.storeCachedChatDpopToken(hash, token, expires) },
            )
        transport.warmPushReadToken()
        transport.executeHttp(PlatformHttpRequest("GET", "https://ds.test/xrpc/blue.catbird.chat.getEntries", emptyList(), null))
        assertEquals(listOf("Bearer ${minted[1]}"), spent)
        assertEquals(minted[0], keys.loadCachedChatDpopToken(hash))
        assertFalse(keys.consumePushReadToken(hash, minted[1]))
        assertTrue(keys.consumePushReadToken(hash, minted[0]))
        assertFalse(keys.consumePushReadToken(hash, minted[0]))
        issuer = "did:plc:other"
        transport.warmPushReadToken()
        assertNull(keys.loadCachedChatDpopToken(hash))
    }

    @Test
    fun `AndroidPlatformTransport scopes bearer auth by origin mints getServiceAuth for homeDs and normalizes UUIDv4 deviceId`() {
        val observedAuthByUrl = mutableMapOf<String, String?>()
        val okHttp =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val url = chain.request().url.toString()
                    observedAuthByUrl[url] = chain.request().header("Authorization")
                    val bodyJson =
                        if (url.contains("/xrpc/com.atproto.server.getServiceAuth")) {
                            """{"token":"minted-ds-jwt-xyz"}"""
                        } else {
                            """{"ok":true}"""
                        }
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()

        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val aliceDid = "did:plc:alice123"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)
        // Seed legacy "android-<uuid>" to verify transparent migration to canonical 36-char lowercase UUIDv4.
        keyStore.storeSignatureKeypair(
            "$aliceHash:device_id",
            "android-550E8400-E29B-41D4-A716-446655440000".toByteArray(Charsets.UTF_8),
        )

        val transport =
            AndroidPlatformTransport(
                okHttpClient = okHttp,
                authHeaderProvider = { "Bearer nest-gateway-session-secret" },
                defaultHomeDsEndpoint = "https://chat.catbird.blue",
                pdsEndpointProvider = { "https://api.catbird.blue" },
                homeDsDidProvider = { "did:web:chat.catbird.blue#atproto_mls" },
            )

        // 1. Same-origin PDS/gateway call receives nest session token.
        transport.executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = "https://api.catbird.blue/xrpc/com.atproto.space.getRecord",
                headers = emptyList(),
                body = null,
            ),
        )
        assertEquals(
            "Bearer nest-gateway-session-secret",
            observedAuthByUrl["https://api.catbird.blue/xrpc/com.atproto.space.getRecord"],
        )

        // 2. Home DS blue.catbird.chat.* call mints getServiceAuth against aud=did:web:chat.catbird.blue#atproto_mls and sends minted JWT!
        transport.executeHttp(
            PlatformHttpRequest(
                method = "POST",
                url = "https://chat.catbird.blue/xrpc/blue.catbird.chat.acknowledgeEntries",
                headers = emptyList(),
                body = "{}".toByteArray(),
            ),
        )
        val serviceAuthCall =
            observedAuthByUrl.keys.firstOrNull {
                it.startsWith("https://api.catbird.blue/xrpc/com.atproto.server.getServiceAuth?")
            }
        assertNotNull("Home DS call must mint getServiceAuth on pdsEndpoint", serviceAuthCall)
        // The narrow sign-in permission names `#atproto_mls`, and account servers compare the whole string.
        assertEquals(
            "getServiceAuth aud must name the delivery service entry",
            "did:web:chat.catbird.blue#atproto_mls",
            serviceAuthCall!!.toHttpUrl().queryParameter("aud"),
        )
        assertEquals(
            "Bearer minted-ds-jwt-xyz",
            observedAuthByUrl["https://chat.catbird.blue/xrpc/blue.catbird.chat.acknowledgeEntries"],
        )

        for (method in listOf("blue.catbird.partridge.getRecoveryShareCapabilities", "blue.catbird.partridge.deleteAccountData")) {
            val url = "https://chat.catbird.blue/xrpc/$method"
            transport.executeHttp(PlatformHttpRequest("POST", url, emptyList(), "{}".toByteArray()))
            assertEquals("Bearer minted-ds-jwt-xyz", observedAuthByUrl[url])
            assertTrue(observedAuthByUrl.keys.any { it.contains("/xrpc/com.atproto.server.getServiceAuth?") && it.endsWith("lxm=$method") })
        }

        // 3. Third-party origin NEVER receives nest session token!
        transport.executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = "https://untrusted.example/xrpc/com.atproto.repo.listRecords",
                headers = emptyList(),
                body = null,
            ),
        )
        assertNull(
            "Third-party origin must never receive gateway bearer token",
            observedAuthByUrl["https://untrusted.example/xrpc/com.atproto.repo.listRecords"],
        )

        // 4. Verify MlsSdkManager canonicalizes legacy android-<uuid> deviceId to 36-char lowercase UUIDv4.
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("uuid-files"),
                databasesDir = tempFolder.newFolder("uuid-dbs"),
                keyStore = keyStore,
                transport = transport,
                mlsOptInProvider = { false },
            )
        manager.onAccountSessionAvailable(
            did = aliceDid,
            evidence = sessionEvidence(),
        )
        val normalizedDeviceId = manager.currentActorDeviceIdOrNull()
        assertEquals("550e8400-e29b-41d4-a716-446655440000", normalizedDeviceId)
    }

    @Test
    fun `registerPushKeyWithNestGateway mints getServiceAuth for direct PDS logins without leaking PDS token`() {
        val observedAuthByUrl = mutableMapOf<String, String?>()
        val okHttp =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val url = chain.request().url.toString()
                    observedAuthByUrl[url] = chain.request().header("Authorization")
                    val bodyJson =
                        when {
                            url.contains("/xrpc/com.atproto.server.getServiceAuth") ->
                                """{"token":"minted-push-service-jwt"}"""
                            url.endsWith("/xrpc/blue.catbird.push.registerKey") ->
                                """{"appId":"blue.catbird.android","gatewayUrl":"https://api.catbird.blue","pushKey":"pk-test-1"}"""
                            else -> """{"ok":true}"""
                        }
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()

        val directPdsTransport =
            AndroidPlatformTransport(
                okHttpClient = okHttp,
                authHeaderProvider = { "Bearer direct-pds-access-secret" },
                defaultHomeDsEndpoint = "https://ds-other.example",
                pdsEndpointProvider = { "https://swan.example" },
                homeDsDidProvider = { "did:web:ds-other.example" },
            )

        val resp =
            MlsSdkManager.registerPushKeyWithNestGateway(
                transport = directPdsTransport,
                pdsEndpoint = "https://swan.example",
                deviceId = "550e8400-e29b-41d4-a716-446655440000",
                fcmToken = "fcm-tok-123",
            )
        assertEquals(200.toUShort(), resp.status)

        val serviceAuthCall =
            observedAuthByUrl.keys.firstOrNull {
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

    @Test
    fun `CatbirdFirebaseMessagingService opens a sealed version 2 wake for the account its kid maps to`() {
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val alicePushKey = SealedWakeTestSupport.VECTOR_PUSH_KEY
        val bobPushKey = "Zm9yLWJvYi1vbmx5LXB1c2gta2V5LTAxMjM0NTY3ODk"
        bridge.storePushWakeKey("did:plc:alice123", alicePushKey)
        bridge.storePushWakeKey("did:plc:bob456", bobPushKey)

        val conversationId = "11111111-1111-4111-8111-111111111111"
        val inline =
            SealedWakeTestSupport.envelope(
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

        val fetchOnly =
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                mapOf(
                    "catbird" to
                        SealedWakeTestSupport
                            .envelope(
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

        val preview =
            CatbirdFirebaseMessagingService.processWakeSafely(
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
        val envelope =
            SealedWakeTestSupport.envelope(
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

        val wrongApp =
            SealedWakeTestSupport.envelope(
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

        val smuggled =
            kotlinx.serialization.json.JsonObject(
                envelope +
                    mapOf(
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

        // Downgrade prevention: a version-2 `catbird` wake that fails to open (unknown kid,
        // wrong appId, tampered tag, or corrupt JSON) MUST NOT fall through to flat v1 map fields!
        val aliceHash = MlsSdkManager.accountDidHashHex("did:plc:alice123")
        val flatV1SmuggledFields =
            mapOf(
                "wakeKind" to "applicationMessage",
                "kind" to "chat.entry",
                "conversationId" to "convo-downgrade",
                "recipientAccountHash" to aliceHash,
                "senderDid" to "did:plc:mallory",
            )
        val unknownKidEnvelope =
            SealedWakeTestSupport.envelope(
                pushKey = "dW5rbm93bi1wdXNoLWtleS1mb3ItZG93bmdyYWRlLXRlc3Q",
                header = SealedWakeTestSupport.header("convo-legit", seq = 9, fetchRequired = true),
            )
        assertNull(
            "Unknown-kid v2 envelope must never downgrade to flat v1 map fields",
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                flatV1SmuggledFields + ("catbird" to unknownKidEnvelope.toString()),
                bridge::loadPushWakeKeyForKid,
            ),
        )
        assertNull(
            "Wrong-appId v2 envelope must never downgrade to flat v1 map fields",
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                flatV1SmuggledFields + ("catbird" to wrongApp.toString()),
                bridge::loadPushWakeKeyForKid,
            ),
        )
        val tamperedTagEnvelope =
            kotlinx.serialization.json.JsonObject(
                envelope.toMutableMap().apply {
                    put("ciphertext", kotlinx.serialization.json.JsonPrimitive("AAAA"))
                },
            )
        assertNull(
            "Tampered v2 envelope for a known kid must never downgrade to flat v1 map fields",
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                flatV1SmuggledFields + ("catbird" to tamperedTagEnvelope.toString()),
                bridge::loadPushWakeKeyForKid,
            ),
        )
        assertNull(
            "Corrupt nested `catbird` JSON must never fall through to flat v1 map fields",
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                flatV1SmuggledFields + ("catbird" to "{not json"),
                bridge::loadPushWakeKeyForKid,
            ),
        )
    }

    @Test
    fun `FCM wake parsing and DB sinks reject path traversal hashes and block v1 downgrade for sealed accounts`() {
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val aliceDid = "did:plc:alice123"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)
        val pushKey = SealedWakeTestSupport.VECTOR_PUSH_KEY

        // 1. Traversal, slash, non-hex, and wrong-length hashes are rejected in BOTH flat and nested v1 wakes.
        val badHashes =
            listOf(
                "../catbird_app",
                "../../etc/passwd",
                "sub/$aliceHash",
                "a".repeat(63),
                "a".repeat(65),
                "g".repeat(64),
                "../" + "a".repeat(61),
                "",
                "   ",
            )
        for (badHash in badHashes) {
            val flatData =
                mapOf(
                    "kind" to "chat.entry",
                    "conversationId" to "convo-1",
                    "recipientAccountHash" to badHash,
                )
            assertNull(
                "Flat wake with invalid hash '$badHash' must be rejected",
                CatbirdFirebaseMessagingService.parsePushWakePayload(flatData),
            )
            val nestedData =
                mapOf(
                    "catbird" to """{"wakeKind":"applicationMessage","conversationId":"convo-1","recipientAccountHash":"$badHash"}""",
                )
            assertNull(
                "Nested wake with invalid hash '$badHash' must be rejected",
                CatbirdFirebaseMessagingService.parsePushWakePayload(nestedData),
            )
        }

        // 2. Direct sink calls (processWakeSafely & evaluatePushNotificationDecision) reject traversal even when
        //    a target DB exists in the parent directory!
        val parentDir = tempFolder.newFolder("fcm-parent")
        val storageRoot = File(parentDir, "mls-storage").apply { mkdirs() }
        val escapedDb = File(parentDir, "secret.db").apply { writeBytes(ByteArray(32) { 7 }) }
        assertTrue(escapedDb.exists())
        assertNull(CatbirdFirebaseMessagingService.resolveConfinedAccountDbFile(storageRoot.absolutePath, "../secret"))

        val traversalWake =
            PushWakePayload(
                kind = "applicationMessage",
                conversationId = "convo-trav",
                generation = 1L,
                entrySeq = 1L,
                messageId = "msg-1",
                recipientAccountHash = "../secret",
                inlineCiphertext = byteArrayOf(1, 2, 3),
                fetchRequired = false,
                senderDid = null,
            )
        val safePreview =
            CatbirdFirebaseMessagingService.processWakeSafely(
                storageRoot = storageRoot.absolutePath,
                keystore = bridge,
                transport = null,
                wake = traversalWake,
            )
        assertTrue("Traversal hash in processWakeSafely must fail closed to generic fallback", safePreview.fallbackGeneric)

        val forgedRichPreview =
            NotificationPreview(
                messageId = "msg-1",
                conversationId = "convo-trav",
                senderDid = "did:plc:bob456",
                senderDisplayName = "Bob",
                groupTitle = null,
                body = "Sensitive",
                epoch = 1L,
                seq = 1L,
                fromCache = false,
                fallbackGeneric = false,
                darwinNotificationName = "blue.catbird.mls.message-decrypted",
                receiptVerified = true,
                isOwnSiblingSender = false,
            )
        val traversalDecision =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = forgedRichPreview,
                wake = traversalWake,
                storageRoot = storageRoot.absolutePath,
                recipientAccountDid = aliceDid,
                receiptVerifiedOverride = true,
            )
        assertTrue(
            "Traversal hash in evaluatePushNotificationDecision must fail closed to ShowGenericFallback",
            traversalDecision is CatbirdFirebaseMessagingService.PushNotificationDecision.ShowGenericFallback,
        )

        // 3. Account with stored pushKey drops unsealed v1 wakes (both flat and nested) to block downgrade,
        //    while still accepting valid v2 sealed wakes.
        assertFalse(bridge.hasPushWakeKey(aliceHash))
        assertFalse(bridge.hasPushWakeKey("../secret"))

        val flatV1 =
            mapOf(
                "kind" to "chat.entry",
                "conversationId" to "convo-v1",
                "recipientAccountHash" to aliceHash,
            )
        val nestedV1 =
            mapOf(
                "catbird" to """{"wakeKind":"applicationMessage","conversationId":"convo-v1","recipientAccountHash":"$aliceHash"}""",
            )
        // Before pushKey enrollment: valid 64-hex v1 wake still parses for legacy compatibility.
        assertNotNull(CatbirdFirebaseMessagingService.parsePushWakePayload(flatV1, bridge::loadPushWakeKeyForKid, bridge::hasPushWakeKey))
        assertNotNull(CatbirdFirebaseMessagingService.parsePushWakePayload(nestedV1, bridge::loadPushWakeKeyForKid, bridge::hasPushWakeKey))

        // After pushKey enrollment: unsealed v1 wakes targeting aliceHash MUST be dropped.
        bridge.storePushWakeKey(aliceDid, pushKey)
        assertTrue(bridge.hasPushWakeKey(aliceHash))
        assertNull(
            "Flat v1 wake must be dropped for sealed account",
            CatbirdFirebaseMessagingService.parsePushWakePayload(flatV1, bridge::loadPushWakeKeyForKid, bridge::hasPushWakeKey),
        )
        assertNull(
            "Nested v1 wake must be dropped for sealed account",
            CatbirdFirebaseMessagingService.parsePushWakePayload(nestedV1, bridge::loadPushWakeKeyForKid, bridge::hasPushWakeKey),
        )
        // Sealed v2 wake for the same enrolled account MUST still open cleanly.
        val v2Envelope =
            SealedWakeTestSupport.envelope(
                pushKey = pushKey,
                header = SealedWakeTestSupport.header("convo-v2", seq = 12, fetchRequired = true),
            )
        val v2Wake =
            CatbirdFirebaseMessagingService.parsePushWakePayload(
                mapOf("catbird" to v2Envelope.toString()),
                bridge::loadPushWakeKeyForKid,
                bridge::hasPushWakeKey,
            )
        assertNotNull("Valid v2 sealed wake must still open", v2Wake)
        assertEquals(aliceHash, v2Wake!!.recipientAccountHash)

        // Removing pushKey resets hasPushWakeKey to false.
        bridge.deletePushWakeKey(aliceHash)
        assertFalse(bridge.hasPushWakeKey(aliceHash))
    }

    @Test
    fun `AndroidPlatformTransport blocks peer DID SSRF across syntax, doc id, PDS endpoint, redirects, and private DNS`() {
        val requestedUrls = mutableListOf<String>()
        var didDocResponseCode = 200
        var didDocResponseLocation: String? = null
        var didDocBody = "{}"
        var listRecordsCode = 200
        var listRecordsLocation: String? = null
        var listRecordsBody = """{"records":[]}"""

        val okHttp =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val url = chain.request().url.toString()
                    requestedUrls += url
                    val isDidDoc = url.contains("plc.directory/") || url.endsWith("/.well-known/did.json")
                    val code = if (isDidDoc) didDocResponseCode else listRecordsCode
                    val location = if (isDidDoc) didDocResponseLocation else listRecordsLocation
                    val body = if (isDidDoc) didDocBody else listRecordsBody
                    val headersBuilder = Headers.Builder().add("Content-Type", "application/json")
                    if (location != null) headersBuilder.add("Location", location)
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code in 200..299) "OK" else "Redirect")
                        .headers(headersBuilder.build())
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()

        val transport = AndroidPlatformTransport(okHttpClient = okHttp, authHeaderProvider = { null })

        // 1. Invalid did:web and did:plc syntax MUST be rejected with zero outbound HTTP calls.
        val badDids =
            listOf(
                "did:web:127.0.0.1%3A8443",
                "did:web:127.0.0.1:8443",
                "did:web:127.0.0.1",
                "did:web:169.254.169.254",
                "did:web:evil.example/path?q=1",
                "did:web:user@127.0.0.1",
                "did:web:user@evil.example",
                "did:web:localhost",
                "did:web:printer.local",
                "did:web:service.internal",
                "did:web:singlelabel",
                "did:web:example.com#frag",
                "did:plc:short123",
                "did:plc:UPPERCASE234567234567234",
                "did:plc:invalidchar8901234567890",
                "did:key:z6MkhaXgBZDvotDkL5257faiztiGiC2QtKLGpbnnEGta2doK",
            )
        for (badDid in badDids) {
            assertTrue(
                "Malformed peer DID '$badDid' must return empty list",
                transport.getAuthorizedDeviceKeys(badDid, null).isEmpty(),
            )
        }
        assertTrue("Rejected peer DIDs must issue zero HTTP requests (saw $requestedUrls)", requestedUrls.isEmpty())

        // 2. Mismatched docObj["id"] MUST be rejected before touching serviceEndpoint.
        val validWebDid = "did:web:peer.example"
        didDocBody =
            """
            {
              "id": "did:web:other.example",
              "service": [
                {"id": "#atproto_pds", "type": "AtprotoPersonalDataServer", "serviceEndpoint": "https://pds.example"}
              ]
            }
            """.trimIndent()
        assertTrue(transport.getAuthorizedDeviceKeys(validWebDid, null).isEmpty())
        assertEquals(listOf("https://peer.example/.well-known/did.json"), requestedUrls)
        requestedUrls.clear()

        // 3. Unsafe serviceEndpoint URLs (IP literal, HTTP, userinfo, query, fragment, traversal, .local) MUST be rejected.
        val badEndpoints =
            listOf(
                "http://pds.example",
                "https://127.0.0.1",
                "https://169.254.169.254",
                "https://[::1]",
                "https://user:pass@pds.example",
                "https://pds.example?probe=1",
                "https://pds.example#frag",
                "https://pds.example/a/../admin",
                "https://pds.example/%2e%2e/admin",
                "https://localhost",
                "https://host.local",
            )
        for (endpoint in badEndpoints) {
            didDocBody =
                """
                {
                  "id": "$validWebDid",
                  "service": [
                    {"id": "#atproto_pds", "type": "AtprotoPersonalDataServer", "serviceEndpoint": "$endpoint"}
                  ]
                }
                """.trimIndent()
            requestedUrls.clear()
            assertTrue(
                "Unsafe serviceEndpoint '$endpoint' must be rejected",
                transport.getAuthorizedDeviceKeys(validWebDid, null).isEmpty(),
            )
            assertEquals(
                "Unsafe serviceEndpoint '$endpoint' must not trigger listRecords",
                1,
                requestedUrls.size,
            )
        }

        // 4. HTTP 302 redirects on DID doc or listRecords MUST NOT be followed.
        requestedUrls.clear()
        didDocResponseCode = 302
        didDocResponseLocation = "https://127.0.0.1/internal"
        assertTrue(transport.getAuthorizedDeviceKeys(validWebDid, null).isEmpty())
        assertEquals("302 redirect on DID doc must not be followed", 1, requestedUrls.size)

        requestedUrls.clear()
        didDocResponseCode = 200
        didDocResponseLocation = null
        didDocBody =
            """
            {
              "id": "$validWebDid",
              "service": [
                {"id": "#atproto_pds", "type": "AtprotoPersonalDataServer", "serviceEndpoint": "https://pds.example"}
              ]
            }
            """.trimIndent()
        listRecordsCode = 302
        listRecordsLocation = "https://169.254.169.254/latest/meta-data/"
        assertTrue(transport.getAuthorizedDeviceKeys(validWebDid, null).isEmpty())
        assertEquals("302 redirect on listRecords must not be followed", 2, requestedUrls.size)

        // 5. PublicIpOnlyDns rejects private, loopback, link-local, CGNAT, ULA, IPv4-mapped IPv6, and split-horizon responses.
        val privateIps =
            listOf(
                "127.0.0.1",
                "10.0.0.1",
                "172.16.0.1",
                "192.168.1.1",
                "169.254.169.254",
                "100.64.0.1",
                "0.0.0.0",
                "::1",
                "fc00::1",
                "fd12:3456:789a::1",
                "fe80::1",
                "::ffff:127.0.0.1",
                "::ffff:10.0.0.5",
                "::127.0.0.1",
                "::ffff:0:127.0.0.1",
                "64:ff9b::127.0.0.1",
                "64:ff9b:1::127.0.0.1",
                "2002:7f00:0001::1",
                "2001::1",
                "2001:2::1",
                "2001:10::1",
                "2001:20::1",
                "2001:db8::1",
                "100::1",
            )
        for (ip in privateIps) {
            val addr = java.net.InetAddress.getByName(ip)
            assertFalse("Non-public IP $ip must be rejected", AndroidPlatformTransport.isPublicIpAddress(addr))
            val dns = AndroidPlatformTransport.PublicIpOnlyDns(okhttp3.Dns { listOf(addr) })
            assertTrue(
                "PublicIpOnlyDns must throw UnknownHostException for $ip",
                runCatching { dns.lookup("peer.example") }.exceptionOrNull() is java.net.UnknownHostException,
            )
        }
        // Split-horizon DNS (mix of public + private) must fail closed.
        val splitDns =
            AndroidPlatformTransport.PublicIpOnlyDns(
                okhttp3.Dns {
                    listOf(
                        java.net.InetAddress.getByName("93.184.216.34"),
                        java.net.InetAddress.getByName("10.0.0.1"),
                    )
                },
            )
        assertTrue(
            "Split-horizon DNS containing any private IP must fail closed",
            runCatching { splitDns.lookup("peer.example") }.exceptionOrNull() is java.net.UnknownHostException,
        )
        // Public IPv4 and IPv6 addresses are allowed.
        val publicAddresses =
            listOf(
                java.net.InetAddress.getByName("93.184.216.34"),
                java.net.InetAddress.getByName("2606:2800:220:1:248:1893:25c8:1946"),
            )
        val publicDns = AndroidPlatformTransport.PublicIpOnlyDns(okhttp3.Dns { publicAddresses })
        assertEquals(publicAddresses, publicDns.lookup("peer.example"))

        // End-to-end DNS block with real peerFetchClient when delegate resolves to loopback: fails closed cleanly.
        val privateDnsTransport =
            AndroidPlatformTransport(
                okHttpClient =
                    OkHttpClient
                        .Builder()
                        .dns(okhttp3.Dns { listOf(java.net.InetAddress.getByName("127.0.0.1")) })
                        .build(),
                authHeaderProvider = { null },
            )
        assertTrue(privateDnsTransport.getAuthorizedDeviceKeys(validWebDid, null).isEmpty())

        // 6. Valid public did:web and did:plc peers with matching doc id and valid HTTPS PDS succeed cleanly.
        val pubKeyB64 =
            java.util.Base64
                .getEncoder()
                .encodeToString(ByteArray(32) { 0x11 })
        listRecordsCode = 200
        listRecordsLocation = null
        listRecordsBody =
            """
            {
              "records": [
                {
                  "uri": "at://$validWebDid/blue.catbird.chat.device/dev-1",
                  "value": {
                    "algorithm": "ed25519",
                    "mlsSignaturePublicKey": {"${'$'}bytes": "$pubKeyB64"}
                  }
                }
              ]
            }
            """.trimIndent()
        val webKeys = transport.getAuthorizedDeviceKeys(validWebDid, null)
        assertEquals(1, webKeys.size)
        assertEquals("dev-1", webKeys[0].deviceId)

        val validPlcDid = "did:plc:abcdefghijklmnopqrstuvwx"
        didDocBody =
            """
            {
              "id": "$validPlcDid",
              "service": [
                {"id": "$validPlcDid#atproto_pds", "type": "AtprotoPersonalDataServer", "serviceEndpoint": "https://pds.example/"}
              ]
            }
            """.trimIndent()
        listRecordsBody =
            """
            {
              "records": [
                {
                  "uri": "at://$validPlcDid/blue.catbird.chat.device/dev-plc",
                  "value": {
                    "algorithm": "ed25519",
                    "mlsSignaturePublicKey": {"${'$'}bytes": "$pubKeyB64"}
                  }
                }
              ]
            }
            """.trimIndent()
        val plcKeys = transport.getAuthorizedDeviceKeys(validPlcDid, null)
        assertEquals(1, plcKeys.size)
        assertEquals("dev-plc", plcKeys[0].deviceId)
    }

    @Test
    fun `AndroidKeyStoreBridge keeps one pushKey per account, replaces it on reissue and clears it on sign-out`() {
        val bridge = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val firstKey = SealedWakeTestSupport.VECTOR_PUSH_KEY
        val secondKey = "cmVpc3N1ZWQtcHVzaC1rZXktMDEyMzQ1Njc4OWFiY2RlZg"
        val firstKid = SealedWakeEnvelope.deriveKid(firstKey)
        val secondKid = SealedWakeEnvelope.deriveKid(secondKey)
        assertEquals("147038276a8a4cab", firstKid)

        bridge.storePushWakeKey(" DID:WEB:Alice.Example#dev-1 ", firstKey)
        val stored = bridge.loadPushWakeKeyForKid(firstKid)
        assertNotNull(stored)
        assertEquals("DID:WEB:Alice.Example#dev-1", stored!!.accountDid)
        assertEquals(firstKey, stored.pushKey)
        assertNull(bridge.loadPushWakeKeyForKid("ffffffffffffffff"))
        assertNull(bridge.loadPushWakeKeyForKid("not-a-kid"))

        bridge.storePushWakeKey("did:web:alice.example", secondKey)
        assertNull("replaced key's kid must be gone", bridge.loadPushWakeKeyForKid(firstKid))
        assertEquals(secondKey, bridge.loadPushWakeKeyForKid(secondKid)!!.pushKey)

        bridge.storePushWakeKey("did:plc:bob456", firstKey)
        bridge.deleteAccountKeys(MlsSdkManager.accountDidHashHex("did:web:alice.example"))
        assertNull("sign-out clears the pushKey and its kid index", bridge.loadPushWakeKeyForKid(secondKid))
        assertEquals("did:plc:bob456", bridge.loadPushWakeKeyForKid(firstKid)!!.accountDid)

        bridge.deletePushWakeKey(MlsSdkManager.accountDidHashHex("did:plc:bob456"))
        assertNull(bridge.loadPushWakeKeyForKid(firstKid))
    }

    @Test
    fun `MlsSdkManager drops the pushKey when chat is switched off and when the account is purged`() {
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("pushkey-files"),
                databasesDir = tempFolder.newFolder("pushkey-dbs"),
                keyStore = keyStore,
                transport =
                    AndroidPlatformTransport(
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
        assertTrue(
            "a sign-in after the purge presents the account's current revision and is accepted",
            manager.onAccountSessionAvailable(
                did = "did:plc:alice123",
                evidence = sessionEvidence(),
                expectedRevision = manager.accountRevision("did:plc:alice123"),
            ),
        )
        manager.setMlsChatEnabled(false)
        assertNull("disabling chat must clear the stored pushKey", keyStore.loadPushWakeKeyForKid(kid))
    }

    @Test
    fun `stripDidFragment and canonicalDidEquals normalize multi-device leaf DIDs across messages and reactions`() {
        assertEquals("did:plc:alice123", MlsSdkManager.stripDidFragment("did:plc:alice123#550e8400-e29b-41d4-a716-446655440000"))
        assertEquals("did:plc:alice123", MlsSdkManager.stripDidFragment("  did:plc:alice123  "))
        assertEquals("did:web:alice.example.com", MlsSdkManager.normalizeAccountDid("  DID:WEB:Alice.Example.COM#device-1  "))
        val mixedCaseDidKey = "did:key:z6MkHaXgBZDvotDkL5257faiztiGiC2QtKLGpbnnEGta2doK"
        assertEquals(
            "did:key method-specific base58btc identifier must preserve case to match Rust config.rs",
            mixedCaseDidKey,
            MlsSdkManager.normalizeAccountDid("$mixedCaseDidKey#device-1"),
        )
        assertFalse(
            "did:key hash must not lowercase base58btc identifier",
            MlsSdkManager.accountDidHashHex(mixedCaseDidKey) ==
                MlsSdkManager.accountDidHashHex(mixedCaseDidKey.lowercase()),
        )
        assertEquals(
            MlsSdkManager.accountDidHashHex("did:plc:alice123"),
            MlsSdkManager.accountDidHashHex("did:plc:alice123#550e8400-e29b-41d4-a716-446655440000"),
        )
        assertTrue(
            MlsSdkManager.canonicalDidEquals(
                "DID:WEB:Alice.Example#550e8400-e29b-41d4-a716-446655440000",
                "did:web:alice.example",
            ),
        )
        assertTrue(
            MlsSdkManager.canonicalDidEquals(
                "did:plc:alice123#550e8400-e29b-41d4-a716-446655440000",
                "did:plc:alice123",
            ),
        )
        assertFalse(MlsSdkManager.canonicalDidEquals("did:plc:alice123#dev1", "did:plc:bob456#dev1"))

        val siblingRow =
            MessageRow(
                messageId = "msg-sibling-1",
                conversationId = "convo-1",
                groupId = byteArrayOf(1, 2, 3),
                epoch = 3L,
                seq = 12L,
                senderDid = "did:plc:alice123#550e8400-e29b-41d4-a716-446655440000",
                senderDeviceId = "550e8400-e29b-41d4-a716-446655440000",
                plaintextJson = """{"text":"from sibling tablet"}""",
                createdAtMs = 1_700_000_000_000L,
                isOwn = false,
            )
        val projected =
            blue.catbird.data.local.db.entity.MessageEntity
                .fromSdkRow(siblingRow, "did:plc:alice123")
        assertTrue("Own-sibling message row must be marked isSent=true via canonical DID match", projected.isSent)
    }

    @Test
    fun `evaluatePushNotificationDecision suppresses own-sibling alert only after durable commit and verified receipt`() {
        val storageDir = tempFolder.newFolder("push-decision-root")
        val aliceDid = "did:plc:alice123"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)
        val wake =
            PushWakePayload(
                kind = "applicationMessage",
                conversationId = "convo-own-1",
                generation = 1L,
                entrySeq = 99L,
                messageId = "msg-99",
                recipientAccountHash = aliceHash,
                inlineCiphertext = byteArrayOf(1, 2, 3),
                fetchRequired = false,
                senderDid = "$aliceDid#device-sibling-2",
            )
        val decryptedOwnSiblingPreview =
            NotificationPreview(
                messageId = "msg-99",
                conversationId = "convo-own-1",
                senderDid = "$aliceDid#device-sibling-2",
                senderDisplayName = "Alice",
                groupTitle = null,
                body = "Sent from desktop",
                epoch = 4L,
                seq = 99L,
                fromCache = false,
                fallbackGeneric = false,
                darwinNotificationName = "blue.catbird.mls.message-decrypted",
                receiptVerified = true,
                isOwnSiblingSender = true,
            )

        // 1. Before durable SQLite file exists -> fail closed to generic notification!
        val beforeDb =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = decryptedOwnSiblingPreview,
                wake = wake,
                storageRoot = storageDir.absolutePath,
                recipientAccountDid = aliceDid,
                receiptVerifiedOverride = null,
            )
        assertTrue(beforeDb is CatbirdFirebaseMessagingService.PushNotificationDecision.ShowGenericFallback)
        assertTrue(beforeDb.effectivePreview.fallbackGeneric)

        // Create durable SQLite DB file ($hash.db)
        val dbFile = File(storageDir, "$aliceHash.db").apply { writeBytes(ByteArray(64) { 1 }) }
        assertTrue(dbFile.exists())

        // 2. Durable DB exists, but receipt verification failed -> fail closed to generic notification!
        val unverifiedReceipt =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = decryptedOwnSiblingPreview.copy(receiptVerified = false),
                wake = wake,
                storageRoot = storageDir.absolutePath,
                recipientAccountDid = aliceDid,
                receiptVerifiedOverride = null,
            )
        assertTrue(unverifiedReceipt is CatbirdFirebaseMessagingService.PushNotificationDecision.ShowGenericFallback)
        assertTrue(unverifiedReceipt.effectivePreview.fallbackGeneric)

        // 3. Preview itself fell back to generic (uncommitted/undecrypted) -> must NOT suppress even if wake smuggled senderDid!
        val genericPreview =
            decryptedOwnSiblingPreview.copy(
                body = "New encrypted message",
                fallbackGeneric = true,
                receiptVerified = false,
            )
        val uncommitted =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = genericPreview,
                wake = wake,
                storageRoot = storageDir.absolutePath,
                recipientAccountDid = aliceDid,
                receiptVerifiedOverride = true,
            )
        assertTrue(uncommitted is CatbirdFirebaseMessagingService.PushNotificationDecision.ShowGenericFallback)

        // 4. Durable DB committed + direct preview.receiptVerified + preview.isOwnSiblingSender -> suppress!
        val suppressed =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = decryptedOwnSiblingPreview,
                wake = wake,
                storageRoot = storageDir.absolutePath,
                recipientAccountDid = aliceDid,
                receiptVerifiedOverride = null,
            )
        assertTrue(suppressed is CatbirdFirebaseMessagingService.PushNotificationDecision.SuppressOwnSibling)

        // 5. Peer sender -> show rich notification!
        val peerPreview =
            decryptedOwnSiblingPreview.copy(
                senderDid = "did:plc:bob456#device-1",
                isOwnSiblingSender = false,
            )
        val shown =
            CatbirdFirebaseMessagingService.evaluatePushNotificationDecision(
                preview = peerPreview,
                wake = wake.copy(senderDid = "did:plc:bob456#device-1"),
                storageRoot = storageDir.absolutePath,
                recipientAccountDid = aliceDid,
                receiptVerifiedOverride = null,
            )
        assertTrue(shown is CatbirdFirebaseMessagingService.PushNotificationDecision.ShowRich)
        assertEquals("Sent from desktop", shown.effectivePreview.body)
    }

    @Test
    fun `signed inventory preserves dormancy and pending approval and disables actions on unknown status`() {
        val nowMs =
            java.time.Instant
                .parse("2025-11-14T07:00:00.000Z")
                .toEpochMilli()
        val device =
            RegisteredDeviceInfo(
                deviceId = "11111111-1111-4111-8111-111111111111",
                deviceName = "Pixel 9 Pro",
                signaturePublicKey = byteArrayOf(),
                keyId = "key",
                authGeneration = 1,
                status = "active",
                createdAt = "2025-11-01T00:00:00.000Z",
                lastActiveAt = "2025-11-14T06:55:12.345Z",
                dormantAt = null,
                labyrinthDeviceKeyHex = null,
                isCurrentDevice = true,
                unrecognized = false,
            )
        val current = MlsSdkManager.mapRegisteredDevice(device, nowMs)
        assertTrue(current.isCurrentDevice)
        assertEquals("Pixel 9 Pro", current.deviceName)
        assertEquals(OwnDeviceLifecycleState.ACTIVE, current.status)
        val peer = device.copy(isCurrentDevice = false, lastActiveAt = "2025-11-10T01:00:00.987Z")
        assertEquals(OwnDeviceLifecycleState.DORMANT, MlsSdkManager.mapRegisteredDevice(peer, nowMs).status)
        val pending = MlsSdkManager.mapRegisteredDevice(peer.copy(status = "pending_approval"), nowMs)
        assertEquals(OwnDeviceLifecycleState.PENDING_APPROVAL, pending.status)
        val unavailable = MlsSdkManager.mapRegisteredDevice(peer.copy(status = "ds_unavailable"), nowMs)
        assertEquals(OwnDeviceLifecycleState.UNKNOWN, unavailable.status)
        assertFalse(unavailable.canRevoke)
    }

    @Test
    fun `LabyrinthPasskeyManager builds WebAuthn PRF requests, parses 32-byte PRF output and invokes restore hook`() {
        assertEquals("catbird.labyrinth.passkey-recovery.v1:", LabyrinthPasskeyManager.PRF_DOMAIN_PREFIX)
        val did = "DID:PLC:alice123#device-1"
        val salt1 = LabyrinthPasskeyManager.derivePrfSalt(did)
        val salt2 = LabyrinthPasskeyManager.derivePrfSalt("did:plc:alice123")
        val expectedIosSalt =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest("catbird.labyrinth.passkey-recovery.v1:did:plc:alice123".toByteArray(Charsets.UTF_8))
        assertEquals(32, salt1.size)
        assertArrayEquals("PRF salt must match iOS SHA-256(\"catbird.labyrinth.passkey-recovery.v1:\" || did)", expectedIosSalt, salt1)
        assertArrayEquals("PRF salt must derive deterministically from bare canonical DID", salt1, salt2)

        val didKey = "did:key:z6MkHaXgBZDvotDkL5257faiztiGiC2QtKLGpbnnEGta2doK"
        val expectedDidKeySalt =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest("catbird.labyrinth.passkey-recovery.v1:$didKey".toByteArray(Charsets.UTF_8))
        assertArrayEquals(
            "PRF salt must preserve case-sensitive method-specific IDs like did:key:",
            expectedDidKeySalt,
            LabyrinthPasskeyManager.derivePrfSalt("$didKey#dev-1"),
        )

        val regJson =
            LabyrinthPasskeyManager.buildCreatePublicKeyCredentialRequestJson(
                accountDid = did,
                displayName = "alice.bsky.social",
                challenge = ByteArray(32) { 0x22 },
            )
        assertTrue(regJson.contains("\"id\":\"passkey.catbird.blue\""))
        val secondRegistration =
            LabyrinthPasskeyManager.buildCreatePublicKeyCredentialRequestJson(
                accountDid = did,
                displayName = "alice.bsky.social",
                challenge = ByteArray(32) { 0x22 },
            )
        assertFalse(regJson == secondRegistration)
        assertTrue(regJson.contains("\"prf\""))

        val fakeCredId = ByteArray(16) { (it + 1).toByte() }
        val fakePrf = ByteArray(32) { (0xA0 + it).toByte() }
        val authData = ByteArray(37)
        java.security.MessageDigest
            .getInstance("SHA-256")
            .digest(LabyrinthPasskeyManager.RP_ID.toByteArray())
            .copyInto(authData)
        authData[32] = 0x0d
        val encodedAuthData = LabyrinthPasskeyManager.base64UrlEncode(authData)
        val scopedGet = LabyrinthPasskeyManager.buildGetPublicKeyCredentialRequestJson(did, credentialId = fakeCredId)
        assertTrue(scopedGet.contains("\"allowCredentials\""))
        assertTrue(scopedGet.contains(LabyrinthPasskeyManager.base64UrlEncode(fakeCredId)))
        val responseJson =
            """
            {
              "rawId": "${LabyrinthPasskeyManager.base64UrlEncode(fakeCredId)}",
              "response": {"authenticatorData": "$encodedAuthData"},
              "clientExtensionResults": {
                "prf": {
                  "results": {
                    "first": "${LabyrinthPasskeyManager.base64UrlEncode(fakePrf)}"
                  }
                }
              }
            }
            """.trimIndent()
        val extracted = LabyrinthPasskeyManager.parsePasskeyPrfResponseJson(responseJson)
        assertArrayEquals(fakeCredId, extracted.credentialId)
        assertArrayEquals(fakePrf, extracted.prfOutput32)
        authData[32] = 0x05
        val deviceBound = responseJson.replace(encodedAuthData, LabyrinthPasskeyManager.base64UrlEncode(authData))
        assertTrue(
            runCatching { LabyrinthPasskeyManager.parsePasskeyPrfResponseJson(deviceBound) }
                .exceptionOrNull() is PasskeyPrfUnsupportedException,
        )

        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("prf-files"),
                databasesDir = tempFolder.newFolder("prf-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
                mlsOptInProvider = { true },
            )
        manager.restorePasskeyPrfHook = { _, credId, prf32 ->
            assertArrayEquals(fakeCredId, credId)
            assertArrayEquals(fakePrf, prf32)
            LabyrinthBackupStatus(
                backupEnabled = true,
                mailboxSpaceUri = "at://did:plc:alice123/com.atproto.space.mailbox/labyrinth",
                hasRecoveryCode = false,
                hasPasskeyPrf = true,
                recoveryNeedsAttention = false,
                epochSeq = 9uL,
                activeDeviceIds = listOf("550e8400-e29b-41d4-a716-446655440000"),
                recoveryMethodStale = false,
                rotationExclusions = emptyList(),
                pendingDirectoryEpoch = null,
                directoryPublicationStalled = false,
                directoryPublicationRetryCount = 0uL,
                directoryPublicationError = null,
            )
        }
        val restored = manager.restoreWithPasskeyPrf(fakeCredId, fakePrf, "did:plc:alice123")
        assertTrue(restored.backupEnabled)
        assertEquals(9uL, restored.epochSeq)
    }

    @Test
    fun `replacement recovery material survives restart and clears only after native acknowledgement`() {
        val did = "did:plc:alice123"
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        val attentionStatus =
            LabyrinthBackupStatus(
                backupEnabled = true,
                mailboxSpaceUri = "at://did:plc:alice123/com.atproto.space.mailbox/labyrinth",
                hasRecoveryCode = true,
                hasPasskeyPrf = true,
                recoveryNeedsAttention = true,
                epochSeq = 11uL,
                recoveryGeneration = 3uL,
                activeDeviceIds = listOf("11111111-1111-4111-8111-111111111111"),
                recoveryMethodStale = false,
                rotationExclusions = emptyList(),
                pendingDirectoryEpoch = null,
                directoryPublicationStalled = false,
                directoryPublicationRetryCount = 0uL,
                directoryPublicationError = null,
            )
        every { client.revokeLabyrinthDevice("22222222-2222-4222-8222-222222222222") } returns
            LabyrinthRevocationOutcome(
                status = attentionStatus,
                rekeyedRecoveryCode = "LABYRINTH-REPLACEMENT-CODE",
                rekeyedPasskeyIds = listOf(byteArrayOf(1, 2, 3)),
            )
        every { client.revokeDevice("33333333-3333-4333-8333-333333333333") } returns
            DeviceRevocationReport(
                targetDeviceId = "33333333-3333-4333-8333-333333333333",
                dsRevoked = true,
                groupsUpdated = 2u,
                labyrinthRotated = true,
                newEpochSeq = 12uL,
                recoveryGeneration = 3uL,
                pdsRecordDeleted = true,
                rekeyedRecoveryCode = "UNIFIED-REPLACEMENT-CODE",
                rekeyedPasskeyIds = emptyList(),
            )
        every { client.labyrinthStatus() } returns attentionStatus
        every { client.setupRecoveryCodeWithReceipt() } returns
            GeneratedRecoveryCode(code = "SETUP-RECOVERY-CODE", recoveryGeneration = 4uL)
        every { client.acknowledgeRecoveryGeneration(any()) } returns
            attentionStatus.copy(recoveryNeedsAttention = false)

        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("recovery-retention-files"),
                databasesDir = tempFolder.newFolder("recovery-retention-dbs"),
                keyStore = keyStore,
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { true },
            )
        manager.setActiveClientForTesting(client, did, eligible = true)

        val outcome = manager.revokeLabyrinthDevice("22222222-2222-4222-8222-222222222222")
        assertEquals(11uL, outcome.status.epochSeq)
        assertEquals("LABYRINTH-REPLACEMENT-CODE", manager.pendingRecoveryNoticeFlow.value?.replacementRecoveryCode)
        assertEquals(1, manager.pendingRecoveryNoticeFlow.value?.rekeyedPasskeyCount)

        manager.revokeDeviceUnified("33333333-3333-4333-8333-333333333333")
        assertEquals("UNIFIED-REPLACEMENT-CODE", manager.pendingRecoveryNoticeFlow.value?.replacementRecoveryCode)

        val restarted =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("recovery-restart-files"),
                databasesDir = tempFolder.newFolder("recovery-restart-dbs"),
                keyStore = keyStore,
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { false },
            )
        restarted.onAccountSessionAvailable(did, sessionEvidence())
        assertNull(restarted.pendingRecoveryNoticeFlow.value)
        restarted.setActiveClientForTesting(client, did, eligible = true)
        restarted.refreshLabyrinthStatus()
        assertEquals("UNIFIED-REPLACEMENT-CODE", restarted.pendingRecoveryNoticeFlow.value?.replacementRecoveryCode)
        restarted.acknowledgeRecoveryAttention(restarted.pendingRecoveryNoticeFlow.value!!)
        assertNull(restarted.pendingRecoveryNoticeFlow.value)
        assertNull(keyStore.loadPendingRecoveryMaterial(did))

        every { client.labyrinthStatus() } returns attentionStatus.copy(recoveryGeneration = 4uL)
        restarted.setupRecoveryCode()
        assertEquals("SETUP-RECOVERY-CODE", restarted.pendingRecoveryNoticeFlow.value?.replacementRecoveryCode)
        assertEquals("SETUP-RECOVERY-CODE", keyStore.loadPendingRecoveryMaterial(did)?.replacementRecoveryCode)
        io.mockk.verifyOrder {
            client.acknowledgeRecoveryGeneration(any())
            client.setupRecoveryCodeWithReceipt()
        }
    }

    @Test
    fun `switching accounts during generation cannot publish the old account's recovery code`() {
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("account-switch-files"),
                databasesDir = tempFolder.newFolder("account-switch-dbs"),
                keyStore = keyStore,
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
                mlsOptInProvider = { false },
            )
        val alice = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        val bob = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(alice, "did:plc:alice")
        every { alice.setupRecoveryCodeWithReceipt() } answers {
            manager.onAccountSessionAvailable("did:plc:bob", sessionEvidence())
            manager.setActiveClientForTesting(bob, "did:plc:bob")
            GeneratedRecoveryCode(code = "ALICE-CODE", recoveryGeneration = 3uL)
        }

        assertTrue(runCatching { manager.setupRecoveryCode() }.isFailure)
        assertNull(manager.pendingRecoveryNoticeFlow.value)
        assertNull(keyStore.loadPendingRecoveryMaterial("did:plc:bob"))
    }

    @Test
    fun `orphaned native recovery attention regenerates and persists before acknowledgement`() {
        val did = "did:plc:orphaned"
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        val attentionStatus =
            LabyrinthBackupStatus(
                backupEnabled = true,
                mailboxSpaceUri = "at://$did/com.atproto.space.mailbox/labyrinth",
                hasRecoveryCode = true,
                hasPasskeyPrf = true,
                recoveryNeedsAttention = true,
                epochSeq = 21uL,
                recoveryGeneration = 1uL,
                activeDeviceIds = listOf("11111111-1111-4111-8111-111111111111"),
                recoveryMethodStale = false,
                rotationExclusions = emptyList(),
                pendingDirectoryEpoch = null,
                directoryPublicationStalled = false,
                directoryPublicationRetryCount = 0uL,
                directoryPublicationError = null,
            )
        every { client.labyrinthStatus() } returns attentionStatus
        every { client.setupRecoveryCodeWithReceipt() } returnsMany
            listOf(
                GeneratedRecoveryCode(code = "STALE-RECOVERY-CODE", recoveryGeneration = 1uL),
                GeneratedRecoveryCode(code = "FRESH-RECOVERY-CODE", recoveryGeneration = 3uL),
            )
        every { client.revokeDevice("44444444-4444-4444-8444-444444444444") } returns
            DeviceRevocationReport(
                targetDeviceId = "44444444-4444-4444-8444-444444444444",
                dsRevoked = true,
                groupsUpdated = 1u,
                labyrinthRotated = true,
                newEpochSeq = 22uL,
                recoveryGeneration = 2uL,
                pdsRecordDeleted = true,
                rekeyedRecoveryCode = null,
                rekeyedPasskeyIds = emptyList(),
            )
        every { client.acknowledgeRecoveryGeneration(any()) } returns
            attentionStatus.copy(recoveryNeedsAttention = false)
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("orphaned-recovery-files"),
                databasesDir = tempFolder.newFolder("orphaned-recovery-dbs"),
                keyStore = keyStore,
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { true },
            )
        manager.setActiveClientForTesting(client, did, eligible = true)

        manager.refreshLabyrinthStatus()
        val orphaned = manager.pendingRecoveryNoticeFlow.value
        assertNotNull(orphaned)
        assertNull(orphaned?.replacementRecoveryCode)
        assertFalse(orphaned?.canAcknowledge ?: true)
        val blockedAck = runCatching { manager.acknowledgeRecoveryAttention(manager.pendingRecoveryNoticeFlow.value!!) }
        assertTrue(blockedAck.isFailure)
        io.mockk.verify(exactly = 0) { client.acknowledgeRecoveryGeneration(any()) }

        assertEquals("STALE-RECOVERY-CODE", manager.setupRecoveryCode())
        every { client.labyrinthStatus() } returns attentionStatus.copy(recoveryGeneration = 2uL)
        // Simulate restart after native rotation and before Android has retained the replacement.
        val stale = manager.pendingRecoveryNoticeFlow.value!!
        manager.refreshLabyrinthStatus()
        assertNull(manager.pendingRecoveryNoticeFlow.value?.replacementRecoveryCode)
        assertTrue(runCatching { manager.acknowledgeRecoveryAttention(stale) }.isFailure)
        manager.revokeDeviceUnified("44444444-4444-4444-8444-444444444444")
        val rotatedWithoutReceipt = manager.pendingRecoveryNoticeFlow.value
        assertNull(rotatedWithoutReceipt?.replacementRecoveryCode)
        assertFalse(rotatedWithoutReceipt?.canAcknowledge ?: true)
        assertNull(keyStore.loadPendingRecoveryMaterial(did)?.replacementRecoveryCode)
        val secondBlockedAck = runCatching { manager.acknowledgeRecoveryAttention(manager.pendingRecoveryNoticeFlow.value!!) }
        assertTrue(secondBlockedAck.isFailure)
        io.mockk.verify(exactly = 0) { client.acknowledgeRecoveryGeneration(any()) }

        every { client.labyrinthStatus() } returns attentionStatus.copy(recoveryGeneration = 3uL)
        assertEquals("FRESH-RECOVERY-CODE", manager.setupRecoveryCode())
        val repaired = manager.pendingRecoveryNoticeFlow.value
        assertTrue(repaired?.canAcknowledge == true)
        assertEquals(
            "FRESH-RECOVERY-CODE",
            keyStore.loadPendingRecoveryMaterial(did)?.replacementRecoveryCode,
        )
        manager.acknowledgeRecoveryAttention(manager.pendingRecoveryNoticeFlow.value!!)
        assertNull(manager.pendingRecoveryNoticeFlow.value)
        assertNull(keyStore.loadPendingRecoveryMaterial(did))
        io.mockk.verifyOrder {
            client.setupRecoveryCodeWithReceipt()
            client.revokeDevice("44444444-4444-4444-8444-444444444444")
            client.setupRecoveryCodeWithReceipt()
            client.acknowledgeRecoveryGeneration(any())
        }
    }

    @Test
    fun `retireAndPurgeAccountState retires device boundedly, rotates deviceId on re-sign-in, and guards self-revoke`() =
        kotlinx.coroutines.test.runTest {
            val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
            val aliceDid = "did:plc:alice123"
            val manager =
                MlsSdkManager.forTesting(
                    filesDir = tempFolder.newFolder("retire-files"),
                    databasesDir = tempFolder.newFolder("retire-dbs"),
                    keyStore = keyStore,
                    transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer live-token" }),
                    mlsOptInProvider = { false },
                )
            manager.onAccountSessionAvailable(
                did = aliceDid,
                evidence = sessionEvidence(),
            )
            val firstDeviceId = manager.currentActorDeviceIdOrNull()
            assertNotNull(firstDeviceId)

            // Self-revocation guard on revokeLabyrinthDevice must reject current device immediately!
            val selfRevokeErr = runCatching { manager.revokeLabyrinthDevice(firstDeviceId!!) }.exceptionOrNull()
            assertTrue(selfRevokeErr is IllegalArgumentException)
            assertTrue(selfRevokeErr!!.message.orEmpty().contains("Sign out"))

            var retiredDid: String? = null
            manager.retireDeviceHook = { _, did ->
                retiredDid = did
            }
            manager.retireAndPurgeAccountState(aliceDid)
            assertEquals(aliceDid, retiredDid)
            assertNull("Purge must clear persisted device_id", manager.peekCurrentDeviceId(aliceDid))

            // Re-signing in on the same install must mint a fresh UUIDv4 deviceId!
            // A sign-in after the purge presents the account's current revision.
            assertTrue(
                manager.onAccountSessionAvailable(
                    did = aliceDid,
                    evidence = sessionEvidence(),
                    expectedRevision = manager.accountRevision(aliceDid),
                ),
            )
            val secondDeviceId = manager.currentActorDeviceIdOrNull()
            assertNotNull(secondDeviceId)
            assertFalse("Re-sign-in after sign-out must rotate deviceId", firstDeviceId == secondDeviceId)

            // Account deletion hook executes and purges local state
            var deletedDid: String? = null
            manager.deleteAccountDataHook = { _, did -> deletedDid = did }
            manager.deleteAccountDataForAccount(aliceDid)
            assertEquals(aliceDid, deletedDid)
            assertNull(manager.peekCurrentDeviceId(aliceDid))

            // PendingDeviceAccess classifier recognizes orchestrator & HTTP 403 error markers
            assertTrue(MlsSdkManager.isPendingDeviceAccessError(IllegalStateException("PendingDeviceAccess: device awaiting OTC pairing")))
            assertTrue(MlsSdkManager.isPendingDeviceAccessMessage("HTTP 403 device_pending_approval"))
        }

    @Test
    fun `hosted deletion requests peer confirmation with chat off and retains the journal for provider retry`() {
        val did = "did:plc:alice"
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("hosted-deletion-files"),
                databasesDir = tempFolder.newFolder("hosted-deletion-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
                mlsOptInProvider = { false },
            )
        val evidence = MlsSessionEvidence("https://alice.example", "https://gateway.example", true, emptyList())
        manager.onAccountSessionAvailable(did, evidence)
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        manager.openClientForDeleteOverride = { _, _, _, _ -> client }
        assertTrue(runCatching { manager.confirmHostedAccountErasure("did:plc:bob", evidence) }.isFailure)
        assertTrue(runCatching { manager.confirmHostedAccountErasure(did, evidence.copy(accountPdsEndpoint = null)) }.isFailure)
        io.mockk.every { client.deleteAccountDataForHostedAccount() } throws IllegalStateException("PeerErasurePending")
        assertTrue(runCatching { manager.confirmHostedAccountErasure(did, evidence) }.isFailure)
        val device = checkNotNull(manager.peekCurrentDeviceId(did))
        io.mockk.every { client.deleteAccountDataForHostedAccount() } returns Unit
        manager.confirmHostedAccountErasure(did, evidence)
        assertEquals(device, manager.peekCurrentDeviceId(did))
        io.mockk.verify(exactly = 2) { client.deleteAccountDataForHostedAccount() }
        io.mockk.verify(exactly = 0) { client.deleteAccountData() }
    }

    @Test
    fun `deleteAccountDataForAccount fails closed and preserves local signing keys and DB on open or remote wipe failure`() {
        val filesDir = tempFolder.newFolder("delete-failclosed-files")
        val dbsDir = tempFolder.newFolder("delete-failclosed-dbs")
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val aliceDid = "did:plc:alice123"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid)

        val manager =
            MlsSdkManager.forTesting(
                filesDir = filesDir,
                databasesDir = dbsDir,
                keyStore = keyStore,
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer live-token" }),
                mlsOptInProvider = { true },
            )

        // Seed persisted signing key, device_id, and local `<hash>.db` WITHOUT hydrating `spacesStatusFlow`
        // (simulating cold start straight into Settings -> Delete Account where `spacesStatusFlow.value.eligible == false`).
        assertFalse(manager.spacesStatusFlow.value.eligible)
        val storageDir = File(filesDir, "catbird-mls").apply { mkdirs() }
        val dbFile = File(storageDir, "$aliceHash.db").apply { writeBytes(ByteArray(128) { 0x42 }) }
        keyStore.storeSignatureKeypair("$aliceHash:sig", byteArrayOf(9, 8, 7, 6))
        val seededDeviceId = "550e8400-e29b-41d4-a716-446655440000"
        keyStore.storeSignatureKeypair("$aliceHash:device_id", seededDeviceId.toByteArray(Charsets.UTF_8))

        // 1. Client open failure on cold start (before Spaces eligibility hydration) MUST throw and preserve keys/DB!
        manager.openClientForDeleteOverride = { _, _, _, _ ->
            throw IllegalStateException("SQLCipher open failed")
        }
        val openErr = runCatching { manager.deleteAccountDataForAccount(aliceDid) }.exceptionOrNull()
        assertTrue("Client open failure must propagate fail-closed", openErr is IllegalStateException)
        assertTrue("Local <hash>.db must survive failed open", dbFile.exists())
        assertEquals("device_id must survive failed open", seededDeviceId, manager.peekCurrentDeviceId(aliceDid))
        assertNotNull("Signing key must survive failed open", keyStore.loadSignatureKeypair("$aliceHash:sig"))

        // 2. Previously enrolled user (`<hash>.db` exists) who toggled `mlsChatEnabled = false`:
        //    remote `deleteAccountData` failure MUST still execute, throw, and preserve local signing keys & DB!
        manager.setMlsChatEnabled(false)
        assertFalse(manager.isMlsChatEnabled())
        val mockClient = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        manager.openClientForDeleteOverride = { _, _, _, _ -> mockClient }
        manager.deleteAccountDataHook = { client, _ ->
            assertNotNull("Client must be opened even when mlsChatEnabled=false if <hash>.db exists", client)
            throw IllegalStateException("mls-ds deleteAccountData 503")
        }
        val remoteErr = runCatching { manager.deleteAccountDataForAccount(aliceDid) }.exceptionOrNull()
        assertTrue("Remote deleteAccountData failure must propagate fail-closed", remoteErr is IllegalStateException)
        assertTrue(remoteErr!!.message.orEmpty().contains("503"))
        assertTrue("Local <hash>.db must survive failed remote wipe", dbFile.exists())
        assertEquals("device_id must survive failed remote wipe", seededDeviceId, manager.peekCurrentDeviceId(aliceDid))
        assertNotNull("Signing key must survive failed remote wipe", keyStore.loadSignatureKeypair("$aliceHash:sig"))

        // 3. Retry succeeds -> remote wipe completes first, then local signing keys & `<hash>.db` are purged!
        var wipedDid: String? = null
        manager.deleteAccountDataHook = { client, did ->
            assertNotNull(client)
            wipedDid = did
        }
        manager.deleteAccountDataForAccount(aliceDid)
        assertEquals(aliceDid, wipedDid)
        assertFalse("Local <hash>.db must be deleted after successful remote wipe", dbFile.exists())
        assertNull("device_id must be purged after successful remote wipe", manager.peekCurrentDeviceId(aliceDid))
        assertNull("Signing key must be purged after successful remote wipe", keyStore.loadSignatureKeypair("$aliceHash:sig"))
    }

    @Test
    fun `MLSImageCache and fetchSpaceBlob resolve 3-part Space locators via space getBlob and reject retired mls-ds blobIds`() =
        kotlinx.coroutines.test.runTest {
            val samplePlaintext = "space-encrypted-jpeg-payload".toByteArray(Charsets.UTF_8)
            val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(samplePlaintext)
            val sha256Hex =
                MLSBlobCrypto.bytesToHex(
                    java.security.MessageDigest
                        .getInstance("SHA-256")
                        .digest(ciphertext),
                )
            val spaceUri = "at://did:plc:alice123/blue.catbird.partridge.conversation/convo-99"
            val repoDid = "did:plc:alice123"
            val cid = "bafkreimockspaceblob123"
            val locator = "$spaceUri|$repoDid|$cid"

            var observedUrl: String? = null
            var httpCalls = 0
            val okHttp =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        httpCalls += 1
                        observedUrl = chain.request().url.toString()
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .headers(Headers.headersOf("Content-Type", "application/octet-stream"))
                            .body(ciphertext.toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }.build()

            val manager =
                MlsSdkManager.forTesting(
                    filesDir = tempFolder.newFolder("space-blob-files"),
                    databasesDir = tempFolder.newFolder("space-blob-dbs"),
                    keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                    transport = AndroidPlatformTransport(okHttp, authHeaderProvider = { "Bearer pds-token" }),
                    mlsOptInProvider = { true },
                )
            manager.onAccountSessionAvailable(
                did = repoDid,
                evidence = sessionEvidence(pdsEndpoint = "https://swan.place"),
            )

            val cache = MLSImageCache(manager)
            val decrypted1 = cache.getImageBytes(locator, key, iv, sha256Hex)
            assertArrayEquals(samplePlaintext, decrypted1)
            assertEquals(1, httpCalls)
            assertNotNull(observedUrl)
            assertTrue(observedUrl!!.startsWith("https://swan.place/xrpc/com.atproto.space.getBlob?"))
            assertTrue(observedUrl!!.contains("repo=did%3Aplc%3Aalice123") || observedUrl!!.contains("repo=did:plc:alice123"))
            assertTrue(observedUrl!!.contains("cid=$cid"))

            // Second read must hit the in-memory LRU cache without issuing another HTTP call
            val decrypted2 = cache.getImageBytes(locator, key, iv, sha256Hex)
            assertArrayEquals(samplePlaintext, decrypted2)
            assertEquals(1, httpCalls)

            // Retired bare mls-ds blob IDs must fail closed with IllegalArgumentException
            val retiredErr =
                runCatching {
                    cache.downloadEncryptedBlob("retired-mls-ds-blob-uuid")
                }.exceptionOrNull()
            assertTrue(retiredErr is IllegalArgumentException)
            assertTrue(retiredErr!!.message.orEmpty().contains("spaceURI"))

            // Arbitrary HTTP/HTTPS URLs (external, loopback, PDS/gateway) and malformed locators must fail closed with zero HTTP calls
            val rejectedLocators =
                listOf(
                    "http://evil.example/image.enc",
                    "https://evil.example/image.enc",
                    "HTTPS://127.0.0.1:8443/internal",
                    "https://api.catbird.blue/xrpc/com.atproto.server.getSession",
                    "https://chat.catbird.blue/xrpc/blue.catbird.chat.getEntries",
                    "https://swan.place/xrpc/com.atproto.space.getBlob?cid=abc",
                    "https://evil.example/space|$repoDid|$cid",
                    "$spaceUri|not-a-did|$cid",
                    "$spaceUri|$repoDid|bafy invalid cid",
                    "$spaceUri|$repoDid|$cid|extra-segment",
                    "$spaceUri|$repoDid|../traversal",
                )
            val callsBeforeRejections = httpCalls
            for (bad in rejectedLocators) {
                val err =
                    runCatching {
                        cache.downloadEncryptedBlob(bad)
                    }.exceptionOrNull()
                assertTrue("Expected IllegalArgumentException for '$bad', got $err", err is IllegalArgumentException)
                val getErr =
                    runCatching {
                        cache.getImageBytes(bad, key, iv, sha256Hex)
                    }.exceptionOrNull()
                assertTrue(
                    "Expected IllegalArgumentException from getImageBytes for '$bad', got $getErr",
                    getErr is IllegalArgumentException,
                )
            }
            assertEquals("Rejected locators must issue zero HTTP requests", callsBeforeRejections, httpCalls)

            // fetchSpaceBlob must reject non-HTTPS PDS base endpoints and invalid locator parts with zero HTTP calls
            val nonHttpsManager =
                MlsSdkManager.forTesting(
                    filesDir = tempFolder.newFolder("space-blob-http-files"),
                    databasesDir = tempFolder.newFolder("space-blob-http-dbs"),
                    keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                    transport = AndroidPlatformTransport(okHttp, authHeaderProvider = { "Bearer pds-token" }),
                    mlsOptInProvider = { true },
                )
            nonHttpsManager.onAccountSessionAvailable(
                did = repoDid,
                evidence = sessionEvidence(pdsEndpoint = "http://swan.place"),
            )
            val nonHttpsErr =
                runCatching {
                    nonHttpsManager.fetchSpaceBlob(spaceUri, repoDid, cid)
                }.exceptionOrNull()
            assertTrue("Expected IllegalStateException for non-HTTPS PDS base, got $nonHttpsErr", nonHttpsErr is IllegalStateException)
            assertEquals("Non-HTTPS PDS base must issue zero HTTP requests", callsBeforeRejections, httpCalls)
        }

    @Test
    fun `MLSImageCache scopes entries by canonical account DID and crypto digest and zero-fills on eviction`() =
        kotlinx.coroutines.test.runTest {
            val plaintext = "secret-decrypted-chat-photo".toByteArray(Charsets.UTF_8)
            val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)
            val sha256Hex =
                MLSBlobCrypto.bytesToHex(
                    java.security.MessageDigest
                        .getInstance("SHA-256")
                        .digest(ciphertext),
                )
            val aliceDid = "did:plc:alice123"
            val bobDid = "did:plc:bob456"
            val spaceUri = "at://did:plc:alice123/blue.catbird.partridge.conversation/convo-iso"
            val cid = "bafkreiisolationtest123"
            val locator = "$spaceUri|$aliceDid|$cid"

            var httpCalls = 0
            val okHttp =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        httpCalls += 1
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .headers(Headers.headersOf("Content-Type", "application/octet-stream"))
                            .body(ciphertext.toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }.build()

            val manager =
                MlsSdkManager.forTesting(
                    filesDir = tempFolder.newFolder("cache-iso-files"),
                    databasesDir = tempFolder.newFolder("cache-iso-dbs"),
                    keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                    transport = AndroidPlatformTransport(okHttp, authHeaderProvider = { "Bearer token" }),
                    mlsOptInProvider = { true },
                )
            manager.onAccountSessionAvailable(
                did = "$aliceDid#device-1",
                evidence = sessionEvidence(pdsEndpoint = "https://swan.place"),
            )

            val cache = MLSImageCache(manager)

            // 1. Alice populates cache; uppercase sha256Hex still hits because digest is normalized.
            val first = cache.getImageBytes(locator, key, iv, sha256Hex)
            assertArrayEquals(plaintext, first)
            assertEquals(1, httpCalls)
            val second = cache.getImageBytes(locator, key, iv, sha256Hex.uppercase())
            assertArrayEquals(plaintext, second)
            assertEquals("Normalized sha256Hex for same account must hit cache", 1, httpCalls)

            val aliceKey = cache.buildCacheKey(aliceDid, locator, key, iv, sha256Hex)!!
            val storedAliceBuf = cache.peekStoredBytesForTesting(aliceKey)
            assertNotNull(storedAliceBuf)

            // 2. Wrong key, wrong iv, or wrong sha256 must NOT hit Alice's cached plaintext!
            val wrongKey = key.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
            val wrongIv = iv.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
            assertTrue(runCatching { cache.getImageBytes(locator, wrongKey, iv, sha256Hex) }.isFailure)
            assertTrue(runCatching { cache.getImageBytes(locator, key, wrongIv, sha256Hex) }.isFailure)
            assertTrue(runCatching { cache.getImageBytes(locator, key, iv, "0".repeat(64)) }.isFailure)
            assertEquals("Each mismatched crypto read must miss cache and fail decrypt", 4, httpCalls)

            // 3. Switch active account to Bob: Bob MUST NOT hit Alice's cached entry even with the same blobId!
            manager.onAccountSessionAvailable(
                did = bobDid,
                evidence = sessionEvidence(pdsEndpoint = "https://swan.place"),
            )
            assertTrue(
                "Bob with wrong key must NOT read Alice's cached plaintext",
                runCatching { cache.getImageBytes(locator, wrongKey, iv, sha256Hex) }.isFailure,
            )
            assertEquals(5, httpCalls)

            // Bob with valid key fetches and caches under Bob's own scope.
            val bobPlaintext = cache.getImageBytes(locator, key, iv, sha256Hex)
            assertArrayEquals(plaintext, bobPlaintext)
            assertEquals(6, httpCalls)
            assertEquals(2, cache.cachedEntryCount())

            val bobKey = cache.buildCacheKey(bobDid, locator, key, iv, sha256Hex)!!
            val storedBobBuf = cache.peekStoredBytesForTesting(bobKey)
            assertNotNull(storedBobBuf)

            // 4. evictAccount(aliceDid#fragment) removes & zero-fills Alice only; Bob remains cached.
            cache.evictAccount("DID:PLC:alice123#other-device")
            assertEquals(1, cache.cachedEntryCount())
            assertTrue("Evicted Alice buffer must be zero-filled", storedAliceBuf!!.all { it == 0.toByte() })
            assertArrayEquals(plaintext, cache.getImageBytes(locator, key, iv, sha256Hex))
            assertEquals("Bob's cache entry must remain warm after Alice eviction", 6, httpCalls)

            // 5. clear() removes & zero-fills Bob's entry too.
            cache.clear()
            assertEquals(0, cache.cachedEntryCount())
            assertEquals(0, cache.currentCacheBytes())
            assertTrue("Cleared Bob buffer must be zero-filled", storedBobBuf!!.all { it == 0.toByte() })

            // 6. Unscoped state (no active DID): decrypt works without caching into memory.
            val nullDidManager = io.mockk.mockk<MlsSdkManager>(relaxed = true)
            io.mockk.every { nullDidManager.currentDidOrNull() } returns null
            var unscopedFetches = 0
            io.mockk.every { nullDidManager.fetchSpaceBlob(spaceUri, aliceDid, cid) } answers {
                unscopedFetches += 1
                ciphertext
            }
            val noDidCache = MLSImageCache(nullDidManager)
            assertNull(noDidCache.buildCacheKey("   ", locator, key, iv, sha256Hex))
            assertArrayEquals(plaintext, noDidCache.getImageBytes(locator, key, iv, sha256Hex))
            assertArrayEquals(plaintext, noDidCache.getImageBytes(locator, key, iv, sha256Hex))
            assertEquals("No active DID must bypass cache insertion", 0, noDidCache.cachedEntryCount())
            assertEquals("Unscoped reads must fetch each time without caching", 2, unscopedFetches)
        }

    @Test
    fun `Stage 2 unified SDK methods fail closed when client is inactive and guard self-revocation`() {
        val aliceDid = "did:plc:alice123"
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("stage2-guard-files"),
                databasesDir = tempFolder.newFolder("stage2-guard-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
                mlsOptInProvider = { false },
            )
        manager.onAccountSessionAvailable(
            did = aliceDid,
            evidence = sessionEvidence(),
        )
        val selfDeviceId = manager.currentActorDeviceIdOrNull()!!

        // Self-revocation on unified revokeDeviceUnified must reject immediately with IllegalArgumentException
        val selfRevokeErr = runCatching { manager.revokeDeviceUnified(selfDeviceId) }.exceptionOrNull()
        assertTrue(selfRevokeErr is IllegalArgumentException)
        assertTrue(selfRevokeErr!!.message.orEmpty().contains("Sign out"))

        // Inactive client guards fail closed with IllegalStateException across Stage 2 methods
        assertTrue(runCatching { manager.approveDevice("22222222-2222-4222-8222-222222222222") }.exceptionOrNull() is IllegalStateException)
        assertTrue(
            runCatching { manager.revokeDeviceUnified("22222222-2222-4222-8222-222222222222") }.exceptionOrNull()
                is IllegalStateException,
        )
        assertTrue(runCatching { manager.startOtcPairing("123456") }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { manager.respondOtcPairing("0011223344556677", "123456") }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { manager.verifyAndReindexHistory("convo-1") }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { manager.advanceReadState("convo-1", 10uL) }.exceptionOrNull() is IllegalStateException)
        assertTrue(
            runCatching {
                manager.uploadConversationAttachment("convo-1", byteArrayOf(1, 2, 3), "image/jpeg")
            }.exceptionOrNull() is IllegalStateException,
        )
    }

    @Test
    fun `leaveConversation fails closed on inactive client or error and marks left only after SDK success`() {
        val aliceDid = "did:plc:alice123"
        val now = java.util.Date(1_700_000_000_000L)
        val seededConvo =
            blue.catbird.data.local.db.entity.ConversationEntity(
                conversationID = "convo-1",
                currentUserDID = aliceDid,
                groupId = byteArrayOf(1, 2, 3, 4),
                epoch = 3L,
                createdAt = now,
                updatedAt = now,
                isActive = true,
            )

        var optIn = false
        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("leave-failclosed-files"),
                databasesDir = tempFolder.newFolder("leave-failclosed-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
                mlsOptInProvider = { optIn },
            )
        manager.seedConversationForTesting(seededConvo)

        // 1. Missing active DID -> throws IllegalStateException and leaves ConversationEntity active
        val missingDidErr = runCatching { manager.leaveConversation("convo-1") }.exceptionOrNull()
        assertTrue(missingDidErr is IllegalStateException)
        assertTrue(
            manager.conversationsFlow.value
                .single { it.conversationID == "convo-1" }
                .isActive,
        )

        // 2. Inactive MLS client -> throws IllegalStateException and leaves ConversationEntity active
        manager.setActiveClientForTesting(null, aliceDid, eligible = true)
        val inactiveErr = runCatching { manager.leaveConversation("convo-1") }.exceptionOrNull()
        assertTrue(inactiveErr is IllegalStateException)
        assertTrue(
            manager.conversationsFlow.value
                .single { it.conversationID == "convo-1" }
                .isActive,
        )

        // 3. Active client where SDK leaveConversation throws -> propagates exception and keeps ConversationEntity active
        optIn = true
        val mockClient = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(mockClient, aliceDid, eligible = true)
        io.mockk.every { mockClient.listRequests(any()) } returns emptyList()
        io.mockk.every { mockClient.leaveConversation("convo-1") } throws IllegalStateException("mls-ds leave 503")
        val sdkLeaveErr = runCatching { manager.leaveConversation("convo-1") }.exceptionOrNull()
        assertTrue(sdkLeaveErr is IllegalStateException)
        assertTrue(sdkLeaveErr!!.message.orEmpty().contains("503"))
        assertTrue(
            manager.conversationsFlow.value
                .single { it.conversationID == "convo-1" }
                .isActive,
        )

        assertActiveLeaveMarksLeft(manager, mockClient)
        assertPendingDirectRequestDeclineBehavior(manager, mockClient, seededConvo, aliceDid)
    }

    private fun assertActiveLeaveMarksLeft(
        manager: MlsSdkManager,
        mockClient: CatbirdMlsClient,
    ) {
        val expectedOutcome =
            LeaveConversationOutcome(
                leftImmediately = false,
                leaveRequestId = "leave-req-7",
                rearchivedMessages = 4u,
            )
        io.mockk.every { mockClient.leaveConversation("convo-1") } returns expectedOutcome
        io.mockk.every { mockClient.listConversations(any(), any()) } returns
            listOf(
                ConversationRow(
                    conversationId = "convo-1",
                    groupId = byteArrayOf(1, 2, 3, 4),
                    generation = 0L,
                    epoch = 3L,
                    lastSeq = 10L,
                    sequencerDid = "did:web:chat.catbird.blue",
                    spaceUri = null,
                    title = "Team Chat",
                    unreadCount = 0L,
                    updatedAtMs = 1_700_000_000_000L,
                ),
            )
        val outcome = manager.leaveConversation("convo-1")
        assertEquals(expectedOutcome, outcome)
        assertFalse(
            manager.conversationsFlow.value
                .single { it.conversationID == "convo-1" }
                .isActive,
        )
    }

    private fun assertPendingDirectRequestDeclineBehavior(
        manager: MlsSdkManager,
        mockClient: CatbirdMlsClient,
        seededConvo: blue.catbird.data.local.db.entity.ConversationEntity,
        aliceDid: String,
    ) {
        val reqConvo = seededConvo.copy(conversationID = "convo-req-2", isActive = true)
        manager.seedConversationForTesting(reqConvo)
        val pendingRequest =
            RequestRow(
                requestId = "req-2",
                conversationId = "convo-req-2",
                senderDid = "did:plc:bob456",
                recipientDid = aliceDid,
                consent = "incomingPending",
                firstMessageId = null,
                firstMessageArchived = false,
                payloadJson = "{}",
                expiresAtMs = 1_800_000_000_000L,
                updatedAtMs = 1_700_000_000_000L,
            )
        manager.seedRequestForTesting(pendingRequest)
        io.mockk.every { mockClient.listRequests(null) } returns listOf(pendingRequest)
        io.mockk.every { mockClient.listConversations(any(), any()) } returns
            listOf(
                ConversationRow(
                    conversationId = "convo-req-2",
                    groupId = byteArrayOf(1, 2, 3, 4),
                    generation = 0L,
                    epoch = 3L,
                    lastSeq = 1L,
                    sequencerDid = "did:web:chat.catbird.blue",
                    spaceUri = null,
                    title = null,
                    unreadCount = 1L,
                    updatedAtMs = 1_700_000_000_000L,
                ),
            )
        io.mockk.every { mockClient.declineDirectRequest("req-2") } throws IllegalStateException("decline 502")
        val declineErr = runCatching { manager.leaveConversation("convo-req-2") }.exceptionOrNull()
        assertTrue(declineErr is IllegalStateException)
        assertTrue(declineErr!!.message.orEmpty().contains("502"))
        assertTrue(
            manager.conversationsFlow.value
                .single { it.conversationID == "convo-req-2" }
                .isActive,
        )

        io.mockk.every { mockClient.declineDirectRequest("req-2") } returns Unit
        val declineOutcome = manager.leaveConversation("convo-req-2")
        assertNull(declineOutcome)
        assertFalse(
            manager.conversationsFlow.value
                .single { it.conversationID == "convo-req-2" }
                .isActive,
        )
    }

    @Test
    fun `removeRecoveryMethodHex validates hex ID and preserves unacknowledged replacement code`() {
        val did = "did:plc:bob"
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey())
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        val statusAfterSetup =
            LabyrinthBackupStatus(
                backupEnabled = true,
                mailboxSpaceUri = "at://did:plc:bob/com.atproto.space.mailbox/labyrinth",
                epochSeq = 4uL,
                hasRecoveryCode = true,
                hasPasskeyPrf = false,
                recoveryNeedsAttention = true,
                recoveryGeneration = 77uL,
                activeDeviceIds = listOf("11111111-1111-4111-8111-111111111111"),
                recoveryMethodStale = false,
                rotationExclusions = emptyList(),
                pendingDirectoryEpoch = null,
                directoryPublicationStalled = false,
                directoryPublicationRetryCount = 0uL,
                directoryPublicationError = null,
            )
        val statusAfterRemove = statusAfterSetup.copy(epochSeq = 5uL)
        val oldIdBytes = ByteArray(16) { idx -> (idx + 1).toByte() }
        val oldIdHex = "0102030405060708090a0b0c0d0e0f10"
        io.mockk.every { client.setupRecoveryCodeWithReceipt() } returns
            GeneratedRecoveryCode(code = "REPLACEMENT-CODE-40", recoveryGeneration = 77uL)
        io.mockk.every { client.labyrinthStatus() } returns statusAfterSetup
        io.mockk.every { client.removeRecoveryMethod(match { it.contentEquals(oldIdBytes) }) } returns
            LabyrinthRevocationOutcome(
                status = statusAfterRemove,
                rekeyedRecoveryCode = null,
                rekeyedPasskeyIds = emptyList(),
            )

        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("remove-method-files"),
                databasesDir = tempFolder.newFolder("remove-method-dbs"),
                keyStore = keyStore,
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { true },
            )
        manager.setActiveClientForTesting(client, did, eligible = true)

        assertEquals("REPLACEMENT-CODE-40", manager.setupRecoveryCode())
        assertTrue(runCatching { manager.removeRecoveryMethodHex("invalid-hex") }.isFailure)

        val outcome = manager.removeRecoveryMethodHex(oldIdHex.uppercase())
        assertEquals(5uL, outcome.status.epochSeq)
        assertEquals(5uL, manager.labyrinthStatusFlow.value?.epochSeq)
        assertEquals(
            "REPLACEMENT-CODE-40",
            manager.pendingRecoveryNoticeFlow.value?.replacementRecoveryCode,
        )
        assertEquals(77uL, manager.pendingRecoveryNoticeFlow.value?.generation)
    }

    @Test
    fun `refreshStateFromSdk runs O(1) FFI queries without getGroupMetadata across 200 convos and keeps description`() {
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        val did = "did:plc:scale200"
        val rows =
            (1..200).map { idx ->
                ConversationRow(
                    conversationId = "convo-$idx",
                    groupId = byteArrayOf(idx.toByte()),
                    generation = 1L,
                    epoch = 3L,
                    lastSeq = 10L,
                    sequencerDid = "did:web:chat.catbird.blue",
                    spaceUri = "at://$did/com.atproto.space.group/convo-$idx",
                    title = "Group $idx",
                    unreadCount = 0L,
                    updatedAtMs = 1_760_000_000_000L + idx,
                )
            }
        io.mockk.every { client.listConversations(null, 200u) } returns rows
        io.mockk.every { client.listRequests("incomingPending") } returns emptyList()
        io.mockk.every { client.getGroupMetadata("convo-42") } returns
            GroupMetadataRow(
                conversationId = "convo-42",
                metadataVersion = 1L,
                epoch = 3L,
                title = "Group 42 Updated",
                description = "On-demand description",
                avatarSetterDid = null,
                avatarBlobCid = null,
                avatarSymKey = null,
                avatarSha256 = null,
                avatarMimeType = null,
                metadataJson = "{}",
                updatedAtMs = 1_760_000_000_500L,
            )

        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("scale-200-files"),
                databasesDir = tempFolder.newFolder("scale-200-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { true },
            )
        manager.setActiveClientForTesting(client, did, eligible = true)

        manager.refreshStateFromSdk(conversationId = null)

        assertEquals(200, manager.conversationsFlow.value.size)
        io.mockk.verify(exactly = 1) { client.listConversations(null, 200u) }
        io.mockk.verify(exactly = 1) { client.listRequests("incomingPending") }
        io.mockk.verify(exactly = 0) { client.getGroupMetadata(any()) }

        // On-demand metadata load updates target conversation
        manager.refreshGroupMetadata("convo-42")
        io.mockk.verify(exactly = 1) { client.getGroupMetadata("convo-42") }
        val loaded42 = manager.getConversationSnapshot("convo-42")
        assertEquals("Group 42 Updated", loaded42?.title)
        assertEquals("On-demand description", loaded42?.description)

        // Subsequent list refresh preserves already-loaded description without re-querying getGroupMetadata
        manager.refreshStateFromSdk(conversationId = null)
        io.mockk.verify(exactly = 1) { client.getGroupMetadata("convo-42") }
        assertEquals("On-demand description", manager.getConversationSnapshot("convo-42")?.description)
    }

    @Test
    fun `changeObserver and mutations scope FFI queries without N+1 metadata or duplicate listMembers`() {
        val client = io.mockk.mockk<CatbirdMlsClient>(relaxed = true)
        val did = "did:plc:scoped"
        val row =
            ConversationRow(
                conversationId = "convo-1",
                groupId = byteArrayOf(1),
                generation = 1L,
                epoch = 2L,
                lastSeq = 5L,
                sequencerDid = "did:web:chat.catbird.blue",
                spaceUri = null,
                title = "Team",
                unreadCount = 1L,
                updatedAtMs = 1_760_000_000_000L,
            )
        val sentMsg =
            MessageRow(
                messageId = "msg-1",
                conversationId = "convo-1",
                groupId = byteArrayOf(1),
                epoch = 2L,
                seq = 6L,
                senderDid = did,
                senderDeviceId = "dev-1",
                plaintextJson = """{"version":1,"messageType":"text","text":"hi"}""",
                createdAtMs = 1_760_000_001_000L,
                isOwn = true,
            )
        io.mockk.every { client.listConversations(null, 200u) } returns listOf(row)
        io.mockk.every { client.listRequests("incomingPending") } returns emptyList()
        io.mockk.every { client.listMessages("convo-1", null, 100u) } returns listOf(sentMsg)
        io.mockk.every { client.listMembers("convo-1") } returns listOf(did, "did:plc:bob")
        io.mockk.every { client.sendMessage("convo-1", any(), any()) } returns sentMsg
        io.mockk.every { client.addGroupMembers("convo-1", any()) } returns row

        val manager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("scoped-files"),
                databasesDir = tempFolder.newFolder("scoped-dbs"),
                keyStore = AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
                transport = AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { "Bearer test-token" }),
                mlsOptInProvider = { true },
            )
        manager.setActiveClientForTesting(client, did, eligible = true)

        // MessagesUpdated -> refreshes conversations + messages only
        manager.changeObserver.onChange(PlatformChangeEvent.MessagesUpdated("convo-1"))
        io.mockk.verify(exactly = 1) { client.listConversations(null, 200u) }
        io.mockk.verify(exactly = 1) { client.listMessages("convo-1", null, 100u) }
        io.mockk.verify(exactly = 0) { client.listRequests(any()) }
        io.mockk.verify(exactly = 0) { client.listMembers(any()) }
        io.mockk.verify(exactly = 0) { client.getGroupMetadata(any()) }

        // sendPayloadJson -> refreshes messages + conversations only, and reads this
        // conversation's settings once to tell whether it is a workspace channel
        manager.sendPayloadJson("convo-1", """{"version":1,"messageType":"text","text":"hi"}""")
        io.mockk.verify(exactly = 2) { client.listConversations(null, 200u) }
        io.mockk.verify(exactly = 2) { client.listMessages("convo-1", null, 100u) }
        io.mockk.verify(exactly = 0) { client.listRequests(any()) }
        io.mockk.verify(exactly = 1) { client.getGroupMetadata(any()) }

        // markConversationRead -> refreshes conversations only
        manager.markConversationRead("convo-1")
        io.mockk.verify(exactly = 3) { client.listConversations(null, 200u) }
        io.mockk.verify(exactly = 2) { client.listMessages("convo-1", null, 100u) }
        io.mockk.verify(exactly = 0) { client.listRequests(any()) }
        io.mockk.verify(exactly = 1) { client.getGroupMetadata(any()) }

        // addMembers -> calls listMembers ONCE (no duplicate call)
        manager.addMembers("convo-1", listOf("did:plc:bob"))
        io.mockk.verify(exactly = 1) { client.listMembers("convo-1") }
        io.mockk.verify(exactly = 4) { client.listConversations(null, 200u) }
        io.mockk.verify(exactly = 0) { client.listRequests(any()) }

        // declineRequest -> refreshes requests only
        manager.declineRequest("req-1")
        io.mockk.verify(exactly = 1) { client.listRequests("incomingPending") }
        io.mockk.verify(exactly = 4) { client.listConversations(null, 200u) }
    }
}

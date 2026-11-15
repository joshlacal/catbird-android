package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * `C6` Real Host-JVM UniFFI / JNA + Encrypted SQLCipher Bridge Suite (Zero MockK).
 *
 * Loads the compiled native `libcatbird_mls` dynamic library on the host JVM via JNA
 * (`blue.catbird.mls.*`), verifying UniFFI contract version + API checksums at library
 * init, exercising native DID canonicalization/hashing, identifier validation, Spaces
 * eligibility, pre-cutover artifact wiping, Circle E2EE key generation, live 2-device
 * post-quantum hybrid CPace + ML-KEM-768 OTC pairing (`I16`), SQLCipher 4 page/WAL
 * encryption (`I8`), background handle close/reopen (`I9`), `retireCurrentDevice`,
 * and `signOutAndWipe` with zero MockK mocks.
 */
class CatbirdMlsNativeJnaBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun freshWrappingKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `native JNA library loads verifies UniFFI checksums and validates canonical DID hashes`() {
        // Sanity check our pure-JVM BLAKE3 XOF helper against the official empty-input vector.
        val emptyBlake3Hex = Blake3SingleChunk.xof(ByteArray(0), 32)
            .joinToString("") { "%02x".format(it) }
        assertEquals(
            "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262",
            emptyBlake3Hex,
        )

        val buildId = getFfiBuildId()
        val buildInfo = getFfiBuildInfo()
        assertTrue("Expected mls-ffi build ID prefix, got: $buildId", buildId.startsWith("mls-ffi-"))
        assertTrue("Expected non-blank FFI build info", buildInfo.isNotBlank())

        val canonicalPlc = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
        val nativeHash = accountDidHashHex(canonicalPlc)
        assertEquals(64, nativeHash.length)
        assertEquals(MlsSdkManager.accountDidHashHex(canonicalPlc), nativeHash)

        // Verify fragment stripping, whitespace trimming, and did:web host lowercasing across FFI.
        assertEquals(
            nativeHash,
            accountDidHashHex("  $canonicalPlc#atproto  "),
        )
        val canonicalWeb = "did:web:alice.example.com"
        val webHash = accountDidHashHex(canonicalWeb)
        assertEquals(
            webHash,
            accountDidHashHex("  did:web:Alice.Example.COM#atproto_pds  "),
        )
        assertEquals(MlsSdkManager.accountDidHashHex(canonicalWeb), webHash)
        assertNotEquals(nativeHash, webHash)

        val blankResult = runCatching { accountDidHashHex("   ") }
        assertTrue("Blank DID must fail native FFI validation", blankResult.isFailure)

        // Native ChatV2 grammar validators + BasicCredential builder over JNA.
        val sampleDeviceId = "6f1c2a4e-8b3d-4c7a-9e21-5d0b8f3a7c14"
        val sampleConvoId = "550e8400-e29b-41d4-a716-446655440000"
        chatV2ValidateIdentifier(ChatV2IdentifierKind.BARE_DID, canonicalPlc)
        chatV2ValidateIdentifier(ChatV2IdentifierKind.DEVICE_ID, sampleDeviceId)
        chatV2ValidateIdentifier(ChatV2IdentifierKind.CONVERSATION_ID, sampleConvoId)

        val upperUuidCheck = runCatching {
            chatV2ValidateIdentifier(ChatV2IdentifierKind.DEVICE_ID, sampleDeviceId.uppercase())
        }
        assertTrue("Uppercase UUID must be rejected by native grammar check", upperUuidCheck.isFailure)

        val credential = chatV2BasicCredential(canonicalPlc, sampleDeviceId)
        assertTrue(credential.contains(canonicalPlc) && credential.contains(sampleDeviceId))

        // Native Spaces I15 eligibility + push inline threshold + pre-cutover wipe over JNA.
        val eligibleStatus = evaluateSpacesEligibility(
            SpacesEligibilityInput(
                accountDid = canonicalPlc,
                pdsEndpoint = "https://swan.catbird.blue",
                pdsSupportsSpaces = true,
                grantedOauthScopes = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES,
            )
        )
        assertTrue("Native evaluateSpacesEligibility must accept full Wave-2 scopes", eligibleStatus.eligible)
        assertTrue(eligibleStatus.blueskyDmsAvailable)

        assertTrue(shouldInlinePushCiphertext(ByteArray(512)))
        assertFalse(shouldInlinePushCiphertext(ByteArray(4096)))

        val wipeRoot = tempFolder.newFolder("native-pre-cutover-wipe")
        val legacySqlite = File(wipeRoot, "mls-legacy.sqlite").apply { writeText("old-mls") }
        val legacyLease = File(wipeRoot, "did.lease").apply { writeText("old-lease") }
        val legacyAccounts = File(wipeRoot, "accounts.json").apply { writeText("{}") }
        val preservedAppDb = File(wipeRoot, "catbird_app_db.sqlite").apply { writeText("keep-app-db") }
        val wipeReport = wipePreCutoverLocalArtifacts(wipeRoot.absolutePath)
        assertEquals(3, wipeReport.removedFiles.size)
        assertFalse(legacySqlite.exists())
        assertFalse(legacyLease.exists())
        assertFalse(legacyAccounts.exists())
        assertTrue("Non-MLS app DB must be preserved by pre-cutover wipe", preservedAppDb.exists())
    }

    @Test
    fun `encrypted SQLCipher CatbirdMlsClient open enroll OTC background retire and delete round-trip on host JVM without MockK`() {
        val storageRoot = tempFolder.newFolder("host-jna-sqlcipher-primary")
        val companionStorageRoot = tempFolder.newFolder("host-jna-sqlcipher-companion")
        val sharedWrappingKey = freshWrappingKey()
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(sharedWrappingKey)
        val companionKeyStore = AndroidKeyStoreBridge.inMemoryForTesting(freshWrappingKey())
        val observedEvents = mutableListOf<PlatformChangeEvent>()
        val observer = object : PlatformChangeObserver {
            override fun onChange(event: PlatformChangeEvent) {
                synchronized(observedEvents) {
                    observedEvents += event
                }
            }
        }

        val rawAliceDid = "  did:web:Alice.Catbird.Blue#atproto  "
        val canonicalAliceDid = "did:web:alice.catbird.blue"
        val bobDid = "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb"
        val alicePds = "https://alice.pds.catbird.blue"
        val bobPds = "https://bob.pds.catbird.blue"
        val dsDid = "did:web:mlschat.catbird.blue"
        val dsEndpoint = "https://mlschat.catbird.blue"

        val aliceHash = accountDidHashHex(canonicalAliceDid)
        val bobHash = accountDidHashHex(bobDid)
        val aliceDeviceId = "6f1c2a4e-8b3d-4c7a-9e21-5d0b8f3a7c14"
        val aliceCompanionDeviceId = "a11ce005-0000-4000-8000-000000000099"
        val bobDeviceId = "a3e9d7b2-4f6c-4e18-b5a0-c2d1f8e6b937"

        val transport = HostJvmProtocolHarnessTransport(
            pdsHostToDid = mapOf(
                "alice.pds.catbird.blue" to canonicalAliceDid,
                "bob.pds.catbird.blue" to bobDid,
            ),
            didToPdsEndpoint = mapOf(
                canonicalAliceDid to alicePds,
                bobDid to bobPds,
            ),
        )

        val aliceClient = CatbirdMlsClient.open(
            config = CatbirdMlsClientConfig(
                storageRoot = storageRoot.absolutePath,
                accountDid = rawAliceDid,
                deviceId = aliceDeviceId,
                homeDsDid = dsDid,
                homeDsEndpoint = dsEndpoint,
                pdsEndpoint = alicePds,
            ),
            keystore = keyStore,
            transport = transport,
            observer = observer,
        )

        val aliceCompanionClient = CatbirdMlsClient.open(
            config = CatbirdMlsClientConfig(
                storageRoot = companionStorageRoot.absolutePath,
                accountDid = canonicalAliceDid,
                deviceId = aliceCompanionDeviceId,
                homeDsDid = dsDid,
                homeDsEndpoint = dsEndpoint,
                pdsEndpoint = alicePds,
            ),
            keystore = companionKeyStore,
            transport = transport,
            observer = observer,
        )

        val bobClient = CatbirdMlsClient.open(
            config = CatbirdMlsClientConfig(
                storageRoot = storageRoot.absolutePath,
                accountDid = bobDid,
                deviceId = bobDeviceId,
                homeDsDid = dsDid,
                homeDsEndpoint = dsEndpoint,
                pdsEndpoint = bobPds,
            ),
            keystore = keyStore,
            transport = transport,
            observer = observer,
        )

        try {
            // 1. Canonical DID + accountDidHash across FFI and per-DID SQLCipher file isolation (I8).
            assertEquals(canonicalAliceDid, aliceClient.accountDid())
            assertEquals(aliceHash, aliceClient.accountDidHash())
            assertEquals(bobDid, bobClient.accountDid())
            assertEquals(bobHash, bobClient.accountDidHash())

            val mlsDir = File(storageRoot, "catbird-mls")
            val aliceDb = File(mlsDir, "$aliceHash.db")
            val bobDb = File(mlsDir, "$bobHash.db")
            assertTrue("Alice hashed SQLCipher DB must exist on disk", aliceDb.isFile)
            assertTrue("Bob hashed SQLCipher DB must exist on disk", bobDb.isFile)

            val allNames = storageRoot.walkTopDown().map { it.name }.toList()
            assertFalse(
                "Zero raw DID substrings permitted in filenames on disk (I8)",
                allNames.any {
                    it.contains("alice.catbird.blue", ignoreCase = true) || it.contains(bobDid)
                },
            )

            // 2. Native device enrollment + Labyrinth OwnerMailbox Space initialization + live 2-device PQ OTC (I16).
            val aliceReceipt = aliceClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue("Labyrinth backup must activate on enrollment", aliceReceipt.labyrinthBackupEnabled)

            val circleKey = aliceClient.circleKeyGenerate()
            assertEquals(32, circleKey.size)
            val derivedPostKey = aliceClient.circlePostKey(
                circleKey = circleKey,
                circleId = "circle-default",
                postUri = "at://$canonicalAliceDid/app.bsky.feed.post/3ktestpost01",
            )
            assertEquals(32, derivedPostKey.size)
            assertFalse(circleKey.contentEquals(derivedPostKey))

            val otcOffer = aliceClient.initiateOtcPairing()
            assertEquals(6, otcOffer.sixDigitCode.filter(Char::isDigit).length)

            val companionReceipt = aliceCompanionClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue(companionReceipt.labyrinthBackupEnabled)
            val otcInitiated = aliceCompanionClient.startOtcPairing(otcOffer.sixDigitCode)
            assertTrue("OTC sessionIdHex must be non-blank", otcInitiated.sessionIdHex.isNotBlank())

            aliceClient.respondOtcPairing(otcInitiated.sessionIdHex, null)
            val otcCompletion = aliceCompanionClient.completeOtcPairing(otcOffer.sixDigitCode)
            assertEquals(1184u, otcCompletion.initiatorMlkem768EkLen)
            assertEquals(1088u, otcCompletion.responderMlkem768CtLen)
            assertTrue("Live 2-device OTC completion must advance epoch >= 1", otcCompletion.newEpochSeq >= 1uL)
            transport.assertLiveProtocolExercised()

            // 3. I9 background checkpoint/close + I8 SQLCipher page & WAL encryption check + resume.
            val bgReport = aliceClient.prepareForBackground()
            assertTrue("prepareForBackground must close SQLCipher handle (I9)", bgReport.handleClosed)
            assertTrue(aliceClient.isHandleClosed())

            val rawDbLatin1 = aliceDb.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(
                "Bytes 0..16 must retain 32-byte plaintext SQLite header for WAL compatibility (I8)",
                rawDbLatin1.startsWith("SQLite format 3\u0000"),
            )
            val aliceWal = File(mlsDir, "$aliceHash.db-wal")
            val rawWalLatin1 = if (aliceWal.isFile) aliceWal.readBytes().toString(Charsets.ISO_8859_1) else ""
            for (secretMarker in listOf(canonicalAliceDid, "openmls_kv", "labyrinth_state", aliceDeviceId)) {
                assertFalse("SQLCipher must encrypt '$secretMarker' in .db", rawDbLatin1.contains(secretMarker))
                assertFalse("SQLCipher must encrypt '$secretMarker' in .db-wal", rawWalLatin1.contains(secretMarker))
            }

            // Opening the same encrypted SQLCipher file with a different wrapping key MUST fail auth.
            val wrongKeyStore = AndroidKeyStoreBridge.inMemoryForTesting(freshWrappingKey())
            val wrongKeyOpen = runCatching {
                CatbirdMlsClient.open(
                    config = CatbirdMlsClientConfig(
                        storageRoot = storageRoot.absolutePath,
                        accountDid = canonicalAliceDid,
                        deviceId = aliceDeviceId,
                        homeDsDid = dsDid,
                        homeDsEndpoint = dsEndpoint,
                        pdsEndpoint = alicePds,
                    ),
                    keystore = wrongKeyStore,
                    transport = transport,
                    observer = observer,
                )
            }
            assertTrue("Opening SQLCipher DB with wrong key must fail authentication", wrongKeyOpen.isFailure)

            aliceClient.resumeFromBackground()
            assertFalse(aliceClient.isHandleClosed())

            // 4. Bob enroll -> retireCurrentDevice publishes append-only signed deviceRevocation + wipes local DB & keys.
            val bobReceipt = bobClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue(bobReceipt.labyrinthBackupEnabled)
            bobClient.retireCurrentDevice()
            assertFalse("Bob .db must be deleted by retireCurrentDevice", bobDb.exists())
            assertFalse("Bob .db-wal must be deleted by retireCurrentDevice", File(mlsDir, "$bobHash.db-wal").exists())
            assertTrue(
                "retireCurrentDevice must query getOwnDevices and publish append-only createRecord",
                transport.exercisedRoutes().containsAll(
                    listOf("blue.catbird.chat.getOwnDevices", "com.atproto.repo.createRecord")
                ),
            )
            assertTrue(
                "retireCurrentDevice must publish signed blue.catbird.chat.deviceRevocation record on PDS",
                transport.hasRepoRecord(bobDid, "blue.catbird.chat.deviceRevocation", bobDeviceId),
            )

            // 5. Alice signOutAndWipe removes local SQLCipher artifacts and wrapped KeyStore keys.
            aliceClient.signOutAndWipe()
            assertFalse("Alice .db must be deleted by signOutAndWipe", aliceDb.exists())
            assertFalse("Alice .db-wal must be deleted by signOutAndWipe", aliceWal.exists())
            val missingKeyLookup = runCatching { keyStore.loadDbKey(aliceHash) }
            assertTrue("Alice wrapped DB key must be wiped on signOutAndWipe", missingKeyLookup.isFailure)
        } finally {
            runCatching { aliceCompanionClient.close() }
            runCatching { aliceClient.close() }
            runCatching { bobClient.close() }
        }
    }

    /**
     * Pure-JVM in-process PDS / `mls-ds` / ATProto Spaces protocol harness (`PlatformTransport`).
     * Implements RFC 9421 Space PoP + `Atproto-Space-Record` / `Atproto-Space-Commit` MACs,
     * `LtHash` (`BLAKE3` 2048-byte XOF + SHA-256), `STAR-lite`, and ATProto CARv1 Merkle
     * inclusion proofs (`com.atproto.sync.getRecord`) using standard JDK crypto — zero MockK.
     */
    private class HostJvmProtocolHarnessTransport(
        private val pdsHostToDid: Map<String, String>,
        private val didToPdsEndpoint: Map<String, String>,
    ) : PlatformTransport {
        private data class SpaceRecordKey(
            val space: String,
            val repo: String,
            val collection: String,
            val rkey: String,
        )

        private data class RepoRecordKey(
            val repo: String,
            val collection: String,
            val rkey: String,
        )

        private data class StoredRecord(
            val value: JsonObject,
            val dagCborBytes: ByteArray,
            val cidBytes: ByteArray,
            val cidString: String,
        )

        private data class SpaceOperation(
            val collection: String,
            val rkey: String,
            val rev: String,
            val cid: String?,
            val previousCid: String?,
        )

        private val json = Json { ignoreUnknownKeys = true }
        private val lock = Any()
        private var sequence = 0L
        private val signingKeys = HashMap<String, KeyPair>()
        private val kemKeys = HashMap<String, KeyPair>()
        private val spaceRecords = LinkedHashMap<SpaceRecordKey, StoredRecord>()
        private val spaceRevisions = HashMap<Pair<String, String>, String>()
        private val spaceOperations = HashMap<Pair<String, String>, MutableList<SpaceOperation>>()
        private val repoRecords = LinkedHashMap<RepoRecordKey, StoredRecord>()
        private val epochHeads = LinkedHashMap<String, MutableList<JsonObject>>()
        private val chatDeviceKeys = LinkedHashMap<String, MutableList<JsonObject>>()
        private val ownDeviceViews = LinkedHashMap<String, MutableList<JsonObject>>()
        private val deviceToDid = HashMap<String, String>()
        private val exercised = LinkedHashSet<String>()

        fun exercisedRoutes(): Set<String> = synchronized(lock) { LinkedHashSet(exercised) }

        fun hasRepoRecord(repo: String, collection: String, rkey: String): Boolean =
            synchronized(lock) { repoRecords.containsKey(RepoRecordKey(repo, collection, rkey)) }

        fun assertLiveProtocolExercised() {
            val required = setOf(
                "com.atproto.repo.createRecord",
                "com.atproto.repo.putRecord",
                "blue.catbird.chat.enrollDevice",
                "blue.catbird.chat.publishDirectRequestKeys",
                "blue.catbird.chat.replenishKeyPackages",
                "com.atproto.space.getDelegationToken",
                "com.atproto.space.authorizeSpaceSync",
                "com.atproto.space.applyWrites",
            )
            val missing = required - exercisedRoutes()
            check(missing.isEmpty()) {
                "Host JVM protocol path did not exercise: ${missing.sorted().joinToString()} (saw: ${exercisedRoutes()})"
            }
        }

        override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse =
            synchronized(lock) {
                val uri = URI.create(request.url)
                val host = uri.host.orEmpty().lowercase()
                val rawPath = uri.path.orEmpty()
                if (host == "plc.directory" && rawPath.startsWith("/did:plc:")) {
                    exercised += "plc.directory"
                    return@synchronized resolveDid(mapOf("did" to rawPath.removePrefix("/")), request.url)
                }
                if (rawPath == "/.well-known/did.json") {
                    exercised += ".well-known/did.json"
                    val didForHost = pdsHostToDid[host] ?: "did:web:$host"
                    return@synchronized resolveDid(mapOf("did" to didForHost), request.url)
                }
                val callerAccount = pdsHostToDid[host] ?: pdsHostToDid.values.first()
                val query = parseQuery(uri.rawQuery)
                val nsid = rawPath.substringAfterLast("/")
                exercised += nsid
                when (nsid) {
                    "com.atproto.repo.createRecord" -> createRepoRecord(callerAccount, request)
                    "com.atproto.repo.putRecord" -> putRepoRecord(callerAccount, request)
                    "com.atproto.repo.getRecord" -> getRepoRecord(query)
                    "com.atproto.repo.listRecords" -> listRepoRecords(query)
                    "com.atproto.repo.deleteRecord" -> deleteRepoRecord(callerAccount, request)
                    "com.atproto.sync.getRecord" -> syncGetRecordCar(query)

                    "blue.catbird.chat.enrollDevice" -> enrollDevice(request)
                    "blue.catbird.chat.getOwnDevices" -> getOwnDevices(query)
                    "blue.catbird.chat.publishDirectRequestKeys" ->
                        ok(buildJsonObject { put("published", true); put("revision", 1) })
                    "blue.catbird.chat.replenishKeyPackages" ->
                        ok(buildJsonObject { put("availableCount", 4) })
                    "blue.catbird.chat.deleteAccountData" ->
                        ok(buildJsonObject { put("deleted", true) })

                    "com.atproto.identity.resolveDid" -> resolveDid(query, request.url)
                    "com.atproto.space.getDelegationToken" -> getDelegationToken(callerAccount, query)
                    "com.atproto.space.authorizeSpaceSync",
                    "com.atproto.space.getSpaceCredential",
                    "blue.catbird.chat.relaySpaceCredential" -> spaceCredential(callerAccount, nsid, request)
                    "com.atproto.space.applyWrites" -> applySpaceWrites(callerAccount, request)
                    "com.atproto.space.deleteRecord" -> deleteSpaceRecord(callerAccount, request)
                    "com.atproto.space.deleteSpace" -> deleteSpace(request)
                    "com.atproto.space.listSpaces" -> listSpaces(callerAccount)
                    "com.atproto.space.getSpace" -> getSpace(callerAccount, query)
                    "com.atproto.space.listRecords" -> listSpaceRecords(query)
                    "com.atproto.space.getRecord" -> getSpaceRecord(query, request)
                    "com.atproto.space.getLatestCommit",
                    "com.atproto.space.getRepo",
                    "com.atproto.space.listRepoOps" -> spaceCommitOrRepoRead(nsid, query, request)
                    "com.atproto.space.listWriters",
                    "com.atproto.space.listRepos" -> listSpaceWriters(query, request)

                    "blue.catbird.labyrinth.getMailboxKeysRecord" -> getMailboxKeysRecord(query)
                    "blue.catbird.labyrinth.publishEpochHead" -> publishEpochHead(callerAccount, request)
                    "blue.catbird.labyrinth.getEpochHead" -> getEpochHead(query)
                    "blue.catbird.labyrinth.getChatDeviceKeys",
                    "blue.catbird.labyrinth.getMemberDevices" -> getChatDeviceKeys(query)
                    "blue.catbird.labyrinth.deleteEpochChain",
                    "blue.catbird.labyrinth.deleteAccountData" -> ok(buildJsonObject {})

                    else -> failure(501u, "XRPCNotSupported", "Host JVM harness has no route for $nsid")
                }
            }

        private fun nextSeq(): Long {
            sequence += 1
            return sequence
        }

        private fun tid(seq: Long): String {
            val alphabet = "234567abcdefghijklmnopqrstuvwxyz"
            val value = (1L shl 62) or seq
            return buildString(13) {
                for (shift in 60 downTo 0 step 5) {
                    append(alphabet[((value ushr shift) and 31L).toInt()])
                }
            }
        }

        private fun signingKeyFor(did: String): KeyPair = signingKeys.getOrPut(did) { p256KeyPair() }
        private fun kemKeyFor(did: String): KeyPair = kemKeys.getOrPut(did) { p256KeyPair() }

        private fun storeRecord(value: JsonObject): StoredRecord {
            val cbor = dagCbor(value)
            val digest = MessageDigest.getInstance("SHA-256").digest(cbor)
            val cidBytes = byteArrayOf(0x01, 0x71, 0x12, 0x20) + digest
            return StoredRecord(
                value = value,
                dagCborBytes = cbor,
                cidBytes = cidBytes,
                cidString = "b${base32Lower(cidBytes)}",
            )
        }

        private fun createRepoRecord(callerAccount: String, request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            val repo = body.str("repo")
            val collection = body.str("collection")
            val rkey = body.str("rkey").ifEmpty { tid(nextSeq()) }
            if (collection == MAILBOX_KEYS_COLLECTION && callerAccount != repo) {
                return failure(403u, "NotAuthorized", "repo mismatch")
            }
            val key = RepoRecordKey(repo = repo, collection = collection, rkey = rkey)
            if (repoRecords.containsKey(key)) {
                return failure(400u, "DuplicateRecord", "record already exists")
            }
            val record = body["record"]?.jsonObject
                ?: return failure(400u, "InvalidRequest", "record is required")
            val stored = storeRecord(record)
            repoRecords[key] = stored
            return ok(
                buildJsonObject {
                    put("uri", "at://${key.repo}/${key.collection}/${key.rkey}")
                    put("cid", stored.cidString)
                }
            )
        }

        private fun putRepoRecord(callerAccount: String, request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            val repo = body.str("repo")
            val collection = body.str("collection")
            val rkey = body.str("rkey")
            if (collection == MAILBOX_KEYS_COLLECTION && callerAccount != repo) {
                return failure(403u, "NotAuthorized", "repo mismatch")
            }
            val key = RepoRecordKey(repo = repo, collection = collection, rkey = rkey)
            if (body.containsKey("swapRecord")) {
                val expectedSwap = body["swapRecord"]?.jsonPrimitive?.contentOrNull
                val actualCid = repoRecords[key]?.cidString
                if (expectedSwap != actualCid) {
                    return failure(400u, "InvalidSwap", "swapRecord CID mismatch")
                }
            }
            val record = body["record"]?.jsonObject
                ?: return failure(400u, "InvalidRequest", "record is required")
            val stored = storeRecord(record)
            repoRecords[key] = stored
            return ok(
                buildJsonObject {
                    put("uri", "at://${key.repo}/${key.collection}/${key.rkey}")
                    put("cid", stored.cidString)
                }
            )
        }

        private fun getRepoRecord(query: Map<String, String>): PlatformHttpResponse {
            val key = RepoRecordKey(
                repo = query["repo"].orEmpty(),
                collection = query["collection"].orEmpty(),
                rkey = query["rkey"].orEmpty(),
            )
            val stored = repoRecords[key]
                ?: return failure(404u, "RecordNotFound", "fixture repo record not found")
            return ok(
                buildJsonObject {
                    put("uri", "at://${key.repo}/${key.collection}/${key.rkey}")
                    put("cid", stored.cidString)
                    put("value", stored.value)
                }
            )
        }

        private fun getMailboxKeysRecord(query: Map<String, String>): PlatformHttpResponse {
            val did = query["did"].orEmpty()
            val rkey = query["rkey"].orEmpty()
            val stored = repoRecords[RepoRecordKey(did, MAILBOX_KEYS_COLLECTION, rkey)]
                ?: return failure(404u, "RecordNotFound", "mailboxKeys not found")
            return ok(
                buildJsonObject {
                    put("uri", "at://$did/$MAILBOX_KEYS_COLLECTION/$rkey")
                    put("cid", stored.cidString)
                    put("value", stored.value)
                }
            )
        }

        private fun listRepoRecords(query: Map<String, String>): PlatformHttpResponse {
            val repo = query["repo"].orEmpty()
            val collection = query["collection"].orEmpty()
            val cursor = query["cursor"]
            val matching = repoRecords.entries
                .filter { (key, _) ->
                    key.repo == repo &&
                        key.collection == collection &&
                        (cursor == null || key.rkey > cursor)
                }
                .sortedBy { it.key.rkey }
            val records = buildJsonArray {
                matching.forEach { (key, stored) ->
                    add(
                        buildJsonObject {
                            put("uri", "at://${key.repo}/${key.collection}/${key.rkey}")
                            put("cid", stored.cidString)
                            put("value", stored.value)
                        }
                    )
                }
            }
            return ok(buildJsonObject { put("records", records) })
        }

        private fun deleteRepoRecord(callerAccount: String, request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            val key = RepoRecordKey(
                repo = body.str("repo"),
                collection = body.str("collection"),
                rkey = body.str("rkey"),
            )
            if (key.collection == MAILBOX_KEYS_COLLECTION && callerAccount != key.repo) {
                return failure(403u, "NotAuthorized", "repo mismatch")
            }
            if (body.containsKey("swapRecord")) {
                val expected = body["swapRecord"]?.jsonPrimitive?.contentOrNull
                if (expected != null && repoRecords[key]?.cidString != expected) {
                    return failure(400u, "InvalidSwap", "swapRecord CID mismatch")
                }
            }
            repoRecords.remove(key)
            return ok(buildJsonObject {})
        }

        /**
         * Build a signed ATProto CARv1 Merkle inclusion OR exclusion proof
         * (`com.atproto.sync.getRecord`) matching `catbird-mls/src/labyrinth/repo_proof.rs`.
         */
        private fun syncGetRecordCar(query: Map<String, String>): PlatformHttpResponse {
            val did = query["did"].orEmpty()
            val collection = query["collection"].orEmpty()
            val rkey = query["rkey"].orEmpty()
            val key = RepoRecordKey(did, collection, rkey)
            val stored = repoRecords[key]
                ?: return failure(404u, "RecordNotFound", "repo record not found for CAR proof")

            val pathBytes = "$collection/$rkey".toByteArray(Charsets.UTF_8)
            val mstBytes = ByteArrayOutputStream().apply {
                // {"e": [{"k": bytes, "p": 0, "t": null, "v": cidLink}], "l": null}
                writeCborHead(this, 5, 2)
                writeCborBytes(this, 3, "e".toByteArray(Charsets.UTF_8))
                writeCborHead(this, 4, 1)
                writeCborHead(this, 5, 4)
                writeCborBytes(this, 3, "k".toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 2, pathBytes)
                writeCborBytes(this, 3, "p".toByteArray(Charsets.UTF_8))
                writeCborInteger(this, 0)
                writeCborBytes(this, 3, "t".toByteArray(Charsets.UTF_8))
                write(0xf6)
                writeCborBytes(this, 3, "v".toByteArray(Charsets.UTF_8))
                writeCborCidLink(this, stored.cidBytes)
                writeCborBytes(this, 3, "l".toByteArray(Charsets.UTF_8))
                write(0xf6)
            }.toByteArray()
            val mstCidBytes = byteArrayOf(0x01, 0x71, 0x12, 0x20) +
                MessageDigest.getInstance("SHA-256").digest(mstBytes)

            val rev = tid(nextSeq())
            val unsignedCommit = ByteArrayOutputStream().apply {
                // Canonical key order by length then UTF-8: "did"(3), "rev"(3), "data"(4), "prev"(4), "version"(7)
                writeCborHead(this, 5, 5)
                writeCborBytes(this, 3, "did".toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, did.toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, "rev".toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, rev.toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, "data".toByteArray(Charsets.UTF_8))
                writeCborCidLink(this, mstCidBytes)
                writeCborBytes(this, 3, "prev".toByteArray(Charsets.UTF_8))
                write(0xf6)
                writeCborBytes(this, 3, "version".toByteArray(Charsets.UTF_8))
                writeCborInteger(this, 3)
            }.toByteArray()

            val sigBytes = signP256LowS(signingKeyFor(did), unsignedCommit)
            val signedCommit = ByteArrayOutputStream().apply {
                // Keys: "did"(3), "rev"(3), "sig"(3), "data"(4), "prev"(4), "version"(7)
                writeCborHead(this, 5, 6)
                writeCborBytes(this, 3, "did".toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, did.toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, "rev".toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, rev.toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 3, "sig".toByteArray(Charsets.UTF_8))
                writeCborBytes(this, 2, sigBytes)
                writeCborBytes(this, 3, "data".toByteArray(Charsets.UTF_8))
                writeCborCidLink(this, mstCidBytes)
                writeCborBytes(this, 3, "prev".toByteArray(Charsets.UTF_8))
                write(0xf6)
                writeCborBytes(this, 3, "version".toByteArray(Charsets.UTF_8))
                writeCborInteger(this, 3)
            }.toByteArray()
            val commitCidBytes = byteArrayOf(0x01, 0x71, 0x12, 0x20) +
                MessageDigest.getInstance("SHA-256").digest(signedCommit)

            val carHeader = ByteArrayOutputStream().apply {
                // Keys: "roots"(5), "version"(7)
                writeCborHead(this, 5, 2)
                writeCborBytes(this, 3, "roots".toByteArray(Charsets.UTF_8))
                writeCborHead(this, 4, 1)
                writeCborCidLink(this, commitCidBytes)
                writeCborBytes(this, 3, "version".toByteArray(Charsets.UTF_8))
                writeCborInteger(this, 1)
            }.toByteArray()

            val carBytes = ByteArrayOutputStream().apply {
                writeVarintFrame(this, carHeader)
                writeVarintFrame(this, commitCidBytes + signedCommit)
                writeVarintFrame(this, mstCidBytes + mstBytes)
                writeVarintFrame(this, stored.cidBytes + stored.dagCborBytes)
            }.toByteArray()

            return PlatformHttpResponse(
                status = 200u,
                headers = listOf(PlatformHttpHeader("content-type", "application/vnd.ipld.car")),
                body = carBytes,
            )
        }

        private fun enrollDevice(request: PlatformHttpRequest): PlatformHttpResponse {
            val envelope = request.jsonBody()
            val body = envelope["signedRequest"]?.jsonObject?.get("body")?.jsonObject ?: envelope
            val did = body.str("actorDid")
            val wireKey = body["signaturePublicKey"]
            val keyB64 = when (wireKey) {
                is JsonObject -> wireKey.str("\$bytes")
                is JsonPrimitive -> wireKey.contentOrNull.orEmpty()
                else -> ""
            }
            if (keyB64.isBlank()) {
                return failure(400u, "InvalidRequest", "signaturePublicKey is required")
            }
            val keyId = body.str("keyId")
            val keyDigest = MessageDigest.getInstance("SHA-256").digest(decodeBase64Flexible(keyB64))
            if (keyId != base64Url(keyDigest)) {
                return failure(400u, "InvalidRequest", "keyId does not match signaturePublicKey")
            }
            val deviceId = body.str("deviceId")
            val signedAt = body.str("signedAt")
            deviceToDid[deviceId] = did
            chatDeviceKeys.getOrPut(did) { mutableListOf() }.apply {
                removeAll { it.str("deviceId") == deviceId }
                add(
                    buildJsonObject {
                        put("deviceId", deviceId)
                        put("signingPublicKey", buildJsonObject { put("\$bytes", keyB64) })
                    }
                )
            }
            val deviceView = buildJsonObject {
                put("deviceId", deviceId)
                put("keyId", keyId)
                put("signaturePublicKey", buildJsonObject { put("\$bytes", keyB64) })
                put("authGeneration", 1)
                put("status", "active")
                put("createdAt", signedAt)
                put("updatedAt", signedAt)
                put("availablePackageCount", body["keyPackages"]?.jsonArray?.size ?: 0)
                put("reservedPackageCount", 0)
            }
            ownDeviceViews.getOrPut(did) { mutableListOf() }.apply {
                removeAll { it.str("deviceId") == deviceId }
                add(deviceView)
            }
            return ok(buildJsonObject { put("device", deviceView) })
        }

        private fun getOwnDevices(query: Map<String, String>): PlatformHttpResponse {
            val actorDeviceId = query["actorDeviceId"].orEmpty()
            val did = deviceToDid[actorDeviceId]
            val items = buildJsonArray {
                if (did != null) {
                    ownDeviceViews[did].orEmpty().forEach { add(it) }
                }
            }
            return ok(buildJsonObject { put("devices", items) })
        }

        private fun resolveDid(query: Map<String, String>, requestUrl: String): PlatformHttpResponse {
            val did = query["did"].orEmpty()
            if (!did.startsWith("did:")) {
                return failure(400u, "InvalidRequest", "did is required")
            }
            val signingPub = signingKeyFor(did).public as ECPublicKey
            val kemPub = kemKeyFor(did).public as ECPublicKey
            val pdsEndpoint = didToPdsEndpoint[did] ?: requestUrl.substringBefore("/xrpc/")
            val doc = buildJsonObject {
                put("id", did)
                put(
                    "verificationMethod",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("id", "$did#atproto")
                                put("type", "Multikey")
                                put("controller", did)
                                put("publicKeyMultibase", encodeP256Multibase(signingPub))
                            }
                        )
                        add(
                            buildJsonObject {
                                put("id", "$did#atproto_kem")
                                put("type", "Multikey")
                                put("controller", did)
                                put("publicKeyMultibase", encodeP256Multibase(kemPub))
                            }
                        )
                    }
                )
                put(
                    "service",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("id", "$did#atproto_pds")
                                put("type", "AtprotoPersonalDataServer")
                                put("serviceEndpoint", pdsEndpoint)
                            }
                        )
                    }
                )
            }
            return ok(
                buildJsonObject {
                    doc.forEach { (k, v) -> put(k, v) }
                    put("didDoc", doc)
                }
            )
        }

        private fun getDelegationToken(callerAccount: String, query: Map<String, String>): PlatformHttpResponse {
            val space = query["space"].orEmpty()
            if (space.isBlank()) {
                return failure(400u, "InvalidRequest", "space is required")
            }
            val authority = space.removePrefix("at://").substringBefore("/")
            val now = System.currentTimeMillis() / 1_000
            val token = mintSpaceJwt(
                typ = "atproto-space-delegation+jwt",
                signerDid = callerAccount,
                claims = buildJsonObject {
                    put("iss", callerAccount)
                    put("sub", space)
                    put("aud", "$authority#atproto_pds")
                    put("iat", now)
                    put("exp", now + 60)
                    put("jti", "delegation-${nextSeq()}")
                },
            )
            return ok(buildJsonObject { put("token", token) })
        }

        private fun spaceCredential(
            callerAccount: String,
            nsid: String,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val body = request.jsonBody()
            val space = body.str("space")
            val relayed = nsid.startsWith("blue.")
            val kid = when {
                relayed -> body.str("cnfKey")
                body.str("credentialKey").isNotBlank() -> body.str("credentialKey")
                else -> body.str("credentialKid")
            }
            if (space.isBlank() || kid.isBlank()) {
                return failure(400u, "InvalidRequest", "space and credentialKey are required")
            }
            val authority = space.removePrefix("at://").substringBefore("/")
            val now = System.currentTimeMillis() / 1_000
            val exp = now + 600
            val credential = mintSpaceJwt(
                typ = "atproto-space-credential+jwt",
                signerDid = authority,
                claims = buildJsonObject {
                    put("iss", authority)
                    put("sub", space)
                    put("iat", now)
                    put("exp", exp)
                    put("jti", "credential-${nextSeq()}")
                    put("cnf", buildJsonObject { put("kid", kid) })
                },
            )
            return ok(
                buildJsonObject {
                    put("credential", credential)
                    put("expiresAt", Instant.ofEpochSecond(exp).toString())
                }
            )
        }

        private fun applySpaceWrites(
            callerAccount: String,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val body = request.jsonBody()
            val space = body.str("space")
            val repo = body.str("repo")
            if (repo != callerAccount) {
                return failure(403u, "NotAuthorized", "Space writer mismatch")
            }
            val writes = body["writes"]?.jsonArray ?: JsonArray(emptyList())
            val working = LinkedHashMap(spaceRecords)
            val rev = tid(nextSeq())
            val results = mutableListOf<JsonObject>()
            val ops = mutableListOf<SpaceOperation>()

            for ((index, element) in writes.withIndex()) {
                val write = element.jsonObject
                val collection = write.str("collection")
                val rkey = write.str("rkey").ifBlank { tid(sequence + index + 1) }
                val key = SpaceRecordKey(space = space, repo = repo, collection = collection, rkey = rkey)
                val current = working[key]
                if (write.containsKey("swapRecord")) {
                    val expectedSwap = write["swapRecord"]?.jsonPrimitive?.contentOrNull
                    if (expectedSwap != current?.cidString) {
                        return failure(400u, "InvalidSwap", "Space swapRecord CID mismatch")
                    }
                }
                val action = write.str("\$type").substringAfterLast('#')
                val newCid: String? = when (action) {
                    "create" -> {
                        if (current != null) return failure(400u, "RecordAlreadyExists", "already exists")
                        val stored = storeRecord(
                            write["value"]?.jsonObject
                                ?: return failure(400u, "InvalidRequest", "write value missing")
                        )
                        working[key] = stored
                        stored.cidString
                    }
                    "update" -> {
                        if (current == null) return failure(400u, "RecordNotFound", "missing record")
                        val stored = storeRecord(
                            write["value"]?.jsonObject
                                ?: return failure(400u, "InvalidRequest", "write value missing")
                        )
                        working[key] = stored
                        stored.cidString
                    }
                    "delete" -> {
                        if (current == null) return failure(400u, "RecordNotFound", "missing record")
                        working.remove(key)
                        null
                    }
                    else -> return failure(400u, "InvalidRequest", "unsupported Space write action: $action")
                }
                results += buildJsonObject {
                    put("\$type", "com.atproto.space.applyWrites#${action}Result")
                    if (newCid != null) {
                        put("uri", recordUri(key))
                        put("cid", newCid)
                    }
                }
                ops += SpaceOperation(
                    collection = collection,
                    rkey = rkey,
                    rev = rev,
                    cid = newCid,
                    previousCid = current?.cidString,
                )
            }

            spaceRecords.clear()
            spaceRecords.putAll(working)
            val repoKey = space to repo
            spaceRevisions[repoKey] = rev
            spaceOperations.getOrPut(repoKey) { mutableListOf() }.addAll(ops)
            return ok(buildJsonObject { put("results", JsonArray(results)) })
        }

        private fun deleteSpaceRecord(
            callerAccount: String,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val body = request.jsonBody()
            val wrapped = PlatformHttpRequest(
                method = "POST",
                url = request.url,
                headers = request.headers,
                body = buildJsonObject {
                    put("space", body.str("space"))
                    put("repo", body.str("repo"))
                    put(
                        "writes",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("\$type", "com.atproto.space.applyWrites#delete")
                                    put("collection", body.str("collection"))
                                    put("rkey", body.str("rkey"))
                                }
                            )
                        },
                    )
                }.toString().encodeToByteArray(),
            )
            return applySpaceWrites(callerAccount, wrapped)
        }

        private fun deleteSpace(request: PlatformHttpRequest): PlatformHttpResponse {
            val space = request.jsonBody().str("space")
            val toRemove = spaceRecords.keys.filter { it.space == space }
            toRemove.forEach(spaceRecords::remove)
            return ok(buildJsonObject {})
        }

        private fun listSpaces(callerAccount: String): PlatformHttpResponse {
            val uris = spaceRecords.keys
                .filter { it.repo == callerAccount }
                .map { it.space }
                .distinct()
                .sorted()
            return ok(
                buildJsonObject {
                    put(
                        "spaces",
                        buildJsonArray {
                            uris.forEach { uri -> add(buildJsonObject { put("uri", uri) }) }
                        },
                    )
                }
            )
        }

        private fun getSpace(callerAccount: String, query: Map<String, String>): PlatformHttpResponse {
            val space = query["space"]
            if (space.isNullOrBlank()) {
                val repo = query["repo"]?.takeIf { it.isNotBlank() } ?: callerAccount
                return ok(
                    buildJsonObject {
                        put("uri", "at://$repo/space/blue.catbird.labyrinth.mailbox/self")
                        put("policy", buildJsonObject { put("\$type", "com.atproto.personalspace.policy") })
                    }
                )
            }
            val authority = space.removePrefix("at://").substringBefore("/")
            return ok(
                buildJsonObject {
                    put("uri", space)
                    put(
                        "policy",
                        buildJsonObject {
                            put("\$type", "blue.catbird.labyrinth.conversationPolicy")
                            put("authority", authority)
                        },
                    )
                }
            )
        }

        private fun sortedSpaceEntries(space: String, writer: String): List<Map.Entry<SpaceRecordKey, StoredRecord>> =
            spaceRecords.entries
                .filter { it.key.space == space && it.key.repo == writer }
                .sortedWith { a, b ->
                    compareCanonicalText(
                        "${a.key.collection}/${a.key.rkey}",
                        "${b.key.collection}/${b.key.rkey}",
                    )
                }

        private fun listSpaceRecords(query: Map<String, String>): PlatformHttpResponse {
            val space = query["space"].orEmpty()
            val repo = query["repo"].orEmpty()
            val collection = query["collection"]?.takeIf { it.isNotBlank() }
            val reverse = query["reverse"] == "true"
            val cursor = query["cursor"]
            var matching = sortedSpaceEntries(space, repo).filter { (key, _) ->
                val path = "${key.collection}/${key.rkey}"
                (collection == null || key.collection == collection) &&
                    (cursor == null || if (reverse) path < cursor else path > cursor)
            }
            if (reverse) matching = matching.reversed()
            val limit = query["limit"]?.toIntOrNull() ?: 50
            val more = matching.size > limit
            val page = matching.take(limit)
            val records = buildJsonArray {
                page.forEach { (key, stored) ->
                    add(
                        buildJsonObject {
                            put("collection", key.collection)
                            put("rkey", key.rkey)
                            put("uri", recordUri(key))
                            put("cid", stored.cidString)
                            if (query["excludeValues"] != "true") {
                                put("value", stored.value)
                            }
                        }
                    )
                }
            }
            return ok(
                buildJsonObject {
                    put("records", records)
                    if (more && page.isNotEmpty()) {
                        val last = page.last().key
                        put("cursor", "${last.collection}/${last.rkey}")
                    }
                }
            )
        }

        private fun getSpaceRecord(
            query: Map<String, String>,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val key = SpaceRecordKey(
                space = query["space"].orEmpty(),
                repo = query["repo"].orEmpty(),
                collection = query["collection"].orEmpty(),
                rkey = query["rkey"].orEmpty(),
            )
            val stored = spaceRecords[key]
                ?: return failure(404u, "RecordNotFound", "fixture Space record not found")
            val uri = recordUri(key)
            val macHeaders = buildRecordMacHeaders(
                writerDid = key.repo,
                acceptSignature = request.header("accept-signature"),
                uri = uri,
                cid = stored.cidString,
            )
            return ok(
                buildJsonObject {
                    put("uri", uri)
                    put("cid", stored.cidString)
                    put("value", stored.value)
                },
                macHeaders,
            )
        }

        private fun spaceCommitOrRepoRead(
            nsid: String,
            query: Map<String, String>,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val space = query["space"].orEmpty()
            val writer = query["repo"].orEmpty()
            val entries = sortedSpaceEntries(space, writer)
            val rev = spaceRevisions[space to writer] ?: tid(0)
            val commitData = computeRepoLtHashCommitment(entries)
            val commitJson = buildJsonObject {
                put("space", space)
                put("repo", writer)
                put("rev", rev)
                put("ver", 1)
                put("data", buildJsonObject { put("\$bytes", Base64.getEncoder().encodeToString(commitData)) })
            }
            val macHeaders = buildCommitMacHeaders(
                writerDid = writer,
                acceptSignature = request.header("accept-signature"),
                space = space,
                repo = writer,
                rev = rev,
                data = commitData,
            )
            if (nsid == "com.atproto.space.getLatestCommit") {
                return ok(buildJsonObject { put("commit", commitJson) }, macHeaders)
            }
            if (nsid == "com.atproto.space.getRepo") {
                val starBytes = buildStarArchive(space, writer, rev, commitData, entries)
                return PlatformHttpResponse(
                    status = 200u,
                    headers = listOf(PlatformHttpHeader("content-type", "application/vnd.dasl.star")) + macHeaders,
                    body = starBytes,
                )
            }
            var ops = spaceOperations[space to writer].orEmpty()
            val since = query["since"]
            if (since != null) {
                ops = ops.filter { it.rev > since }
            }
            val start = query["cursor"]?.toIntOrNull() ?: 0
            val limit = query["limit"]?.toIntOrNull() ?: 100
            val end = minOf(start + limit, ops.size)
            val excludeValues = query["excludeValues"] == "true"
            val selected = buildJsonArray {
                for (op in ops.subList(start, end)) {
                    add(
                        buildJsonObject {
                            put("collection", op.collection)
                            put("rkey", op.rkey)
                            put("rev", op.rev)
                            if (op.cid != null) put("cid", op.cid) else put("cid", JsonNull)
                            if (op.previousCid != null) put("prev", op.previousCid) else put("prev", JsonNull)
                            if (!excludeValues && op.cid != null) {
                                val current = spaceRecords[SpaceRecordKey(space, writer, op.collection, op.rkey)]
                                if (current != null && current.cidString == op.cid) {
                                    put("value", current.value)
                                }
                            }
                        }
                    )
                }
            }
            return if (end < ops.size) {
                ok(buildJsonObject { put("ops", selected); put("cursor", end.toString()) })
            } else {
                ok(buildJsonObject { put("ops", selected); put("commit", commitJson) }, macHeaders)
            }
        }

        private fun listSpaceWriters(
            query: Map<String, String>,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val space = query["space"].orEmpty()
            val authority = space.removePrefix("at://").substringBefore("/")
            val dids = spaceRecords.keys.filter { it.space == space }.map { it.repo }.distinct().sorted()
            val rows = dids.map { did ->
                val rev = spaceRevisions[space to did] ?: tid(0)
                val data = computeRepoLtHashCommitment(sortedSpaceEntries(space, did))
                Triple(did, rev, data)
            }
            val inventoryData = computeInventoryLtHashCommitment(rows)
            val rev = rows.maxOfOrNull { it.second } ?: tid(0)
            val macHeaders = buildCommitMacHeaders(
                writerDid = authority,
                acceptSignature = request.header("accept-signature"),
                space = space,
                repo = authority,
                rev = rev,
                data = inventoryData,
            )
            val body = buildJsonObject {
                put(
                    "repos",
                    buildJsonArray {
                        rows.forEach { (did, rowRev, data) ->
                            add(
                                buildJsonObject {
                                    put("\$type", "com.atproto.space.defs#repoWrite")
                                    put("repo", did)
                                    put("repoRev", rowRev)
                                    put("spaceRev", rowRev)
                                    put("data", buildJsonObject { put("\$bytes", Base64.getEncoder().encodeToString(data)) })
                                }
                            )
                        }
                    },
                )
                put("complete", true)
                put(
                    "commit",
                    buildJsonObject {
                        put("space", space)
                        put("repo", authority)
                        put("rev", rev)
                        put("ver", 1)
                        put("data", buildJsonObject { put("\$bytes", Base64.getEncoder().encodeToString(inventoryData)) })
                    },
                )
            }
            return ok(body, macHeaders)
        }

        private fun computeRepoLtHashCommitment(
            entries: List<Map.Entry<SpaceRecordKey, StoredRecord>>,
        ): ByteArray {
            val lanes = IntArray(1024)
            for ((key, stored) in entries) {
                val elem = Blake3SingleChunk.xof(
                    "${key.collection}/${key.rkey}/${stored.cidString}".toByteArray(Charsets.UTF_8),
                    2048,
                )
                addLtHashLanes(lanes, elem)
            }
            return finalizeLtHashCommitment(lanes)
        }

        private fun computeInventoryLtHashCommitment(
            rows: List<Triple<String, String, ByteArray>>,
        ): ByteArray {
            val lanes = IntArray(1024)
            for ((did, rev, data) in rows) {
                val input = ByteArrayOutputStream().apply {
                    write("atproto-space-writer-inventory-v1".toByteArray(Charsets.UTF_8))
                    for (field in listOf(did, rev, rev)) {
                        val utf8 = field.toByteArray(Charsets.UTF_8)
                        write((utf8.size ushr 8) and 0xff)
                        write(utf8.size and 0xff)
                        write(utf8)
                    }
                    write(data)
                }.toByteArray()
                addLtHashLanes(lanes, Blake3SingleChunk.xof(input, 2048))
            }
            return finalizeLtHashCommitment(lanes)
        }

        private fun addLtHashLanes(lanes: IntArray, elem2048: ByteArray) {
            for (i in 0 until 1024) {
                val rhs = (elem2048[i * 2].toInt() and 0xff) or
                    ((elem2048[i * 2 + 1].toInt() and 0xff) shl 8)
                lanes[i] = (lanes[i] + rhs) and 0xffff
            }
        }

        private fun finalizeLtHashCommitment(lanes: IntArray): ByteArray {
            val state = ByteArray(2048)
            for (i in 0 until 1024) {
                state[i * 2] = (lanes[i] and 0xff).toByte()
                state[i * 2 + 1] = ((lanes[i] ushr 8) and 0xff).toByte()
            }
            return MessageDigest.getInstance("SHA-256").digest(state)
        }

        private fun buildStarArchive(
            space: String,
            writer: String,
            rev: String,
            data: ByteArray,
            entries: List<Map.Entry<SpaceRecordKey, StoredRecord>>,
        ): ByteArray {
            val metadata = buildJsonObject {
                put("\$type", "atproto-space-repo")
                put("ver", 1)
                put("repo", writer)
                put("space", space)
                put("rev", rev)
                put("data", buildJsonObject { put("\$bytes", Base64.getEncoder().encodeToString(data)) })
            }
            return ByteArrayOutputStream().apply {
                write(byteArrayOf(0x2a, 0x6c, 0x01, 0x00))
                writeVarintFrame(this, dagCbor(metadata))
                for ((key, stored) in entries) {
                    write(0x01)
                    writeVarintFrame(this, "${key.collection}/${key.rkey}".toByteArray(Charsets.UTF_8))
                    writeVarintFrame(this, stored.dagCborBytes)
                }
                write(0x00)
            }.toByteArray()
        }

        private fun parseAcceptSignature(
            acceptSignature: String?,
            profile: String,
        ): Pair<String, String> {
            check(!acceptSignature.isNullOrBlank()) { "Accept-Signature header missing" }
            for (member in acceptSignature.split(',')) {
                val trimmed = member.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val label = trimmed.substring(0, eq).trim()
                val rest = trimmed.substring(eq + 1).trim()
                val closeParen = rest.indexOf(')')
                if (!rest.startsWith("(") || closeParen < 0) continue
                val inner = rest.substring(1, closeParen).trim()
                if (inner != "\"$profile\";sf") continue
                var keyShare: String? = null
                var tag: String? = null
                for (part in rest.substring(closeParen + 1).split(';')) {
                    val kv = part.split('=', limit = 2)
                    if (kv.size != 2) continue
                    val k = kv[0].trim()
                    val v = kv[1].trim().trim('"')
                    if (k == "keyid") keyShare = v
                    if (k == "tag") tag = v
                }
                if (tag == profile && !keyShare.isNullOrBlank()) {
                    return label to keyShare
                }
            }
            error("Accept-Signature profile '$profile' not found in: $acceptSignature")
        }

        private fun sfEscape(value: String): String =
            "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

        private fun buildRecordMacHeaders(
            writerDid: String,
            acceptSignature: String?,
            uri: String,
            cid: String,
        ): List<PlatformHttpHeader> {
            val profile = "atproto-space-record"
            val (label, keyShare) = parseAcceptSignature(acceptSignature, profile)
            val secret = decapsulate(writerDid, keyShare)
            val covered = "uri=${sfEscape(uri)}, cid=${sfEscape(cid)}"
            return buildRfc9421MacHeaders(profile, "Atproto-Space-Record", covered, secret, keyShare, label)
        }

        private fun buildCommitMacHeaders(
            writerDid: String,
            acceptSignature: String?,
            space: String,
            repo: String,
            rev: String,
            data: ByteArray,
        ): List<PlatformHttpHeader> {
            val profile = "atproto-space-commit"
            val (label, keyShare) = parseAcceptSignature(acceptSignature, profile)
            val secret = decapsulate(writerDid, keyShare)
            val covered = "ver=1, repo=${sfEscape(repo)}, space=${sfEscape(space)}, " +
                "rev=${sfEscape(rev)}, data=:${Base64.getEncoder().encodeToString(data)}:"
            return buildRfc9421MacHeaders(profile, "Atproto-Space-Commit", covered, secret, keyShare, label)
        }

        private fun buildRfc9421MacHeaders(
            profile: String,
            headerName: String,
            covered: String,
            secret: ByteArray,
            keyShare: String,
            label: String,
        ): List<PlatformHttpHeader> {
            val sigParams = "(${sfEscape(profile)};sf);keyid=${sfEscape(keyShare)};tag=${sfEscape(profile)}"
            val base = "\"$profile\";sf: $covered\n\"@signature-params\": $sigParams"
            val macB64 = Base64.getEncoder().encodeToString(hmac(secret, base.toByteArray(Charsets.UTF_8)))
            return listOf(
                PlatformHttpHeader(headerName, covered),
                PlatformHttpHeader("Signature-Input", "$label=$sigParams"),
                PlatformHttpHeader("Signature", "$label=:$macB64:"),
                PlatformHttpHeader("Vary", "accept-signature"),
            )
        }

        private fun publishEpochHead(
            callerAccount: String,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val envelope = request.jsonBody()
            val body = envelope["signedRequest"]?.jsonObject?.get("body")?.jsonObject ?: envelope
            val epoch = body["epoch"]?.jsonObject
                ?: return failure(400u, "InvalidRequest", "epoch is required")
            val did = epoch.str("did").ifBlank { callerAccount }
            val chain = epochHeads.getOrPut(did) { mutableListOf() }
            val seqNum = epoch["epochNumber"]?.jsonPrimitive?.longOrNull ?: -1L
            chain.removeAll { (it["epochNumber"]?.jsonPrimitive?.longOrNull ?: -2L) == seqNum }
            chain += epoch
            chain.sortBy { it["epochNumber"]?.jsonPrimitive?.longOrNull ?: 0L }
            return ok(buildJsonObject {})
        }

        private fun getEpochHead(query: Map<String, String>): PlatformHttpResponse {
            val did = query["did"].orEmpty()
            val chain = epochHeads[did].orEmpty()
            val requested = query["epochNumber"]?.toLongOrNull()
            val epoch = if (requested == null) {
                chain.lastOrNull()
            } else {
                chain.firstOrNull { (it["epochNumber"]?.jsonPrimitive?.longOrNull) == requested }
            } ?: return failure(404u, "EpochNotFound", "fixture epoch not found")
            return ok(
                buildJsonObject {
                    put("epoch", epoch)
                    put("chain", JsonArray(chain))
                }
            )
        }

        private fun getChatDeviceKeys(query: Map<String, String>): PlatformHttpResponse {
            val did = query["did"].orEmpty()
            val items = JsonArray(chatDeviceKeys[did].orEmpty())
            return ok(
                buildJsonObject {
                    put("items", items)
                    put("devices", items)
                }
            )
        }

        private fun recordUri(key: SpaceRecordKey): String =
            "${key.space}/${key.repo}/${key.collection}/${key.rkey}"

        private fun dagCbor(value: JsonElement): ByteArray {
            val output = ByteArrayOutputStream()
            writeDagCbor(output, value)
            return output.toByteArray()
        }

        private fun writeDagCbor(output: ByteArrayOutputStream, value: JsonElement) {
            when (value) {
                JsonNull -> output.write(0xf6)
                is JsonPrimitive -> {
                    if (value.isString) {
                        writeCborBytes(output, 3, value.content.toByteArray(Charsets.UTF_8))
                    } else {
                        val boolVal = value.booleanOrNull
                        val longVal = value.longOrNull ?: value.intOrNull?.toLong()
                        when {
                            boolVal != null -> output.write(if (boolVal) 0xf5 else 0xf4)
                            longVal != null -> writeCborInteger(output, longVal)
                            else -> writeCborBytes(output, 3, value.content.toByteArray(Charsets.UTF_8))
                        }
                    }
                }
                is JsonArray -> {
                    writeCborHead(output, 4, value.size.toLong())
                    value.forEach { writeDagCbor(output, it) }
                }
                is JsonObject -> {
                    if (value.size == 1 && value.containsKey("\$bytes")) {
                        writeCborBytes(output, 2, decodeBase64Flexible(value.str("\$bytes")))
                    } else if (value.size == 1 && value.containsKey("\$link")) {
                        val cidText = value.str("\$link")
                        require(cidText.startsWith("b")) { "Expected base32lower CIDv1 link: $cidText" }
                        writeCborCidLink(output, base32LowerDecode(cidText.substring(1)))
                    } else {
                        val keys = value.keys.sortedWith(::compareCanonicalText)
                        writeCborHead(output, 5, keys.size.toLong())
                        keys.forEach { k ->
                            writeCborBytes(output, 3, k.toByteArray(Charsets.UTF_8))
                            writeDagCbor(output, value.getValue(k))
                        }
                    }
                }
            }
        }

        private fun writeCborCidLink(output: ByteArrayOutputStream, cidBytes: ByteArray) {
            // CBOR Tag 42 (0xd8, 0x2a) + byte string (0x00 multibase identity prefix + cidBytes)
            output.write(0xd8)
            output.write(0x2a)
            writeCborBytes(output, 2, byteArrayOf(0x00) + cidBytes)
        }

        private fun writeVarintFrame(output: ByteArrayOutputStream, payload: ByteArray) {
            var length = payload.size
            do {
                var byte = length and 0x7f
                length = length ushr 7
                if (length != 0) byte = byte or 0x80
                output.write(byte)
            } while (length != 0)
            output.write(payload)
        }

        private fun compareCanonicalText(left: String, right: String): Int {
            val leftBytes = left.toByteArray(Charsets.UTF_8)
            val rightBytes = right.toByteArray(Charsets.UTF_8)
            if (leftBytes.size != rightBytes.size) return leftBytes.size.compareTo(rightBytes.size)
            for (index in leftBytes.indices) {
                val compared = (leftBytes[index].toInt() and 0xff)
                    .compareTo(rightBytes[index].toInt() and 0xff)
                if (compared != 0) return compared
            }
            return 0
        }

        private fun writeCborInteger(output: ByteArrayOutputStream, value: Long) {
            if (value >= 0) writeCborHead(output, 0, value)
            else writeCborHead(output, 1, -1L - value)
        }

        private fun writeCborBytes(output: ByteArrayOutputStream, major: Int, bytes: ByteArray) {
            writeCborHead(output, major, bytes.size.toLong())
            output.write(bytes)
        }

        private fun writeCborHead(output: ByteArrayOutputStream, major: Int, value: Long) {
            require(value >= 0)
            when {
                value < 24 -> output.write((major shl 5) or value.toInt())
                value <= 0xff -> {
                    output.write((major shl 5) or 24)
                    output.write(value.toInt())
                }
                value <= 0xffff -> {
                    output.write((major shl 5) or 25)
                    output.write((value ushr 8).toInt())
                    output.write(value.toInt())
                }
                value <= 0xffff_ffffL -> {
                    output.write((major shl 5) or 26)
                    for (shift in 24 downTo 0 step 8) output.write((value ushr shift).toInt())
                }
                else -> {
                    output.write((major shl 5) or 27)
                    for (shift in 56 downTo 0 step 8) output.write((value ushr shift).toInt())
                }
            }
        }

        private fun mintSpaceJwt(typ: String, signerDid: String, claims: JsonObject): String {
            val header = buildJsonObject {
                put("alg", "ES256")
                put("typ", typ)
                put("kid", "#atproto")
            }
            val signingInput = "${base64Url(header.toString().encodeToByteArray())}." +
                base64Url(claims.toString().encodeToByteArray())
            val sig = signP256LowS(signingKeyFor(signerDid), signingInput.encodeToByteArray())
            return "$signingInput.${base64Url(sig)}"
        }

        private fun signP256LowS(keyPair: KeyPair, message: ByteArray): ByteArray {
            val derSignature = Signature.getInstance("SHA256withECDSA").run {
                initSign(keyPair.private)
                update(message)
                sign()
            }
            return derEcdsaToLowSRaw(derSignature)
        }

        private fun derEcdsaToLowSRaw(der: ByteArray): ByteArray {
            var cursor = 0
            require(der[cursor++].toInt() and 0xff == 0x30)
            val seqLen = readDerLength(der, cursor)
            cursor = seqLen.second
            require(seqLen.first == der.size - cursor)
            require(der[cursor++].toInt() and 0xff == 0x02)
            val rLen = readDerLength(der, cursor)
            cursor = rLen.second
            val r = BigInteger(1, der.copyOfRange(cursor, cursor + rLen.first))
            cursor += rLen.first
            require(der[cursor++].toInt() and 0xff == 0x02)
            val sLen = readDerLength(der, cursor)
            cursor = sLen.second
            var s = BigInteger(1, der.copyOfRange(cursor, cursor + sLen.first))
            require(cursor + sLen.first == der.size)
            if (s > P256_HALF_ORDER) {
                s = P256_ORDER.subtract(s)
            }
            return fixedUnsigned(r, 32) + fixedUnsigned(s, 32)
        }

        private fun readDerLength(bytes: ByteArray, start: Int): Pair<Int, Int> {
            var cursor = start
            val first = bytes[cursor++].toInt() and 0xff
            if (first and 0x80 == 0) return first to cursor
            val count = first and 0x7f
            require(count in 1..2)
            var value = 0
            repeat(count) { value = (value shl 8) or (bytes[cursor++].toInt() and 0xff) }
            return value to cursor
        }

        private fun fixedUnsigned(bytes: ByteArray, size: Int): ByteArray {
            var first = 0
            while (first < bytes.lastIndex && bytes[first] == 0.toByte()) first++
            val significant = bytes.copyOfRange(first, bytes.size)
            require(significant.size <= size)
            return ByteArray(size - significant.size) + significant
        }

        private fun fixedUnsigned(value: BigInteger, size: Int): ByteArray =
            fixedUnsigned(value.toByteArray(), size)

        private fun compressedP256(key: ECPublicKey): ByteArray {
            val prefix: Byte = if (key.w.affineY.testBit(0)) 0x03 else 0x02
            return byteArrayOf(prefix) + fixedUnsigned(key.w.affineX, 32)
        }

        private fun encodeP256Multibase(key: ECPublicKey): String =
            "z${base58Encode(byteArrayOf(0x80.toByte(), 0x24.toByte()) + compressedP256(key))}"

        private fun decapsulate(writerDid: String, didKey: String): ByteArray {
            val encoded = didKey.removePrefix("did:key:z")
            require(encoded != didKey) { "expected P-256 did:key key_share" }
            val payload = base58Decode(encoded)
            require(
                payload.size == 35 &&
                    payload[0] == 0x80.toByte() &&
                    payload[1] == 0x24.toByte()
            )
            val compressed = payload.copyOfRange(2, payload.size)
            val kemKeyPair = kemKeyFor(writerDid)
            val receiver = kemKeyPair.public as ECPublicKey
            val ephemeral = decodeCompressedP256(compressed, receiver)
            val dh = KeyAgreement.getInstance("ECDH").run {
                init(kemKeyPair.private)
                doPhase(ephemeral, true)
                generateSecret()
            }
            val kemContext = uncompressed(ephemeral) + uncompressed(receiver)
            val kemSuiteId = "KEM".encodeToByteArray() + byteArrayOf(0x00, 0x10)
            val hpkeSuiteId = "HPKE".encodeToByteArray() +
                byteArrayOf(0x00, 0x10, 0x00, 0x01, 0xff.toByte(), 0xff.toByte())

            val eaePrk = labeledExtract(kemSuiteId, ByteArray(0), "eae_prk", fixedUnsigned(dh, 32))
            val kemSharedSecret = labeledExpand(kemSuiteId, eaePrk, "shared_secret", kemContext)

            val pskIdHash = labeledExtract(hpkeSuiteId, ByteArray(0), "psk_id_hash", ByteArray(0))
            val infoHash = labeledExtract(hpkeSuiteId, ByteArray(0), "info_hash", "atproto-mac".encodeToByteArray())
            val ksContext = byteArrayOf(0x00) + pskIdHash + infoHash

            val secretPrk = labeledExtract(hpkeSuiteId, kemSharedSecret, "secret", ByteArray(0))
            val exporterSecret = labeledExpand(hpkeSuiteId, secretPrk, "exp", ksContext)
            return labeledExpand(hpkeSuiteId, exporterSecret, "sec", ByteArray(0))
        }

        private fun labeledExtract(
            suiteId: ByteArray,
            salt: ByteArray,
            label: String,
            ikm: ByteArray,
        ): ByteArray {
            val labeledIkm = "HPKE-v1".encodeToByteArray() +
                suiteId +
                label.encodeToByteArray() +
                ikm
            val hmacKey = if (salt.isEmpty()) ByteArray(32) else salt
            return hmac(hmacKey, labeledIkm)
        }

        private fun labeledExpand(
            suiteId: ByteArray,
            prk: ByteArray,
            label: String,
            info: ByteArray,
        ): ByteArray {
            val labeledInfo = byteArrayOf(0x00, 0x20) +
                "HPKE-v1".encodeToByteArray() +
                suiteId +
                label.encodeToByteArray() +
                info +
                byteArrayOf(0x01)
            return hmac(prk, labeledInfo)
        }

        private fun decodeCompressedP256(
            encoded: ByteArray,
            parametersFrom: ECPublicKey,
        ): ECPublicKey {
            require(encoded.size == 33 && encoded[0] in byteArrayOf(0x02, 0x03))
            val prime = BigInteger(
                "FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF",
                16,
            )
            val coefficientB = BigInteger(
                "5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B",
                16,
            )
            val x = BigInteger(1, encoded.copyOfRange(1, encoded.size))
            val rhs = x.modPow(BigInteger.valueOf(3), prime)
                .subtract(x.multiply(BigInteger.valueOf(3)))
                .add(coefficientB)
                .mod(prime)
            var y = rhs.modPow(prime.add(BigInteger.ONE).shiftRight(2), prime)
            val odd = encoded[0] == 0x03.toByte()
            if (y.testBit(0) != odd) y = prime.subtract(y)
            require(y.modPow(BigInteger.valueOf(2), prime) == rhs)
            return KeyFactory.getInstance("EC").generatePublic(
                ECPublicKeySpec(ECPoint(x, y), parametersFrom.params)
            ) as ECPublicKey
        }

        private fun uncompressed(key: ECPublicKey): ByteArray =
            byteArrayOf(0x04) +
                fixedUnsigned(key.w.affineX, 32) +
                fixedUnsigned(key.w.affineY, 32)

        private fun hmac(key: ByteArray, value: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(key, "HmacSHA256"))
                doFinal(value)
            }

        private fun p256KeyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").run {
                initialize(ECGenParameterSpec("secp256r1"))
                generateKeyPair()
            }

        private fun decodeBase64Flexible(encoded: String): ByteArray {
            val clean = encoded.trim()
            return runCatching { Base64.getDecoder().decode(clean) }
                .recoverCatching { Base64.getUrlDecoder().decode(clean) }
                .getOrElse {
                    val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
                    Base64.getDecoder().decode(padded)
                }
        }

        private fun base64Url(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        private fun base32Lower(bytes: ByteArray): String {
            val out = StringBuilder((bytes.size * 8 + 4) / 5)
            var buffer = 0
            var bitsLeft = 0
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toInt() and 0xff)
                bitsLeft += 8
                while (bitsLeft >= 5) {
                    out.append(BASE32_LOWER[(buffer ushr (bitsLeft - 5)) and 0x1f])
                    bitsLeft -= 5
                }
            }
            if (bitsLeft > 0) {
                out.append(BASE32_LOWER[(buffer shl (5 - bitsLeft)) and 0x1f])
            }
            return out.toString()
        }

        private fun base32LowerDecode(encoded: String): ByteArray {
            val out = ByteArrayOutputStream()
            var buffer = 0
            var bitsLeft = 0
            for (ch in encoded) {
                val v = BASE32_LOWER.indexOf(ch)
                require(v >= 0) { "Invalid base32lower char '$ch'" }
                buffer = (buffer shl 5) or v
                bitsLeft += 5
                if (bitsLeft >= 8) {
                    out.write((buffer ushr (bitsLeft - 8)) and 0xff)
                    bitsLeft -= 8
                }
            }
            return out.toByteArray()
        }

        private fun base58Encode(bytes: ByteArray): String {
            var number = BigInteger(1, bytes)
            val radix = BigInteger.valueOf(58)
            val encoded = StringBuilder()
            while (number > BigInteger.ZERO) {
                val (quotient, remainder) = number.divideAndRemainder(radix)
                encoded.append(BASE58[remainder.toInt()])
                number = quotient
            }
            repeat(bytes.takeWhile { it == 0.toByte() }.size) { encoded.append('1') }
            return encoded.reverse().toString()
        }

        private fun base58Decode(value: String): ByteArray {
            var number = BigInteger.ZERO
            val radix = BigInteger.valueOf(58)
            value.forEach { ch ->
                val digit = BASE58.indexOf(ch)
                require(digit >= 0)
                number = number.multiply(radix).add(BigInteger.valueOf(digit.toLong()))
            }
            val raw = number.toByteArray()
            val unsigned = raw.dropWhile { it == 0.toByte() }.toByteArray()
            return ByteArray(value.takeWhile { it == '1' }.length) + unsigned
        }

        private fun parseQuery(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            return rawQuery.split('&').mapNotNull { part ->
                if (part.isBlank()) return@mapNotNull null
                val idx = part.indexOf('=')
                if (idx < 0) {
                    URLDecoder.decode(part, StandardCharsets.UTF_8) to ""
                } else {
                    URLDecoder.decode(part.substring(0, idx), StandardCharsets.UTF_8) to
                        URLDecoder.decode(part.substring(idx + 1), StandardCharsets.UTF_8)
                }
            }.toMap()
        }

        private fun JsonObject.str(key: String): String =
            this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

        private fun PlatformHttpRequest.jsonBody(): JsonObject {
            val text = body?.toString(Charsets.UTF_8).orEmpty().ifBlank { "{}" }
            return json.parseToJsonElement(text).jsonObject
        }

        private fun PlatformHttpRequest.header(name: String): String? =
            headers.firstOrNull { it.name.equals(name, ignoreCase = true) }?.value

        private fun ok(
            body: JsonObject,
            headers: List<PlatformHttpHeader> = emptyList(),
        ): PlatformHttpResponse = PlatformHttpResponse(
            status = 200u,
            headers = listOf(PlatformHttpHeader("content-type", "application/json")) + headers,
            body = body.toString().encodeToByteArray(),
        )

        private fun failure(status: UShort, error: String, message: String): PlatformHttpResponse =
            PlatformHttpResponse(
                status = status,
                headers = listOf(PlatformHttpHeader("content-type", "application/json")),
                body = buildJsonObject {
                    put("error", error)
                    put("message", message)
                }.toString().encodeToByteArray(),
            )

        override fun connectRealtimeStream(homeDsEndpoint: String, cursorSeq: Long?) = Unit

        override fun disconnectRealtimeStream() = Unit

        private companion object {
            const val MAILBOX_KEYS_COLLECTION = "blue.catbird.labyrinth.mailboxKeys"
            const val BASE58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
            const val BASE32_LOWER = "abcdefghijklmnopqrstuvwxyz234567"
            val P256_ORDER = BigInteger(
                "FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551",
                16,
            )
            val P256_HALF_ORDER: BigInteger = P256_ORDER.shiftRight(1)
        }
    }

    /**
     * Minimal spec-exact single-chunk (`<= 1024` bytes) BLAKE3 + arbitrary-length XOF
     * implementation for `LtHash` (`BLAKE3_XOF_2048`) in host-JVM tests.
     */
    private object Blake3SingleChunk {
        private val IV = intArrayOf(
            0x6a09e667u.toInt(),
            0xbb67ae85u.toInt(),
            0x3c6ef372u.toInt(),
            0xa54ff53au.toInt(),
            0x510e527fu.toInt(),
            0x9b05688cu.toInt(),
            0x1f83d9abu.toInt(),
            0x5be0cd19u.toInt(),
        )
        private val MSG_PERM = intArrayOf(2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8)
        private const val CHUNK_START = 1
        private const val CHUNK_END = 2
        private const val ROOT = 8

        fun xof(input: ByteArray, outLen: Int): ByteArray {
            require(input.size <= 1024) { "Blake3SingleChunk supports inputs <= 1024 bytes" }
            var cv = IV.copyOf()
            val numBlocks = maxOf(1, (input.size + 63) / 64)
            for (b in 0 until numBlocks - 1) {
                val words = blockWords(input, b * 64, 64)
                val flags = if (b == 0) CHUNK_START else 0
                cv = compress(cv, words, 0L, 64, flags).copyOfRange(0, 8)
            }
            val lastOffset = (numBlocks - 1) * 64
            val lastLen = if (input.isEmpty()) 0 else input.size - lastOffset
            val lastWords = blockWords(input, lastOffset, lastLen)
            val rootFlags = (if (numBlocks == 1) CHUNK_START else 0) or CHUNK_END or ROOT

            val out = ByteArray(outLen)
            val outBlocks = (outLen + 63) / 64
            for (counter in 0 until outBlocks) {
                val state16 = compress(cv, lastWords, counter.toLong(), lastLen, rootFlags)
                val bytes64 = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply {
                    state16.forEach(::putInt)
                }.array()
                val copyLen = minOf(64, outLen - counter * 64)
                System.arraycopy(bytes64, 0, out, counter * 64, copyLen)
            }
            return out
        }

        private fun blockWords(input: ByteArray, offset: Int, len: Int): IntArray {
            val padded = ByteArray(64)
            if (len > 0) System.arraycopy(input, offset, padded, 0, len)
            val buf = ByteBuffer.wrap(padded).order(ByteOrder.LITTLE_ENDIAN)
            return IntArray(16) { buf.int }
        }

        private fun compress(
            cv: IntArray,
            block: IntArray,
            counter: Long,
            blockLen: Int,
            flags: Int,
        ): IntArray {
            val state = intArrayOf(
                cv[0], cv[1], cv[2], cv[3],
                cv[4], cv[5], cv[6], cv[7],
                IV[0], IV[1], IV[2], IV[3],
                counter.toInt(),
                (counter ushr 32).toInt(),
                blockLen,
                flags,
            )
            var m = block.copyOf()
            repeat(7) { round ->
                g(state, 0, 4, 8, 12, m[0], m[1])
                g(state, 1, 5, 9, 13, m[2], m[3])
                g(state, 2, 6, 10, 14, m[4], m[5])
                g(state, 3, 7, 11, 15, m[6], m[7])
                g(state, 0, 5, 10, 15, m[8], m[9])
                g(state, 1, 6, 11, 12, m[10], m[11])
                g(state, 2, 7, 8, 13, m[12], m[13])
                g(state, 3, 4, 9, 14, m[14], m[15])
                if (round < 6) {
                    m = IntArray(16) { idx -> m[MSG_PERM[idx]] }
                }
            }
            for (i in 0 until 8) {
                state[i] = state[i] xor state[i + 8]
                state[i + 8] = state[i + 8] xor cv[i]
            }
            return state
        }

        private fun g(s: IntArray, a: Int, b: Int, c: Int, d: Int, mx: Int, my: Int) {
            s[a] = s[a] + s[b] + mx
            s[d] = Integer.rotateRight(s[d] xor s[a], 16)
            s[c] = s[c] + s[d]
            s[b] = Integer.rotateRight(s[b] xor s[c], 12)
            s[a] = s[a] + s[b] + my
            s[d] = Integer.rotateRight(s[d] xor s[a], 8)
            s[c] = s[c] + s[d]
            s[b] = Integer.rotateRight(s[b] xor s[c], 7)
        }
    }
}

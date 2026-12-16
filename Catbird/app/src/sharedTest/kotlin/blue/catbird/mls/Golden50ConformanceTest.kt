package blue.catbird.mls

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI
import java.security.MessageDigest
import javax.crypto.KeyGenerator

/**
 * `T7-GOLDEN-50` Android Kotlin + Native UniFFI/JNA Conformance Consumer (`C5`).
 *
 * Reads all 50 deterministic multi-platform golden transcripts from
 * `catbird-sim/fixtures/golden_50/`, verifies `MANIFEST.sha256` digests byte-for-byte,
 * enforces `FC-08` (`0` `external_commit` / `force_rejoin`), validates every actor DID,
 * device UUIDv4, conversation UUIDv4, message UUIDv4, and XRPC wire frame through both
 * Android Kotlin validators ([ConversationIdentity], [MlsSdkManager], [MLSMessagePayload])
 * and real UniFFI/JNA symbols ([accountDidHashHex], [chatV2ValidateIdentifier],
 * [chatV2BasicCredential], [CatbirdMlsClient]), and asserts category invariants across all
 * 10 Wave-2 protocol categories (`5` transcripts per category = `50` total).
 */
class Golden50ConformanceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
    }

    @Serializable
    enum class GoldenCategory {
        @SerialName("direct1_to1")
        DIRECT_1_TO_1,

        @SerialName("group_chat")
        GROUP_CHAT,

        @SerialName("multidevice1_to4_leaves")
        MULTIDEVICE_1_TO_4_LEAVES,

        @SerialName("epoch_ratchets")
        EPOCH_RATCHETS,

        @SerialName("federated_ds_relay_reset")
        FEDERATED_DS_RELAY_RESET,

        @SerialName("y7_pruning_space_backfill")
        Y7_PRUNING_SPACE_BACKFILL,

        @SerialName("d2_device_approval")
        D2_DEVICE_APPROVAL,

        @SerialName("d3_deletion")
        D3_DELETION,

        @SerialName("d4_pq_otc_reindex")
        D4_PQ_OTC_REINDEX,

        @SerialName("y8_read_state")
        Y8_READ_STATE,
    }

    @Serializable
    data class GoldenCanonicalStep(
        @SerialName("step_index") val stepIndex: Int,
        @SerialName("actor_label") val actorLabel: String,
        val operation: String,
    )

    @Serializable
    data class GoldenWireFrame(
        val seq: Long,
        @SerialName("device_id") val deviceId: String,
        val method: String,
        val url: String,
        val status: Int,
        @SerialName("request_body_blake3") val requestBodyBlake3: String,
        @SerialName("response_body_blake3") val responseBodyBlake3: String,
        val space: String? = null,
        val error: String? = null,
    )

    @Serializable
    data class GoldenMessageDigest(
        @SerialName("message_id") val messageId: String,
        val seq: Long,
        val epoch: Long,
        @SerialName("sender_did") val senderDid: String,
        val plaintext: String,
    )

    @Serializable
    data class GoldenConversationDigest(
        @SerialName("conversation_id") val conversationId: String,
        @SerialName("is_direct") val isDirect: Boolean,
        val epoch: Long,
        @SerialName("tree_hash_hex") val treeHashHex: String,
        val roster: List<String>,
        @SerialName("active_leaf_count") val activeLeafCount: Int,
        val messages: List<GoldenMessageDigest>,
        @SerialName("read_through_seq") val readThroughSeq: Long,
        @SerialName("pruned_application_rows") val prunedApplicationRows: Int,
    )

    @Serializable
    data class GoldenDeviceDigest(
        val label: String,
        val did: String,
        @SerialName("device_id") val deviceId: String,
        @SerialName("home_ds_did") val homeDsDid: String,
        @SerialName("handle_open") val handleOpen: Boolean,
        @SerialName("pending_approval") val pendingApproval: Boolean,
        @SerialName("conversation_epochs") val conversationEpochs: Map<String, Long>,
        @SerialName("read_watermarks") val readWatermarks: Map<String, Long>,
    )

    @Serializable
    data class GoldenTranscript(
        @SerialName("schema_version") val schemaVersion: String,
        val index: Int,
        val slug: String,
        val category: GoldenCategory,
        @SerialName("federated_two_ds") val federatedTwoDs: Boolean,
        val seed: Long,
        val description: String,
        @SerialName("canonical_steps") val canonicalSteps: List<GoldenCanonicalStep>,
        @SerialName("wire_frames") val wireFrames: List<GoldenWireFrame>,
        @SerialName("wire_digest_blake3") val wireDigestBlake3: String,
        val conversations: List<GoldenConversationDigest>,
        val devices: List<GoldenDeviceDigest>,
        @SerialName("post_state_blake3") val postStateBlake3: String,
    )

    private fun resolveGolden50Dir(): File {
        if (System.getProperty("java.vm.name") == "Dalvik") {
            val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            val assets = instrumentation.context.assets
            val embeddedFiles = assets.list("").orEmpty()
            if ("MANIFEST.sha256" in embeddedFiles) {
                val fixtures = tempFolder.newFolder("golden_50")
                val corpusFiles = embeddedFiles.filter { it.startsWith("transcript_") && it.endsWith(".json") }
                for (name in corpusFiles + "MANIFEST.sha256") {
                    assets.open(name).use { input ->
                        File(fixtures, name).outputStream().use { output -> input.copyTo(output) }
                    }
                }
                return fixtures
            }
            val fixtures = File(instrumentation.targetContext.filesDir, "golden_50")
            require(File(fixtures, "MANIFEST.sha256").isFile) {
                "Copy the producer corpus to the test app's private files/golden_50 directory"
            }
            return fixtures
        }
        System.getenv("CATBIRD_GOLDEN_50_DIR")?.takeIf { it.isNotBlank() }?.let { path ->
            val fixtures = File(path)
            require(File(fixtures, "MANIFEST.sha256").isFile) {
                "Missing manifest in CATBIRD_GOLDEN_50_DIR: $path"
            }
            return fixtures
        }
        val candidates = buildList {
            var cursor: File? = File(System.getProperty("user.dir")).absoluteFile
            while (cursor != null) {
                add(File(cursor, "catbird-sim/fixtures/golden_50"))
                cursor = cursor.parentFile
            }
        }
        return candidates.firstOrNull { File(it, "MANIFEST.sha256").isFile }
            ?: error("Could not locate catbird-sim/fixtures/golden_50/MANIFEST.sha256; set CATBIRD_GOLDEN_50_DIR")
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun isHex64(value: String): Boolean =
        value.length == 64 && value.all { ch -> ch in '0'..'9' || ch in 'a'..'f' }

    private val allowedClientNsidPrefixes = listOf(
        "blue.catbird.chat.",
        "blue.catbird.partridge.",
        "com.atproto.space.",
    )

    private val allowedExactRepoIdentityNsids = setOf(
        "com.atproto.repo.createRecord",
        "com.atproto.repo.putRecord",
        "com.atproto.repo.getRecord",
        "com.atproto.repo.listRecords",
        "com.atproto.repo.deleteRecord",
        "com.atproto.sync.getRecord",
        "com.atproto.sync.getLatestCommit",
        "com.atproto.sync.getBlocks",
        "com.atproto.sync.getRepo",
        "com.atproto.identity.resolveDid",
        "com.atproto.server.getServiceAuth",
    )

    // The archived producer used the old namespace. Only the exact frozen
    // manifest and its hash-checked files qualify for this historical check.
    private fun clientPrefixes(manifestSha256: String): List<String> =
        if (manifestSha256 == PRE_PARTRIDGE_MANIFEST_SHA256) {
            allowedClientNsidPrefixes + "blue.catbird.labyrinth."
        } else {
            allowedClientNsidPrefixes
        }

    @Test
    fun legacyNamespaceRequiresTheFrozenManifest() {
        val legacy = "blue.catbird.labyrinth.getEpochHead"
        assertTrue(clientPrefixes(PRE_PARTRIDGE_MANIFEST_SHA256).any { legacy.startsWith(it) })
        val current = clientPrefixes("0".repeat(64))
        assertFalse(current.any { legacy.startsWith(it) })
        assertTrue(current.any { "blue.catbird.partridge.getEpochHead".startsWith(it) })
    }

    @Test
    fun golden50ManifestAndProtocolCategoriesConformAcrossKotlinAndNative() {
        val goldenDir = resolveGolden50Dir()
        val manifestFile = File(goldenDir, "MANIFEST.sha256")
        val manifestBytes = manifestFile.readBytes()
        val clientPrefixes = clientPrefixes(sha256Hex(manifestBytes))
        val manifestLines = manifestBytes.toString(Charsets.UTF_8).lines()
            .map(String::trim)
            .filter(String::isNotEmpty)

        assertEquals(
            "MANIFEST.sha256 must list exactly 50 golden transcripts",
            EXPECTED_TRANSCRIPT_COUNT,
            manifestLines.size,
        )

        val transcripts = ArrayList<GoldenTranscript>(EXPECTED_TRANSCRIPT_COUNT)
        val countsByCategory = LinkedHashMap<GoldenCategory, Int>()
        val uniqueActorDids = LinkedHashSet<String>()
        var totalValidatedClientFrames = 0

        manifestLines.forEachIndexed { zeroIdx, line ->
            val expectedIndex = zeroIdx + 1
            val parts = line.split(Regex("\\s+"), limit = 2)
            assertEquals("Malformed MANIFEST.sha256 entry at #$expectedIndex: $line", 2, parts.size)
            val expectedSha = parts[0]
            val filename = parts[1].trim()
            assertTrue("Invalid SHA-256 digest in MANIFEST.sha256 for $filename", isHex64(expectedSha))
            assertTrue(
                "Unexpected transcript ordering filename: $filename",
                filename.startsWith("transcript_%02d_".format(expectedIndex)) && filename.endsWith(".json"),
            )

            val file = File(goldenDir, filename)
            assertTrue("Missing golden transcript file: $file", file.isFile)
            val rawBytes = file.readBytes()
            assertEquals("SHA-256 mismatch against MANIFEST.sha256 for $filename", expectedSha, sha256Hex(rawBytes))

            val transcript = json.decodeFromString<GoldenTranscript>(rawBytes.toString(Charsets.UTF_8))
            assertEquals(EXPECTED_SCHEMA_VERSION, transcript.schemaVersion)
            assertEquals(expectedIndex, transcript.index)
            assertTrue(transcript.slug.isNotBlank())
            assertTrue(transcript.description.isNotBlank())
            assertTrue(transcript.canonicalSteps.isNotEmpty())
            assertTrue(transcript.wireFrames.isNotEmpty())
            assertTrue(transcript.devices.isNotEmpty())
            assertTrue("wire_digest_blake3 must be 64-hex in $filename", isHex64(transcript.wireDigestBlake3))
            assertTrue("post_state_blake3 must be 64-hex in $filename", isHex64(transcript.postStateBlake3))

            countsByCategory[transcript.category] = (countsByCategory[transcript.category] ?: 0) + 1

            // FC-08: Zero automated external_commit / force_rejoin steps across all 50 transcripts.
            for (step in transcript.canonicalSteps) {
                val lowerOp = step.operation.lowercase()
                assertFalse(
                    "FC-08 violation in $filename step ${step.stepIndex}: ${step.operation}",
                    lowerOp.contains("external_commit") || lowerOp.contains("force_rejoin"),
                )
            }

            // Validate every device DID & UUIDv4 via both Kotlin helpers AND real native JNA FFI.
            val activeLeavesByDid = LinkedHashMap<String, Int>()
            for (device in transcript.devices) {
                chatV2ValidateIdentifier(ChatV2IdentifierKind.BARE_DID, device.did)
                chatV2ValidateIdentifier(ChatV2IdentifierKind.DEVICE_ID, device.deviceId)
                assertTrue(
                    "Device ID must satisfy ConversationIdentity.isCanonicalStableID in $filename",
                    ConversationIdentity.isCanonicalStableID(device.deviceId),
                )
                val nativeHash = accountDidHashHex(device.did)
                val kotlinHash = MlsSdkManager.accountDidHashHex(device.did)
                assertEquals("Kotlin vs native JNA accountDidHashHex mismatch for ${device.did}", nativeHash, kotlinHash)
                assertEquals(
                    "Whitespace-padded DID must hash identically across FFI for ${device.did}",
                    nativeHash,
                    accountDidHashHex("  ${device.did}  "),
                )
                assertTrue(
                    "Fragment-bearing DID must be rejected across FFI for ${device.did}",
                    runCatching { accountDidHashHex("  ${device.did}#atproto  ") }.isFailure,
                )
                val basicCred = chatV2BasicCredential(device.did, device.deviceId)
                assertTrue(basicCred.contains(device.did) && basicCred.contains(device.deviceId))

                uniqueActorDids += device.did
                if (device.handleOpen && !device.pendingApproval) {
                    activeLeavesByDid[device.did] = (activeLeavesByDid[device.did] ?: 0) + 1
                }
            }

            // Multi-device per-DID leaf cap: <= 4 active approved leaves per DID.
            for ((did, activeCount) in activeLeavesByDid) {
                assertTrue(
                    "Active approved leaf count ($activeCount) exceeded 4 for $did in $filename",
                    activeCount <= 4,
                )
            }

            // Conversation UUIDv4, tree-hash, roster DID, and message UUIDv4 invariants.
            for (convo in transcript.conversations) {
                assertTrue(
                    "Conversation ID must be canonical UUIDv4 in $filename: ${convo.conversationId}",
                    ConversationIdentity.isCanonicalStableID(convo.conversationId),
                )
                chatV2ValidateIdentifier(ChatV2IdentifierKind.CONVERSATION_ID, convo.conversationId)
                if (convo.activeLeafCount == 0) {
                    assertTrue(
                        "Closed/tombstoned conversation with 0 active leaves must clear tree_hash_hex in $filename",
                        convo.treeHashHex.isEmpty(),
                    )
                } else {
                    assertTrue(
                        "Active conversation tree_hash_hex must be 64-hex in $filename",
                        isHex64(convo.treeHashHex),
                    )
                }
                for (memberDid in convo.roster) {
                    chatV2ValidateIdentifier(ChatV2IdentifierKind.BARE_DID, memberDid)
                }
                for (msg in convo.messages) {
                    assertTrue(
                        "Message ID must be canonical UUIDv4 in $filename: ${msg.messageId}",
                        ConversationIdentity.isCanonicalStableID(msg.messageId),
                    )
                    chatV2ValidateIdentifier(ChatV2IdentifierKind.MESSAGE_ID, msg.messageId)
                    chatV2ValidateIdentifier(ChatV2IdentifierKind.BARE_DID, msg.senderDid)
                }
            }

            // Outbound HTTPS + XRPC NSID allowlist across all client wire frames.
            val clientLabels = transcript.devices.mapTo(HashSet()) { it.label }
            for (frame in transcript.wireFrames) {
                val uri = URI.create(frame.url)
                assertEquals("Every wire frame must use HTTPS in $filename: ${frame.url}", "https", uri.scheme)
                val host = uri.host.orEmpty().lowercase()
                assertTrue("Wire frame host must be non-loopback public domain in $filename: $host", host.contains('.'))
                assertFalse(host == "localhost" || host == "127.0.0.1" || host.endsWith(".local"))
                assertTrue(isHex64(frame.requestBodyBlake3))
                assertTrue(isHex64(frame.responseBodyBlake3))

                if (frame.deviceId !in clientLabels) continue
                val path = uri.path.orEmpty()
                if (!path.startsWith("/xrpc/")) continue
                val nsid = path.removePrefix("/xrpc/")
                if (nsid.startsWith("blue.catbird.mlsDS.")) continue

                val allowed = clientPrefixes.any { nsid.startsWith(it) } ||
                    nsid in allowedExactRepoIdentityNsids
                assertTrue(
                    "Disallowed client XRPC NSID '$nsid' (${frame.method}) in $filename",
                    allowed,
                )
                totalValidatedClientFrames += 1
            }

            if (expectedIndex == 5) {
                assertTrue(
                    "Transcript 05 must exercise com.atproto.space.uploadBlob",
                    transcript.wireFrames.any { it.url.contains("/xrpc/com.atproto.space.uploadBlob") && it.status == 200 },
                )
            }
            if (transcript.category == GoldenCategory.FEDERATED_DS_RELAY_RESET) {
                assertTrue("Expected two delivery services in ${transcript.slug}", transcript.federatedTwoDs)
                assertTrue(
                    "Federated transcript ${transcript.slug} must traverse the second delivery service",
                    transcript.wireFrames.any { URI.create(it.url).host == "ds-b.catbird.blue" },
                )
            }
            // The Android test process has a bounded heap. All frame checks finish before
            // the next transcript loads, so retain only the state used below.
            transcripts += transcript.copy(wireFrames = emptyList())
        }

        assertTrue(
            "Expected >1,000 validated client XRPC frames across 50 transcripts, got $totalValidatedClientFrames",
            totalValidatedClientFrames > 1_000,
        )
        assertEquals(GoldenCategory.entries.size, countsByCategory.size)
        for (category in GoldenCategory.entries) {
            assertEquals("Category $category must have 5 golden transcripts", 5, countsByCategory[category])
        }

        // Category-specific protocol assertions across all 10 categories:
        // 1. Direct 1:1 + Space attachment locator (#05) + Kotlin MLSMessagePayload & MLSBlobCrypto round-trip.
        val t05 = transcripts[4]
        assertEquals("direct_1to1_attachment_space_locator", t05.slug)
        val attMsg = t05.conversations.first().messages.last()
        assertNotNull(attMsg)
        assertTrue(attMsg.plaintext.startsWith("dm05-att:bafkrei"))
        val kotlinPayload = MLSMessagePayload(version = 1, messageType = "text", text = attMsg.plaintext)
        val encodedPayload = Json.encodeToString(kotlinPayload)
        val parsedPayload = parseMlsPayload(encodedPayload)
        assertTrue(parsedPayload.message is ParsedMlsMessage.PlainText)
        assertEquals(attMsg.plaintext, (parsedPayload.message as ParsedMlsMessage.PlainText).text)
        val (cipherBlob, blobKey, blobIv) = MLSBlobCrypto.encrypt(attMsg.plaintext.encodeToByteArray())
        val decryptedBlob = MLSBlobCrypto.decrypt(cipherBlob, blobKey, blobIv, sha256Hex(cipherBlob))
        assertArrayEquals(attMsg.plaintext.encodeToByteArray(), decryptedBlob)

        // 2. Group chat (06..10): multi-member rosters + voluntary leave request/fulfill (#10).
        assertTrue(transcripts.subList(5, 10).all { !it.conversations.first().isDirect })
        assertTrue(transcripts[9].canonicalSteps.any { it.operation.contains("leave") })

        // 3. Multi-device 1..4 leaves (11..15): 4-leaf fanout in #14 and retire_current_device shrink in #15.
        assertTrue(transcripts[13].conversations.first().activeLeafCount >= 4)
        assertTrue(transcripts[14].canonicalSteps.any { it.operation == "retire_current_device" })

        // 4. Epoch ratchets (16..20): positive epoch advancement across open conversations.
        assertTrue(transcripts.subList(15, 20).all { it.conversations.first().epoch >= 1L })

        // 6. Y-7 pruning & Space backfill (26..30): pruned_application_rows > 0.
        assertTrue(
            "Y-7 transcripts must record pruned application rows",
            transcripts.subList(25, 30).flatMap { it.conversations }.any { it.prunedApplicationRows > 0 },
        )

        // 7. D-2 device approval / revocation / tampered CARv1 refusal (31..35).
        val d2Ops = transcripts.subList(30, 35).flatMap { it.canonicalSteps }.mapTo(HashSet()) { it.operation }
        assertTrue(d2Ops.contains("approve_device"))
        assertTrue(d2Ops.contains("revoke_device"))
        assertTrue(d2Ops.contains("approve_device_tampered_carv1_refused"))

        // 8. D-3 deletion (36..40): close_conversation, delete_account_data, retire_current_device.
        val d3Ops = transcripts.subList(35, 40).flatMap { it.canonicalSteps }.mapTo(HashSet()) { it.operation }
        assertTrue(d3Ops.contains("close_conversation"))
        assertTrue(d3Ops.contains("delete_account_data"))
        assertTrue(d3Ops.contains("retire_current_device"))

        // 9. D-4 PQ OTC / Passkey PRF / verify_and_reindex_history (41..45).
        val d4Ops = transcripts.subList(40, 45).flatMap { it.canonicalSteps }.mapTo(HashSet()) { it.operation }
        assertTrue(d4Ops.contains("complete_otc_pairing"))
        assertTrue(d4Ops.contains("verify_and_reindex_history"))
        assertTrue(d4Ops.contains("register_passkey_prf"))
        assertTrue(d4Ops.contains("restore_with_passkey_prf"))

        // 10. Y-8 readState watermarks (46..50): all open approved sibling devices converge per DID.
        for (y8 in transcripts.subList(45, 50)) {
            val siblingsByDid = y8.devices
                .filter { it.handleOpen && !it.pendingApproval }
                .groupBy { it.did }
            for ((did, siblings) in siblingsByDid) {
                if (siblings.size >= 2) {
                    val reference = siblings.first().readWatermarks
                    for (sibling in siblings.drop(1)) {
                        assertEquals(
                            "Y-8 sibling read_watermarks diverged for $did in ${y8.slug}",
                            reference,
                            sibling.readWatermarks,
                        )
                    }
                }
            }
        }

        // Live native CatbirdMlsClient SQLCipher smoke using transcript_01's canonical actor.
        val primaryDevice = transcripts[0].devices.first()
        val storageRoot = tempFolder.newFolder("golden50-host-jna-smoke")
        val wrappingKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(wrappingKey)
        val noopTransport = object : PlatformTransport {
            override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse =
                PlatformHttpResponse(status = 200u, headers = emptyList(), body = "{}".encodeToByteArray())
            override fun connectRealtimeStream(homeDsEndpoint: String, cursorSeq: Long?) = Unit
            override fun disconnectRealtimeStream() = Unit
        }
        val noopObserver = object : PlatformChangeObserver {
            override fun onChange(event: PlatformChangeEvent) = Unit
        }

        val client = CatbirdMlsClient.open(
            config = CatbirdMlsClientConfig(
                storageRoot = storageRoot.absolutePath,
                accountDid = primaryDevice.did,
                deviceId = primaryDevice.deviceId,
                homeDsDid = primaryDevice.homeDsDid,
                homeDsEndpoint = "https://chat.catbird.blue",
                pdsEndpoint = "https://pds.catbird.blue",
            ),
            keystore = keyStore,
            transport = noopTransport,
            observer = noopObserver,
        )
        try {
            val expectedHash = accountDidHashHex(primaryDevice.did)
            val dbFile = File(File(storageRoot, "catbird-mls"), "$expectedHash.db")
            assertTrue("Golden-50 native smoke must create encrypted SQLCipher DB", dbFile.isFile)
            assertTrue(client.listConversations(null, 50u).isEmpty())
            val bg = client.prepareForBackground()
            assertTrue(bg.handleClosed)
            client.resumeFromBackground()
            client.signOutAndWipe()
            assertFalse("Golden-50 native smoke signOutAndWipe must delete DB", dbFile.exists())
        } finally {
            runCatching { client.close() }
        }
        assertTrue(uniqueActorDids.size >= 3)
    }

    private companion object {
        const val PRE_PARTRIDGE_MANIFEST_SHA256 = "097f8c160a9061b936a8d4a2273235ead57360174f8dd1778a41d45e1cba7d72"
        const val EXPECTED_TRANSCRIPT_COUNT = 50
        const val EXPECTED_SCHEMA_VERSION = "catbird.golden-transcript.v1"
    }
}

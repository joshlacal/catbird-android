package blue.catbird.mls

import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cross-language Kotlin JVM verification of `labyrinth/vectors/partridge_v2_channel_eras.json`
 * (`Wave 3`, Task W3-1 / W3-3, Review Focus #4).
 *
 * Independently implements RFC 5869 HKDF-SHA256, SHA-256, RFC 8949 / IPLD canonical DAG-CBOR,
 * Ed25519 (RFC 8032 §5.1.5) public-key derivation, and AES-256-DNDK-GCM
 * (`draft-gueron-cfrg-dndkgcm-05`, `KC_Choice = 1`, `LN = 24`) purely on the JVM so
 * `:app:testDebugUnitTest` proves genuine Kotlin <-> Rust byte-for-byte parity without skipping.
 */
class PartridgeV2GoldenVectorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        MlsWave34UniFfiHelpers.resetTestOverrides()
    }

    @Test
    fun `MLSClient and MlsSdkManager expose verifyPartridgeV2GoldenVectors bridge returning verified report`() {
        val rawJson = loadAuthoritativeVectorJson()
        MlsWave34UniFfiHelpers.verifyPartridgeV2GoldenVectorsOverride = { inputJson ->
            val summary = PartridgeV2IndependentVerifier.verifyAll(inputJson)
            PartridgeV2GoldenVectorReport(
                schemaVersion = summary.schemaVersion.toUInt(),
                checksPassed = summary.checksPassed.toUInt(),
                era0SpaceUri = summary.era0SpaceUri,
                modeAMekIdHex = summary.modeAMekIdHex,
                modeBMekIdHex = summary.modeBMekIdHex,
                selectedWitnesses = summary.selectedWitnesses,
            )
        }
        val sdkManager =
            MlsSdkManager.forTesting(
                filesDir = tempFolder.newFolder("files"),
                databasesDir = tempFolder.newFolder("dbs"),
                keyStore = mockk(relaxed = true),
                transport =
                    AndroidPlatformTransport(
                        okHttpClient = OkHttpClient(),
                        authHeaderProvider = { null },
                        defaultHomeDsEndpoint = "https://chat.catbird.blue",
                    ),
                mlsOptInProvider = { true },
            )
        val client = MLSClient(sdkManager)

        val report = client.verifyPartridgeV2GoldenVectors(rawJson)
        assertEquals(1u, report.schemaVersion)
        assertTrue(report.checksPassed >= 20u)
        assertEquals("222c0b702618261be07281a4", report.modeAMekIdHex)
        assertEquals("88d4294f829dbff63288b9ea", report.modeBMekIdHex)
        assertEquals(
            listOf("did:plc:dave00000000000000000000", "did:plc:carol0000000000000000000"),
            report.selectedWitnesses,
        )
    }

    @Test
    fun `bundled golden vector resource matches sibling labyrinth fixture byte-for-byte when present`() {
        val resourceBytes = loadBundledFixtureBytes()
        assertTrue("Bundled partridge_v2_channel_eras.json must be non-empty", resourceBytes.isNotEmpty())
        val siblingFile = findSiblingLabyrinthVectorFile()
        if (siblingFile != null) {
            val siblingBytes = siblingFile.readBytes()
            assertArrayEquals(
                "Bundled app/src/test/resources/partridge_v2_channel_eras.json drifted from ${siblingFile.path}",
                siblingBytes,
                resourceBytes,
            )
        }
    }

    @Test
    fun `independent Kotlin crypto verifier matches every Partridge v2 golden vector`() {
        val rawJson = loadAuthoritativeVectorJson()
        val summary = PartridgeV2IndependentVerifier.verifyAll(rawJson)

        assertEquals(1, summary.schemaVersion)
        assertTrue("Expected at least 20 independent checks, got ${summary.checksPassed}", summary.checksPassed >= 20)
        assertEquals(
            "at:space/did:plc:alice0000000000000000000/blue.catbird.partridge.conversation/" +
                "11111111-2222-4333-8444-555555555555-3-0",
            summary.era0SpaceUri,
        )
        assertEquals("222c0b702618261be07281a4", summary.modeAMekIdHex)
        assertEquals("88d4294f829dbff63288b9ea", summary.modeBMekIdHex)
        assertEquals(
            listOf("did:plc:dave00000000000000000000", "did:plc:carol0000000000000000000"),
            summary.selectedWitnesses,
        )
    }

    @Test
    fun `independent Kotlin verifier fails closed when any golden vector field is tampered`() {
        val rawJson = loadAuthoritativeVectorJson()

        val tamperedReadSecret =
            rawJson.replace(
                "a7fdea8f6b9aa1db2fd8cbab4d683ffb2149ea784b05035ec538305a916de7ca",
                "b7fdea8f6b9aa1db2fd8cbab4d683ffb2149ea784b05035ec538305a916de7ca",
            )
        assertThrows(AssertionError::class.java) {
            PartridgeV2IndependentVerifier.verifyAll(tamperedReadSecret)
        }

        val tamperedPubkey =
            rawJson.replace(
                "2c9461febdf9c05daa1864f7f2db122102b0b765b2992ea4f6bef8ca425d2b5b",
                "3c9461febdf9c05daa1864f7f2db122102b0b765b2992ea4f6bef8ca425d2b5b",
            )
        assertThrows(AssertionError::class.java) {
            PartridgeV2IndependentVerifier.verifyAll(tamperedPubkey)
        }

        val tamperedEraLinkCt =
            rawJson.replace(
                "02000000000000000000000000000000000000000000000000163bf9",
                "02000000000000000000000000000000000000000000000000173bf9",
            )
        assertThrows(AssertionError::class.java) {
            PartridgeV2IndependentVerifier.verifyAll(tamperedEraLinkCt)
        }

        val tamperedFf03 =
            rawJson.replace(
                "a2617601646572617382",
                "a2617602646572617382",
            )
        assertThrows(AssertionError::class.java) {
            PartridgeV2IndependentVerifier.verifyAll(tamperedFf03)
        }
    }

    private fun loadBundledFixtureBytes(): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream("partridge_v2_channel_eras.json")
        assertNotNull("Missing test resource partridge_v2_channel_eras.json", stream)
        return stream!!.use { it.readBytes() }
    }

    private fun findSiblingLabyrinthVectorFile(): File? =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .map { File(it, "labyrinth/vectors/partridge_v2_channel_eras.json") }
            .firstOrNull { it.isFile }

    private fun loadAuthoritativeVectorJson(): String {
        val sibling = findSiblingLabyrinthVectorFile()
        return if (sibling != null) {
            sibling.readText(Charsets.UTF_8)
        } else {
            loadBundledFixtureBytes().toString(Charsets.UTF_8)
        }
    }
}

internal data class IndependentGoldenVectorSummary(
    val schemaVersion: Int,
    val checksPassed: Int,
    val era0SpaceUri: String,
    val modeAMekIdHex: String,
    val modeBMekIdHex: String,
    val selectedWitnesses: List<String>,
)

/**
 * Pure-Kotlin independent verifier for `labyrinth/vectors/partridge_v2_channel_eras.json`.
 */
internal object PartridgeV2IndependentVerifier {
    private val json = Json { ignoreUnknownKeys = true }

    private const val LABEL_ERA_ROOT_EXPORTER = "blue.catbird.partridge.history-era-root.v2"
    private const val LABEL_CHANNEL_EPOCH_EXPORTER = "blue.catbird.partridge.channel-epoch.v2"
    private const val LABEL_ERA_READ_CAP_SALT = "blue.catbird.partridge.era-read-cap.v2"
    private val INFO_ERA_READ_SECRET = "blue.catbird.partridge.era-read.v2\u0000".toByteArray(Charsets.UTF_8)
    private val INFO_ERA_CHAIN_INIT = "blue.catbird.partridge.era-chain.v2\u0000".toByteArray(Charsets.UTF_8)
    private val DOMAIN_ERA_CHAIN_STEP = "blue.catbird.partridge.era-chain-step.v2\u0000".toByteArray(Charsets.UTF_8)
    private val INFO_ERA_MSG_KEY = "blue.catbird.partridge.era-msg.v2\u0000".toByteArray(Charsets.UTF_8)
    private val INFO_SENDER_BATCH_KEY = "blue.catbird.partridge.sender-batch.v2\u0000".toByteArray(Charsets.UTF_8)
    private val INFO_EPOCH_MEK_ID = "blue.catbird.partridge.epoch-mek-id.v2\u0000".toByteArray(Charsets.UTF_8)
    private val INFO_ERA_LINK_KEY = "blue.catbird.partridge.era-link.v2\u0000".toByteArray(Charsets.UTF_8)

    private data class EraFixtureData(
        val cid: String,
        val cidBytes16: ByteArray,
        val gen: Long,
        val senderDid: String,
        val era0Id: Long,
        val era0OpenEpoch: Long,
        val era1Id: Long,
        val era1OpenEpoch: Long,
        val era0Root: ByteArray,
        val era1Root: ByteArray,
        val era0ReadSecret: ByteArray,
        val derivedChain: List<ByteArray>,
    )

    fun verifyAll(rawJson: String): IndependentGoldenVectorSummary {
        val doc = json.parseToJsonElement(rawJson).jsonObject
        val schemaVersion = doc.requireLong("schemaVersion").toInt()
        checkMatch("schemaVersion", 1, schemaVersion)

        var checks = verifyFrozenLabels(doc.requireObj("labels"))
        val (eraChecks, eraData) = verifyEraContextsAndChain(doc)
        checks += eraChecks

        val (modeChecks, modeAMekIdHex, modeBMekIdHex, modeBStep) = verifyModeAAndModeB(doc, eraData)
        checks += modeChecks

        checks += verifyEraLink(doc.requireObj("eraLink"), eraData.cidBytes16, eraData.gen, eraData.era0Root, eraData.era1Root)
        checks +=
            verifyExtensions(
                inputs = doc.requireObj("inputs"),
                ext = doc.requireObj("extensions"),
                gen = eraData.gen,
                era0Id = eraData.era0Id,
                era0OpenEpoch = eraData.era0OpenEpoch,
                era0Root = eraData.era0Root,
                era0ReadSecret = eraData.era0ReadSecret,
                chainKeyAtJoin = eraData.derivedChain[modeBStep],
                era1Id = eraData.era1Id,
                era1OpenEpoch = eraData.era1OpenEpoch,
                era1Root = eraData.era1Root,
            )

        val (shardChecks, era0SpaceUri) = verifyShardCapability(doc.requireObj("shardCapability"), eraData)
        checks += shardChecks

        val (witnessChecks, selectedWitnesses) = verifyWitnessSelection(doc.requireObj("witnessSelection"), eraData.cid)
        checks += witnessChecks

        return IndependentGoldenVectorSummary(
            schemaVersion = schemaVersion,
            checksPassed = checks,
            era0SpaceUri = era0SpaceUri,
            modeAMekIdHex = modeAMekIdHex,
            modeBMekIdHex = modeBMekIdHex,
            selectedWitnesses = selectedWitnesses,
        )
    }

    private fun verifyEraContextsAndChain(doc: JsonObject): Pair<Int, EraFixtureData> {
        val inputs = doc.requireObj("inputs")
        val cid = inputs.requireStr("conversationId")
        val cidBytes16 = hexDecode(cid.replace("-", ""))
        checkMatch("inputs.conversationIdBytes16Hex", inputs.requireStr("conversationIdBytes16Hex"), hexEncode(cidBytes16))

        val gen = inputs.requireLong("generation")
        val senderDid = inputs.requireStr("senderDid")
        val era0In = inputs.requireObj("era0")
        val era1In = inputs.requireObj("era1")
        val era0Id = era0In.requireLong("eraId")
        val era0OpenEpoch = era0In.requireLong("openingEpoch")
        val era1Id = era1In.requireLong("eraId")
        val era1OpenEpoch = era1In.requireLong("openingEpoch")

        val era0Obj = doc.requireObj("era0")
        val era1Obj = doc.requireObj("era1")
        val era0Root = hexDecode(era0Obj.requireStr("eraRootHex"))
        val era1Root = hexDecode(era1Obj.requireStr("eraRootHex"))

        val era0Ctx =
            dagCborEncode(
                mapOf("conversationId" to cidBytes16, "generation" to gen, "eraId" to era0Id, "openingEpoch" to era0OpenEpoch),
            )
        checkMatch("era0.exporterContextCborHex", era0Obj.requireStr("exporterContextCborHex"), hexEncode(era0Ctx))
        val era1Ctx =
            dagCborEncode(
                mapOf("conversationId" to cidBytes16, "generation" to gen, "eraId" to era1Id, "openingEpoch" to era1OpenEpoch),
            )
        checkMatch("era1.exporterContextCborHex", era1Obj.requireStr("exporterContextCborHex"), hexEncode(era1Ctx))

        val era0ReadSecret = hkdfSha256(era0Root, ByteArray(0), INFO_ERA_READ_SECRET, 32)
        checkMatch("era0.eraReadSecretHex", era0Obj.requireStr("eraReadSecretHex"), hexEncode(era0ReadSecret))

        val expectedChain = era0Obj.getValue("chainKeysHex").jsonArray.map { it.jsonPrimitive.content }
        val derivedChain = mutableListOf(hkdfSha256(era0Root, ByteArray(0), INFO_ERA_CHAIN_INIT, 32))
        while (derivedChain.size < expectedChain.size) {
            derivedChain += sha256(DOMAIN_ERA_CHAIN_STEP + derivedChain.last())
        }
        expectedChain.forEachIndexed { idx, expectedHex ->
            checkMatch("era0.chainKeysHex[$idx]", expectedHex, hexEncode(derivedChain[idx]))
        }
        val checks = 4 + expectedChain.size
        return checks to
            EraFixtureData(
                cid = cid,
                cidBytes16 = cidBytes16,
                gen = gen,
                senderDid = senderDid,
                era0Id = era0Id,
                era0OpenEpoch = era0OpenEpoch,
                era1Id = era1Id,
                era1OpenEpoch = era1OpenEpoch,
                era0Root = era0Root,
                era1Root = era1Root,
                era0ReadSecret = era0ReadSecret,
                derivedChain = derivedChain,
            )
    }

    private data class ModeVerificationResult(
        val checks: Int,
        val modeAMekIdHex: String,
        val modeBMekIdHex: String,
        val modeBStep: Int,
    )

    private fun verifyModeAAndModeB(
        doc: JsonObject,
        era: EraFixtureData,
    ): ModeVerificationResult {
        val modeA = doc.requireObj("modeA")
        val modeAEpoch = modeA.requireLong("epoch")
        val modeACtx = dagCborEncode(mapOf("conversationId" to era.cidBytes16, "generation" to era.gen, "epoch" to modeAEpoch))
        checkMatch("modeA.exporterContextCborHex", modeA.requireStr("exporterContextCborHex"), hexEncode(modeACtx))
        val modeAKey = hexDecode(modeA.requireStr("epochArchiveKeyHex"))
        val modeABatchKey = hkdfSha256(modeAKey, ByteArray(0), INFO_SENDER_BATCH_KEY + era.senderDid.toByteArray(Charsets.UTF_8), 32)
        checkMatch("modeA.senderBatchKeyHex", modeA.requireStr("senderBatchKeyHex"), hexEncode(modeABatchKey))
        val modeAMekIdHex = hexEncode(hkdfSha256(modeAKey, ByteArray(0), INFO_EPOCH_MEK_ID + modeACtx, 12))
        checkMatch("modeA.mekIdHex", modeA.requireStr("mekIdHex"), modeAMekIdHex)

        val modeB = doc.requireObj("modeB")
        val modeBEpoch = modeB.requireLong("epoch")
        val modeBStep = modeB.requireLong("chainStep").toInt()
        val modeBKey = hkdfSha256(era.derivedChain[modeBStep], ByteArray(0), INFO_ERA_MSG_KEY, 32)
        checkMatch("modeB.epochArchiveKeyHex", modeB.requireStr("epochArchiveKeyHex"), hexEncode(modeBKey))
        val modeBBatchKey = hkdfSha256(modeBKey, ByteArray(0), INFO_SENDER_BATCH_KEY + era.senderDid.toByteArray(Charsets.UTF_8), 32)
        checkMatch("modeB.senderBatchKeyHex", modeB.requireStr("senderBatchKeyHex"), hexEncode(modeBBatchKey))
        val modeBCtx = dagCborEncode(mapOf("conversationId" to era.cidBytes16, "generation" to era.gen, "epoch" to modeBEpoch))
        val modeBMekIdHex = hexEncode(hkdfSha256(modeBKey, ByteArray(0), INFO_EPOCH_MEK_ID + modeBCtx, 12))
        checkMatch("modeB.mekIdHex", modeB.requireStr("mekIdHex"), modeBMekIdHex)

        return ModeVerificationResult(checks = 6, modeAMekIdHex = modeAMekIdHex, modeBMekIdHex = modeBMekIdHex, modeBStep = modeBStep)
    }

    private fun verifyShardCapability(
        shardCap: JsonObject,
        era: EraFixtureData,
    ): Pair<Int, String> {
        val era0SpaceUri = "at:space/${era.senderDid}/blue.catbird.partridge.conversation/${era.cid}-${era.gen}-${era.era0Id}"
        checkMatch("shardCapability.spaceUri", shardCap.requireStr("spaceUri"), era0SpaceUri)
        val capInfo = "era-read-cap|conv=${era.cid}|gen=${era.gen}|era=${era.era0Id}".toByteArray(Charsets.UTF_8)
        val capSeed = hkdfSha256(era.era0ReadSecret, LABEL_ERA_READ_CAP_SALT.toByteArray(Charsets.UTF_8), capInfo, 32)
        checkMatch("shardCapability.ed25519SeedHex", shardCap.requireStr("ed25519SeedHex"), hexEncode(capSeed))
        val capPubkey = ed25519PublicKeyFromSeed(capSeed)
        checkMatch("shardCapability.ed25519PubkeyHex", shardCap.requireStr("ed25519PubkeyHex"), hexEncode(capPubkey))
        return 3 to era0SpaceUri
    }

    private fun verifyFrozenLabels(labels: JsonObject): Int {
        val expected =
            mapOf(
                "eraRootExporter" to LABEL_ERA_ROOT_EXPORTER,
                "channelEpochExporter" to LABEL_CHANNEL_EPOCH_EXPORTER,
                "eraReadSecretInfo" to "blue.catbird.partridge.era-read.v2\\0",
                "eraChainInitInfo" to "blue.catbird.partridge.era-chain.v2\\0",
                "eraChainStepDomain" to "blue.catbird.partridge.era-chain-step.v2\\0",
                "eraMsgKeyInfo" to "blue.catbird.partridge.era-msg.v2\\0",
                "senderBatchKeyInfo" to "blue.catbird.partridge.sender-batch.v2\\0",
                "epochMekIdInfo" to "blue.catbird.partridge.epoch-mek-id.v2\\0",
                "eraLinkKeyInfo" to "blue.catbird.partridge.era-link.v2\\0",
                "eraReadCapSalt" to LABEL_ERA_READ_CAP_SALT,
            )
        expected.forEach { (key, value) ->
            checkMatch("labels.$key", labels.requireStr(key), value)
        }
        return expected.size
    }

    private fun verifyEraLink(
        eraLink: JsonObject,
        cidBytes16: ByteArray,
        gen: Long,
        era0Root: ByteArray,
        era1Root: ByteArray,
    ): Int {
        val linkEraId = eraLink.requireLong("eraId")
        val linkKey = hkdfSha256(era1Root, ByteArray(0), INFO_ERA_LINK_KEY, 32)
        checkMatch("eraLink.eraLinkKeyHex", eraLink.requireStr("eraLinkKeyHex"), hexEncode(linkKey))

        val aad = dagCborEncode(mapOf("conversationId" to cidBytes16, "generation" to gen, "eraId" to linkEraId))
        checkMatch("eraLink.aadCborHex", eraLink.requireStr("aadCborHex"), hexEncode(aad))

        val nonce = ByteArray(24)
        checkMatch("eraLink.deterministicNonceHex", eraLink.requireStr("deterministicNonceHex"), hexEncode(nonce))

        val plaintext =
            dagCborEncode(
                mapOf(
                    "prevGeneration" to eraLink.requireLong("prevGeneration"),
                    "prevEraId" to eraLink.requireLong("prevEraId"),
                    "prevOpeningEpoch" to eraLink.requireLong("prevOpeningEpoch"),
                    "prevEraRoot" to era0Root,
                ),
            )
        val sealed = byteArrayOf(0x02) + nonce + dndkGcmEncrypt(linkKey, nonce, aad, plaintext)
        checkMatch("eraLink.ciphertextHex", eraLink.requireStr("ciphertextHex"), hexEncode(sealed))

        val opened = dndkGcmDecrypt(linkKey, sealed.copyOfRange(1, 25), aad, sealed.copyOfRange(25, sealed.size))
        checkMatch("eraLink.decryptRoundtrip", hexEncode(plaintext), hexEncode(opened))
        return 5
    }

    private fun verifyExtensions(
        inputs: JsonObject,
        ext: JsonObject,
        gen: Long,
        era0Id: Long,
        era0OpenEpoch: Long,
        era0Root: ByteArray,
        era0ReadSecret: ByteArray,
        chainKeyAtJoin: ByteArray,
        era1Id: Long,
        era1OpenEpoch: Long,
        era1Root: ByteArray,
    ): Int {
        val ff01 = ext.requireObj("ff01SharedJoinEpoch2")
        checkMatch("extensions.ff01.eraId", era0Id, ff01.requireLong("eraId"))
        checkMatch("extensions.ff01.openingEpoch", era0OpenEpoch, ff01.requireLong("openingEpoch"))
        checkMatch(
            "extensions.ff01.eraReadSecret",
            ff01.requireObj("eraReadSecret").requireStr("\$bytes"),
            Base64.getEncoder().withoutPadding().encodeToString(era0ReadSecret),
        )
        checkMatch(
            "extensions.ff01.chainKeyAtJoinEpoch",
            ff01.requireObj("chainKeyAtJoinEpoch").requireStr("\$bytes"),
            Base64.getEncoder().withoutPadding().encodeToString(chainKeyAtJoin),
        )
        val ff03Cbor =
            dagCborEncode(
                mapOf(
                    "v" to 1L,
                    "eras" to
                        listOf(
                            mapOf(
                                "generation" to gen,
                                "eraId" to era1Id,
                                "openingEpoch" to era1OpenEpoch,
                                "eraRoot" to era1Root,
                                "lastActivityMs" to inputs.requireObj("era1").requireLong("lastActivityMs"),
                            ),
                            mapOf(
                                "generation" to gen,
                                "eraId" to era0Id,
                                "openingEpoch" to era0OpenEpoch,
                                "eraRoot" to era0Root,
                                "lastActivityMs" to inputs.requireObj("era0").requireLong("lastActivityMs"),
                            ),
                        ),
                ),
            )
        checkMatch("extensions.ff03CborHex", ext.requireStr("ff03CborHex"), hexEncode(ff03Cbor))
        return 5
    }

    private fun verifyWitnessSelection(
        ws: JsonObject,
        cid: String,
    ): Pair<Int, List<String>> {
        val seq = ws.requireLong("seq")
        val seqBe = ByteBuffer.allocate(8).putLong(seq).array()
        val messageSender = ws.requireStr("messageSenderDid")
        val lookback = ws.getValue("lookbackSenders").jsonArray.map { it.jsonPrimitive.content }

        val seen = HashSet<String>()
        val scored = mutableListOf<Pair<ByteArray, String>>()
        for (candidate in lookback) {
            if (candidate == messageSender || !seen.add(candidate)) continue
            val digest = sha256(cid.toByteArray(Charsets.UTF_8) + seqBe + candidate.toByteArray(Charsets.UTF_8))
            scored += digest to candidate
        }
        scored.sortWith { a, b ->
            val cmp = compareUnsignedBytes(a.first, b.first)
            if (cmp != 0) cmp else a.second.compareTo(b.second)
        }
        var checks = 0
        val scoreMap = scored.associate { (digest, did) -> did to hexEncode(digest) }
        for (row in ws.getValue("candidateScores").jsonArray) {
            val obj = row.jsonObject
            val did = obj.requireStr("did")
            checkMatch("witnessSelection.candidateScores[$did]", obj.requireStr("sha256Hex"), scoreMap[did])
            checks += 1
        }
        val selected = scored.take(2).map { it.second }
        val expected = ws.getValue("selectedWitnesses").jsonArray.map { it.jsonPrimitive.content }
        checkMatch("witnessSelection.selectedWitnesses", expected, selected)
        checks += 1
        return checks to selected
    }

    // -- RFC 5869 HKDF-SHA256 & SHA-256 --

    internal fun sha256(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(input)

    private fun hmacSha256(
        key: ByteArray,
        data: ByteArray,
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    internal fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int,
    ): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArrayOutputStream(length + 32)
        var prev = ByteArray(0)
        val blocks = (length + 31) / 32
        for (counter in 1..blocks) {
            prev = hmacSha256(prk, prev + info + byteArrayOf(counter.toByte()))
            out.write(prev)
        }
        return out.toByteArray().copyOfRange(0, length)
    }

    // -- RFC 8949 / IPLD Canonical DAG-CBOR --

    internal fun dagCborEncode(value: Any): ByteArray =
        when (value) {
            is Boolean -> byteArrayOf(if (value) 0xF5.toByte() else 0xF4.toByte())
            is Int -> cborUint(0, value.toLong())
            is Long -> cborUint(0, value)
            is ByteArray -> cborUint(2, value.size.toLong()) + value
            is String -> {
                val utf8 = value.toByteArray(Charsets.UTF_8)
                cborUint(3, utf8.size.toLong()) + utf8
            }
            is List<*> -> {
                val out = ByteArrayOutputStream()
                out.write(cborUint(4, value.size.toLong()))
                for (item in value) {
                    out.write(dagCborEncode(requireNotNull(item)))
                }
                out.toByteArray()
            }
            is Map<*, *> -> {
                val pairs =
                    value.entries
                        .map { (k, v) ->
                            val keyStr = k as String
                            dagCborEncode(keyStr) to dagCborEncode(requireNotNull(v))
                        }.sortedWith { a, b -> compareUnsignedBytes(a.first, b.first) }
                val out = ByteArrayOutputStream()
                out.write(cborUint(5, pairs.size.toLong()))
                for ((kBytes, vBytes) in pairs) {
                    out.write(kBytes)
                    out.write(vBytes)
                }
                out.toByteArray()
            }
            else -> throw IllegalArgumentException("Unsupported DAG-CBOR value: ${value::class.java}")
        }

    private fun cborUint(
        major: Int,
        value: Long,
    ): ByteArray {
        require(value >= 0) { "Negative integers unsupported in Partridge v2 vectors" }
        val prefix = major shl 5
        return when {
            value < 24 -> byteArrayOf((prefix or value.toInt()).toByte())
            value < 256 -> byteArrayOf((prefix or 24).toByte(), value.toByte())
            value < 65_536 ->
                byteArrayOf(
                    (prefix or 25).toByte(),
                    (value shr 8).toByte(),
                    value.toByte(),
                )
            value < (1L shl 32) ->
                ByteBuffer
                    .allocate(5)
                    .put((prefix or 26).toByte())
                    .putInt(value.toInt())
                    .array()
            else ->
                ByteBuffer
                    .allocate(9)
                    .put((prefix or 27).toByte())
                    .putLong(value)
                    .array()
        }
    }

    // -- AES-256-DNDK-GCM (draft-gueron-cfrg-dndkgcm-05, KC_Choice = 1, LN = 24) --

    private data class DndkDerived(
        val gcmIv: ByteArray,
        val derivedKey: ByteArray,
        val keyCommit: ByteArray,
    )

    private fun dndkGcmDerive(
        key: ByteArray,
        nonce: ByteArray,
    ): DndkDerived {
        require(key.size == 32 && nonce.size == 24)
        val padded = ByteArray(27)
        nonce.copyInto(padded, 0, 0, 24)
        val gcmIv = padded.copyOfRange(15, 27)
        val config = 128 + 8 * (nonce.size - 12) // 0xE0 for KC_Choice=1, LN=24

        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        ecb.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        val blocks =
            Array(5) { i ->
                val blk = ByteArray(16)
                padded.copyInto(blk, 0, 0, 15)
                blk[15] = (config + i).toByte()
                ecb.doFinal(blk)
            }
        val derivedKey = ByteArray(32)
        val keyCommit = ByteArray(32)
        for (j in 0 until 16) {
            derivedKey[j] = (blocks[1][j].toInt() xor blocks[0][j].toInt()).toByte()
            derivedKey[16 + j] = (blocks[2][j].toInt() xor blocks[0][j].toInt()).toByte()
            keyCommit[j] = (blocks[3][j].toInt() xor blocks[0][j].toInt()).toByte()
            keyCommit[16 + j] = (blocks[4][j].toInt() xor blocks[0][j].toInt()).toByte()
        }
        return DndkDerived(gcmIv = gcmIv, derivedKey = derivedKey, keyCommit = keyCommit)
    }

    internal fun dndkGcmEncrypt(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        val derived = dndkGcmDerive(key, nonce)
        val gcm = Cipher.getInstance("AES/GCM/NoPadding")
        gcm.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derived.derivedKey, "AES"), GCMParameterSpec(128, derived.gcmIv))
        gcm.updateAAD(aad)
        val ctAndTag = gcm.doFinal(plaintext)
        return ctAndTag + derived.keyCommit
    }

    internal fun dndkGcmDecrypt(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        blob: ByteArray,
    ): ByteArray {
        require(blob.size >= 48) { "DNDK-GCM blob too short" }
        val derived = dndkGcmDerive(key, nonce)
        val ctAndTag = blob.copyOfRange(0, blob.size - 32)
        val kc = blob.copyOfRange(blob.size - 32, blob.size)
        if (!MessageDigest.isEqual(kc, derived.keyCommit)) {
            throw AssertionError("DNDK-GCM key commitment mismatch")
        }
        val gcm = Cipher.getInstance("AES/GCM/NoPadding")
        gcm.init(Cipher.DECRYPT_MODE, SecretKeySpec(derived.derivedKey, "AES"), GCMParameterSpec(128, derived.gcmIv))
        gcm.updateAAD(aad)
        return gcm.doFinal(ctAndTag)
    }

    // -- RFC 8032 §5.1.5 Ed25519 Public Key from 32-byte Seed --

    private val ED25519_P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val ED25519_D =
        BigInteger
            .valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(ED25519_P))
            .mod(ED25519_P)
    private val ED25519_BX =
        BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202")
    private val ED25519_BY =
        BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(ED25519_P)).mod(ED25519_P)

    internal fun ed25519PublicKeyFromSeed(seed: ByteArray): ByteArray {
        require(seed.size == 32)
        val digest = MessageDigest.getInstance("SHA-512").digest(seed)
        val clamped = digest.copyOfRange(0, 32)
        clamped[0] = (clamped[0].toInt() and 248).toByte()
        clamped[31] = (clamped[31].toInt() and 127).toByte()
        clamped[31] = (clamped[31].toInt() or 64).toByte()
        val scalar = BigInteger(1, clamped.reversedArray())

        var acc = BigInteger.ZERO to BigInteger.ONE
        var base = ED25519_BX to ED25519_BY
        for (bit in 0 until scalar.bitLength()) {
            if (scalar.testBit(bit)) {
                acc = ed25519Add(acc, base)
            }
            base = ed25519Add(base, base)
        }
        val (x, y) = acc
        val yBe = y.toByteArray()
        val out = ByteArray(32)
        val copyLen = minOf(32, yBe.size)
        for (i in 0 until copyLen) {
            out[i] = yBe[yBe.size - 1 - i]
        }
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    private fun ed25519Add(
        p1: Pair<BigInteger, BigInteger>,
        p2: Pair<BigInteger, BigInteger>,
    ): Pair<BigInteger, BigInteger> {
        val (x1, y1) = p1
        val (x2, y2) = p2
        val x1y2 = x1.multiply(y2).mod(ED25519_P)
        val y1x2 = y1.multiply(x2).mod(ED25519_P)
        val x1x2 = x1.multiply(x2).mod(ED25519_P)
        val y1y2 = y1.multiply(y2).mod(ED25519_P)
        val dxxyy =
            ED25519_D
                .multiply(x1x2)
                .mod(ED25519_P)
                .multiply(y1y2)
                .mod(ED25519_P)
        val x3 =
            x1y2
                .add(y1x2)
                .mod(ED25519_P)
                .multiply(
                    BigInteger.ONE
                        .add(dxxyy)
                        .mod(ED25519_P)
                        .modInverse(ED25519_P),
                ).mod(ED25519_P)
        val y3 =
            y1y2
                .add(x1x2)
                .mod(ED25519_P)
                .multiply(
                    BigInteger.ONE
                        .subtract(dxxyy)
                        .mod(ED25519_P)
                        .modInverse(ED25519_P),
                ).mod(ED25519_P)
        return x3 to y3
    }

    // -- Utilities --

    private fun compareUnsignedBytes(
        a: ByteArray,
        b: ByteArray,
    ): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val av = a[i].toInt() and 0xFF
            val bv = b[i].toInt() and 0xFF
            if (av != bv) return av - bv
        }
        return a.size - b.size
    }

    private fun hexEncode(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun hexDecode(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun JsonObject.requireObj(key: String): JsonObject = getValue(key).jsonObject

    private fun JsonObject.requireStr(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.requireLong(key: String): Long = getValue(key).jsonPrimitive.long

    private fun checkMatch(
        field: String,
        expected: Any?,
        actual: Any?,
    ) {
        if (expected != actual) {
            throw AssertionError("Partridge v2 golden vector mismatch at $field: expected <$expected>, actual <$actual>")
        }
    }
}

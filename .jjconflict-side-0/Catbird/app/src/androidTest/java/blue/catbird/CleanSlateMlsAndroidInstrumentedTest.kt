package blue.catbird

import android.net.Uri
import android.util.Base64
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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.UUID
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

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

    /**
     * In-process PDS/DS/Space protocol harness. Every accepted XRPC route below returns the
     * concrete wire shape consumed by the live UUID path. Authenticated Space reads mint and
     * verify-shaped ES256 credentials, negotiate DHKEM(P-256), and bind values to DAG-CBOR CIDs
     * plus Atproto-Space-Mac. Unknown routes fail explicitly instead of silently returning `{}`.
     */
    private class ProtocolHarnessTransport(private val primaryDid: String) : PlatformTransport {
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

        private val lock = Any()
        private val spaceRecords = LinkedHashMap<SpaceRecordKey, JSONObject>()
        private val repoRecords = LinkedHashMap<RepoRecordKey, JSONObject>()
        private val epochHeads = LinkedHashMap<String, MutableList<JSONObject>>()
        private val chatDeviceKeys = LinkedHashMap<String, MutableList<JSONObject>>()
        private val exercised = LinkedHashSet<String>()
        private val signingKey = p256KeyPair()
        private val kemKey = p256KeyPair()

        override fun executeHttp(request: PlatformHttpRequest): PlatformHttpResponse =
            synchronized(lock) {
                val uri = Uri.parse(request.url)
                val nsid = uri.path.orEmpty().substringAfterLast("/")
                exercised += nsid
                when (nsid) {
                    "com.atproto.space.getSpace" ->
                        ok(
                            JSONObject()
                                .put(
                                    "uri",
                                    "at://$primaryDid/space/blue.catbird.labyrinth.mailbox/self",
                                )
                                .put(
                                    "policy",
                                    JSONObject().put(
                                        "\$type",
                                        "com.atproto.personalspace.policy",
                                    ),
                                ),
                        )

                    "com.atproto.repo.putRecord" -> putRepoRecord(request)
                    "com.atproto.repo.getRecord" -> getRepoRecord(uri)
                    "com.atproto.repo.listRecords" -> listRepoRecords(uri)

                    "blue.catbird.chat.enrollDevice" -> enrollDevice(request)
                    "blue.catbird.chat.publishDirectRequestKeys" ->
                        ok(JSONObject().put("published", true).put("revision", 1))
                    "blue.catbird.chat.replenishKeyPackages" ->
                        ok(JSONObject().put("availableCount", 4))

                    "com.atproto.identity.resolveDid" -> resolveDid(uri)
                    "com.atproto.space.getDelegationToken" ->
                        ok(JSONObject().put("token", "android-protocol-harness-delegation"))
                    "com.atproto.space.getSpaceCredential" -> spaceCredential(request)
                    "com.atproto.space.applyWrites" -> applySpaceWrites(request)
                    "com.atproto.space.putRecord",
                    "com.atproto.space.createRecord" -> putSpaceRecord(request)
                    "com.atproto.space.deleteRecord" -> deleteSpaceRecord(request)
                    "com.atproto.space.listRecords" -> listSpaceRecords(uri)
                    "com.atproto.space.getRecord" -> getSpaceRecord(uri, request)

                    "blue.catbird.labyrinth.publishEpochHead" -> publishEpochHead(request)
                    "blue.catbird.labyrinth.getEpochHead" -> getEpochHead(uri)
                    "blue.catbird.labyrinth.getChatDeviceKeys" -> getChatDeviceKeys(uri)

                    else -> failure(
                        501u,
                        "XRPCNotSupported",
                        "Android protocol harness has no route for $nsid",
                    )
                }
            }


        fun assertLiveProtocolExercised() {
            val required = setOf(
                "com.atproto.repo.putRecord",
                "blue.catbird.chat.enrollDevice",
                "blue.catbird.chat.publishDirectRequestKeys",
                "blue.catbird.chat.replenishKeyPackages",
                "com.atproto.identity.resolveDid",
                "com.atproto.space.getDelegationToken",
                "com.atproto.space.getSpaceCredential",
                "com.atproto.space.applyWrites",
                "com.atproto.space.listRecords",
                "com.atproto.space.getRecord",
                "blue.catbird.labyrinth.publishEpochHead",
                "blue.catbird.labyrinth.getEpochHead",
                "blue.catbird.labyrinth.getChatDeviceKeys",
            )
            val missing = required - exercised
            check(missing.isEmpty()) {
                "Live Android protocol path did not exercise: ${missing.sorted().joinToString()}"
            }
        }

        private fun putRepoRecord(request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            val key = RepoRecordKey(
                body.optString("repo"),
                body.optString("collection"),
                body.optString("rkey"),
            )
            val value = body.optJSONObject("record")
                ?: return failure(400u, "InvalidRequest", "record is required")
            repoRecords[key] = JSONObject(value.toString())
            return ok(
                JSONObject()
                    .put("uri", "at://${key.repo}/${key.collection}/${key.rkey}")
                    .put("cid", cid(value).second),
            )
        }

        private fun getRepoRecord(uri: Uri): PlatformHttpResponse {
            val key = RepoRecordKey(
                uri.getQueryParameter("repo").orEmpty(),
                uri.getQueryParameter("collection").orEmpty(),
                uri.getQueryParameter("rkey").orEmpty(),
            )
            val value = repoRecords[key]
                ?: return failure(404u, "RecordNotFound", "fixture repo record not found")
            return ok(
                JSONObject()
                    .put("uri", "at://${key.repo}/${key.collection}/${key.rkey}")
                    .put("cid", cid(value).second)
                    .put("value", value),
            )
        }

        private fun listRepoRecords(uri: Uri): PlatformHttpResponse {
            val repo = uri.getQueryParameter("repo").orEmpty()
            val collection = uri.getQueryParameter("collection").orEmpty()
            val records = JSONArray()
            repoRecords.forEach { (key, value) ->
                if (key.repo == repo && key.collection == collection) {
                    records.put(
                        JSONObject()
                            .put("uri", "at://${key.repo}/${key.collection}/${key.rkey}")
                            .put("cid", cid(value).second)
                            .put("value", value),
                    )
                }
            }
            return ok(JSONObject().put("records", records))
        }

        private fun enrollDevice(request: PlatformHttpRequest): PlatformHttpResponse {
            val envelope = request.jsonBody()
            val body = envelope.optJSONObject("signedRequest")?.optJSONObject("body") ?: envelope
            val did = body.optString("actorDid")
            val wireKey = body.opt("signaturePublicKey")
            val key = if (wireKey is JSONObject) {
                wireKey.optString("\$bytes")
            } else {
                wireKey as? String ?: ""
            }
            if (key.isBlank()) {
                return failure(400u, "InvalidRequest", "signaturePublicKey is required")
            }
            val keyId = body.optString("keyId")
            val keyDigest = MessageDigest.getInstance("SHA-256")
                .digest(Base64.decode(key, Base64.DEFAULT))
            if (keyId != base64Url(keyDigest)) {
                return failure(400u, "InvalidRequest", "keyId does not name signaturePublicKey")
            }
            chatDeviceKeys.getOrPut(did) { mutableListOf() }.apply {
                removeAll { it.optString("deviceId") == body.optString("deviceId") }
                add(
                    JSONObject()
                        .put("deviceId", body.optString("deviceId"))
                        .put(
                            "signingPublicKey",
                            JSONObject().put("\$bytes", key),
                        ),
                )
            }
            // `mls-ds` answers `{device: blue.catbird.chat.defs#deviceView}`: this device under
            // this key at generation 1, which catbird-mls binds before any PDS write.
            val signedAt = body.optString("signedAt")
            return ok(
                JSONObject().put(
                    "device",
                    JSONObject()
                        .put("deviceId", body.optString("deviceId"))
                        .put("keyId", keyId)
                        .put("signaturePublicKey", JSONObject().put("\$bytes", key))
                        .put("authGeneration", 1)
                        .put("status", "active")
                        .put("createdAt", signedAt)
                        .put("updatedAt", signedAt)
                        .put(
                            "availablePackageCount",
                            body.optJSONArray("keyPackages")?.length() ?: 0,
                        )
                        .put("reservedPackageCount", 0),
                ),
            )
        }

        private fun resolveDid(uri: Uri): PlatformHttpResponse {
            val did = uri.getQueryParameter("did").orEmpty()
            if (!did.startsWith("did:")) {
                return failure(400u, "InvalidRequest", "did is required")
            }
            val signing = jwk(signingKey.public as ECPublicKey)
            val kem = jwk(kemKey.public as ECPublicKey)
            return ok(
                JSONObject()
                    .put("id", did)
                    .put(
                        "verificationMethod",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("id", "$did#atproto")
                                    .put("type", "JsonWebKey2020")
                                    .put("controller", did)
                                    .put("publicKeyJwk", signing),
                            )
                            .put(
                                JSONObject()
                                    .put("id", "$did#atproto_kem")
                                    .put("type", "JsonWebKey2020")
                                    .put("controller", did)
                                    .put("publicKeyJwk", kem),
                            ),
                    )
                    .put(
                        "service",
                        JSONArray().put(
                            JSONObject()
                                .put("id", "$did#atproto_pds")
                                .put("type", "AtprotoPersonalDataServer")
                                .put("serviceEndpoint", "https://swan.catbird.blue"),
                        ),
                    ),
            )
        }

        private fun spaceCredential(request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            val space = body.optString("space")
            val kid = body.optString("credentialKid")
            if (space.isBlank() || kid.isBlank()) {
                return failure(400u, "InvalidRequest", "space and credentialKid are required")
            }
            val authority = space.removePrefix("at://").substringBefore("/")
            return ok(JSONObject().put("credential", credentialJwt(authority, space, kid)))
        }

        private fun applySpaceWrites(request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            val space = body.optString("space")
            val repo = body.optString("repo")
            val writes = body.optJSONArray("writes") ?: JSONArray()
            for (index in 0 until writes.length()) {
                val write = writes.getJSONObject(index)
                val key = SpaceRecordKey(
                    space,
                    repo,
                    write.optString("collection"),
                    write.optString("rkey"),
                )
                when {
                    write.optString("\$type").endsWith("#delete") -> spaceRecords.remove(key)
                    else -> write.optJSONObject("value")?.let {
                        spaceRecords[key] = JSONObject(it.toString())
                    }
                }
            }
            return ok(JSONObject().put("results", JSONArray()))
        }

        private fun putSpaceRecord(request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            val key = SpaceRecordKey(
                body.optString("space"),
                body.optString("repo"),
                body.optString("collection"),
                body.optString("rkey", "self"),
            )
            val value = body.optJSONObject("record") ?: body.optJSONObject("value")
                ?: return failure(400u, "InvalidRequest", "record is required")
            spaceRecords[key] = JSONObject(value.toString())
            return ok(
                JSONObject()
                    .put("uri", recordUri(key))
                    .put("cid", cid(value).second),
            )
        }

        private fun deleteSpaceRecord(request: PlatformHttpRequest): PlatformHttpResponse {
            val body = request.jsonBody()
            spaceRecords.remove(
                SpaceRecordKey(
                    body.optString("space"),
                    body.optString("repo"),
                    body.optString("collection"),
                    body.optString("rkey"),
                ),
            )
            return ok(JSONObject())
        }

        private fun listSpaceRecords(uri: Uri): PlatformHttpResponse {
            val space = uri.getQueryParameter("space").orEmpty()
            val repo = uri.getQueryParameter("repo").orEmpty()
            val collection = uri.getQueryParameter("collection").orEmpty()
            val records = JSONArray()
            spaceRecords.forEach { (key, value) ->
                if (key.space == space && key.repo == repo && key.collection == collection) {
                    val (_, cidString) = cid(value)
                    records.put(
                        JSONObject()
                            .put("space", key.space)
                            .put("repo", key.repo)
                            .put("collection", key.collection)
                            .put("rkey", key.rkey)
                            .put("uri", recordUri(key))
                            .put("cid", cidString)
                            .put("value", value),
                    )
                }
            }
            return ok(JSONObject().put("records", records))
        }

        private fun getSpaceRecord(
            uri: Uri,
            request: PlatformHttpRequest,
        ): PlatformHttpResponse {
            val key = SpaceRecordKey(
                uri.getQueryParameter("space").orEmpty(),
                uri.getQueryParameter("repo").orEmpty(),
                uri.getQueryParameter("collection").orEmpty(),
                uri.getQueryParameter("rkey").orEmpty(),
            )
            val value = spaceRecords[key]
                ?: return failure(404u, "RecordNotFound", "fixture Space record not found")
            val (cidBytes, cidString) = cid(value)
            val wantMac = request.header("atproto-space-want-mac")
                ?: return failure(400u, "InvalidRequest", "Atproto-Space-Want-Mac is required")
            val keyShare = Regex("key_share=\"([^\"]+)\"")
                .find(wantMac)?.groupValues?.get(1)
                ?: return failure(400u, "InvalidRequest", "key_share is required")
            val sharedSecret = decapsulate(keyShare)
            val mac = recordMac(sharedSecret, recordUri(key), cidBytes)
            return ok(
                JSONObject()
                    .put("uri", recordUri(key))
                    .put("cid", cidString)
                    .put("value", value),
                listOf(
                    PlatformHttpHeader(
                        name = "Atproto-Space-Mac",
                        value = "type=\"atproto-space-record\", ver=1, mac=:${
                            Base64.encodeToString(mac, Base64.NO_WRAP)
                        }:",
                    ),
                ),
            )
        }

        private fun publishEpochHead(request: PlatformHttpRequest): PlatformHttpResponse {
            val envelope = request.jsonBody()
            val body = envelope.optJSONObject("signedRequest")?.optJSONObject("body") ?: envelope
            val epoch = body.optJSONObject("epoch")
                ?: return failure(400u, "InvalidRequest", "epoch is required")
            val did = epoch.optString("did").ifBlank { primaryDid }
            val chain = epochHeads.getOrPut(did) { mutableListOf() }
            val sequence = epoch.optLong("epochNumber", -1)
            chain.removeAll { it.optLong("epochNumber", -2) == sequence }
            chain += JSONObject(epoch.toString())
            chain.sortBy { it.optLong("epochNumber") }
            return ok(JSONObject())
        }

        private fun getEpochHead(uri: Uri): PlatformHttpResponse {
            val did = uri.getQueryParameter("did").orEmpty()
            val chain = epochHeads[did].orEmpty()
            val requested = uri.getQueryParameter("epochNumber")?.toLongOrNull()
            val epoch = if (requested == null) {
                chain.lastOrNull()
            } else {
                chain.firstOrNull { it.optLong("epochNumber") == requested }
            } ?: return failure(404u, "EpochNotFound", "fixture epoch not found")
            val wireChain = JSONArray()
            chain.forEach { wireChain.put(it) }
            return ok(JSONObject().put("epoch", epoch).put("chain", wireChain))
        }

        private fun getChatDeviceKeys(uri: Uri): PlatformHttpResponse {
            val items = JSONArray()
            chatDeviceKeys[uri.getQueryParameter("did").orEmpty()].orEmpty().forEach {
                items.put(it)
            }
            return ok(JSONObject().put("items", items))
        }

        private fun recordUri(key: SpaceRecordKey) =
            "${key.space}/${key.repo}/${key.collection}/${key.rkey}"

        private fun cid(value: JSONObject): Pair<ByteArray, String> {
            val digest = MessageDigest.getInstance("SHA-256").digest(dagCbor(value))
            val bytes = byteArrayOf(0x01, 0x71, 0x12, 0x20) + digest
            return bytes to "z${base58Encode(bytes)}"
        }

        private fun dagCbor(value: Any?): ByteArray {
            val output = ByteArrayOutputStream()
            writeDagCbor(output, value)
            return output.toByteArray()
        }

        private fun writeDagCbor(output: ByteArrayOutputStream, value: Any?) {
            when (value) {
                null, JSONObject.NULL -> output.write(0xf6)
                is Boolean -> output.write(if (value) 0xf5 else 0xf4)
                is String -> writeCborBytes(output, 3, value.toByteArray(Charsets.UTF_8))
                is Int -> writeCborInteger(output, value.toLong())
                is Long -> writeCborInteger(output, value)
                is JSONArray -> {
                    writeCborHead(output, 4, value.length().toLong())
                    for (index in 0 until value.length()) {
                        writeDagCbor(output, value.get(index))
                    }
                }
                is JSONObject -> {
                    if (value.length() == 1 && value.has("\$bytes")) {
                        writeCborBytes(
                            output,
                            2,
                            Base64.decode(value.getString("\$bytes"), Base64.DEFAULT),
                        )
                    } else {
                        val keys = buildList {
                            val iterator = value.keys()
                            while (iterator.hasNext()) add(iterator.next())
                        }.sortedWith { left, right ->
                            compareCanonicalText(left, right)
                        }
                        writeCborHead(output, 5, keys.size.toLong())
                        keys.forEach {
                            writeDagCbor(output, it)
                            writeDagCbor(output, value.get(it))
                        }
                    }
                }
                else -> error("Unsupported DAG-CBOR fixture value: ${value::class.java.name}")
            }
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

        private fun credentialJwt(authority: String, space: String, kid: String): String {
            val now = System.currentTimeMillis() / 1_000
            val header = JSONObject()
                .put("alg", "ES256")
                .put("typ", "atproto-space-credential+jwt")
                .put("kid", "#atproto")
            val claims = JSONObject()
                .put("iss", authority)
                .put("sub", space)
                .put("iat", now)
                .put("exp", now + 600)
                .put("jti", "android-protocol-harness-${UUID.randomUUID()}")
                .put("cnf", JSONObject().put("kid", kid))
            val signingInput = "${base64Url(header.toString().encodeToByteArray())}." +
                base64Url(claims.toString().encodeToByteArray())
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(signingKey.private)
                update(signingInput.encodeToByteArray())
                sign()
            }
            return "$signingInput.${base64Url(derEcdsaToRaw(signature))}"
        }

        private fun derEcdsaToRaw(der: ByteArray): ByteArray {
            var cursor = 0
            require(der[cursor++].toInt() and 0xff == 0x30)
            val sequenceLength = readDerLength(der, cursor)
            cursor = sequenceLength.second
            require(sequenceLength.first == der.size - cursor)
            require(der[cursor++].toInt() and 0xff == 0x02)
            val rLength = readDerLength(der, cursor)
            cursor = rLength.second
            val r = der.copyOfRange(cursor, cursor + rLength.first)
            cursor += rLength.first
            require(der[cursor++].toInt() and 0xff == 0x02)
            val sLength = readDerLength(der, cursor)
            cursor = sLength.second
            val s = der.copyOfRange(cursor, cursor + sLength.first)
            require(cursor + sLength.first == der.size)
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

        private fun fixedUnsigned(value: BigInteger, size: Int) =
            fixedUnsigned(value.toByteArray(), size)

        private fun jwk(key: ECPublicKey) = JSONObject()
            .put("kty", "EC")
            .put("crv", "P-256")
            .put("x", base64Url(fixedUnsigned(key.w.affineX, 32)))
            .put("y", base64Url(fixedUnsigned(key.w.affineY, 32)))

        private fun decapsulate(didKey: String): ByteArray {
            val encoded = didKey.removePrefix("did:key:z")
            require(encoded != didKey) { "expected P-256 did:key key_share" }
            val payload = base58Decode(encoded)
            require(
                payload.size == 35 &&
                    payload[0] == 0x80.toByte() &&
                    payload[1] == 0x24.toByte(),
            )
            val compressed = payload.copyOfRange(2, payload.size)
            val receiver = kemKey.public as ECPublicKey
            val ephemeral = decodeCompressedP256(compressed, receiver)
            val dh = KeyAgreement.getInstance("ECDH").run {
                init(kemKey.private)
                doPhase(ephemeral, true)
                generateSecret()
            }
            val ephemeralUncompressed = uncompressed(ephemeral)
            val receiverUncompressed = uncompressed(receiver)
            val eaePrk = hmac(
                ByteArray(32),
                "HPKE-v1".encodeToByteArray() +
                    byteArrayOf(0x4b, 0x45, 0x4d, 0x00, 0x10) +
                    "eae_prk".encodeToByteArray() +
                    fixedUnsigned(dh, 32),
            )
            val info = byteArrayOf(0x00, 0x20) +
                "HPKE-v1".encodeToByteArray() +
                byteArrayOf(0x4b, 0x45, 0x4d, 0x00, 0x10) +
                "shared_secret".encodeToByteArray() +
                ephemeralUncompressed +
                receiverUncompressed
            return hmac(eaePrk, info + byteArrayOf(0x01))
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
                ECPublicKeySpec(ECPoint(x, y), parametersFrom.params),
            ) as ECPublicKey
        }

        private fun uncompressed(key: ECPublicKey) =
            byteArrayOf(0x04) +
                fixedUnsigned(key.w.affineX, 32) +
                fixedUnsigned(key.w.affineY, 32)

        private fun recordMac(secret: ByteArray, uri: String, cid: ByteArray): ByteArray {
            val uriBytes = uri.encodeToByteArray()
            require(uriBytes.size <= 0xffff)
            val framedUri = byteArrayOf(
                (uriBytes.size ushr 8).toByte(),
                uriBytes.size.toByte(),
            ) + uriBytes
            return hmac(
                secret,
                "atproto-space-record-v1".encodeToByteArray() + framedUri + cid,
            )
        }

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

        private fun base64Url(bytes: ByteArray) = Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )

        private fun base58Encode(bytes: ByteArray): String {
            var number = BigInteger(1, bytes)
            val radix = BigInteger.valueOf(58)
            val encoded = StringBuilder()
            while (number > BigInteger.ZERO) {
                val quotientAndRemainder = number.divideAndRemainder(radix)
                encoded.append(BASE58[quotientAndRemainder[1].toInt()])
                number = quotientAndRemainder[0]
            }
            repeat(bytes.takeWhile { it == 0.toByte() }.size) { encoded.append('1') }
            return encoded.reverse().toString()
        }

        private fun base58Decode(value: String): ByteArray {
            var number = BigInteger.ZERO
            val radix = BigInteger.valueOf(58)
            value.forEach {
                val digit = BASE58.indexOf(it)
                require(digit >= 0)
                number = number.multiply(radix).add(BigInteger.valueOf(digit.toLong()))
            }
            val unsigned = fixedUnsigned(number.toByteArray(), number.toByteArray().size)
                .dropWhile { it == 0.toByte() }
                .toByteArray()
            return ByteArray(value.takeWhile { it == '1' }.length) + unsigned
        }

        private fun PlatformHttpRequest.jsonBody(): JSONObject =
            JSONObject(body?.toString(Charsets.UTF_8).orEmpty().ifBlank { "{}" })

        private fun PlatformHttpRequest.header(name: String): String? =
            headers.singleOrNull { it.name.equals(name, ignoreCase = true) }?.value

        private fun ok(
            body: JSONObject,
            headers: List<PlatformHttpHeader> = emptyList(),
        ) = PlatformHttpResponse(
            status = 200u,
            headers = listOf(
                PlatformHttpHeader(name = "content-type", value = "application/json"),
            ) + headers,
            body = body.toString().encodeToByteArray(),
        )

        private fun failure(status: UShort, error: String, message: String) =
            PlatformHttpResponse(
                status = status,
                headers = listOf(
                    PlatformHttpHeader(name = "content-type", value = "application/json"),
                ),
                body = JSONObject()
                    .put("error", error)
                    .put("message", message)
                    .toString()
                    .encodeToByteArray(),
            )

        override fun connectRealtimeStream(homeDsEndpoint: String, cursorSeq: Long?) = Unit

        override fun disconnectRealtimeStream() = Unit

        private companion object {
            const val BASE58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        }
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
        val aliceDid = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
        val bobDid = "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb"
        val aliceHash = MlsSdkManager.accountDidHashHex(aliceDid).also(createdHashes::add)
        val bobHash = MlsSdkManager.accountDidHashHex(bobDid).also(createdHashes::add)
        val aliceDeviceId = "6f1c2a4e-8b3d-4c7a-9e21-5d0b8f3a7c14"
        val bobDeviceId = "a3e9d7b2-4f6c-4e18-b5a0-c2d1f8e6b937"

        val transport = ProtocolHarnessTransport(aliceDid)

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
                fileNames.any { it.contains(aliceDid) || it.contains(bobDid) },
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
            assertEquals(1uL, completion.newEpochSeq)
            transport.assertLiveProtocolExercised()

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
            assertEquals(1uL, aliceClient.labyrinthStatus().epochSeq)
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

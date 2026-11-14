package blue.catbird.mls

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Test-side sealer for the version 2 wake envelope. The app only ever opens
 * wakes; sealing lives here so the known-answer vector from
 * `docs/security/2026-11-09-sealed-push-wake-envelope.md` can be reproduced
 * against the gateway and so malformed envelopes can be built.
 */
internal object SealedWakeTestSupport {
    const val VECTOR_PUSH_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    const val VECTOR_HEADER =
        """{"wakeKind":"applicationMessage","conversationId":"3f0e6f0a-6f0b-4c5e-9d55-0a4e4f6c2b11","generation":0,"seq":7,"epoch":3,"fetchRequired":false}"""
    val VECTOR_CIPHERTEXT = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())
    val VECTOR_NONCE = ByteArray(12) { 0x11 }

    fun header(
        conversationId: String,
        seq: Long,
        fetchRequired: Boolean,
        generation: Long = 0,
        epoch: Long = 3,
        wakeKind: String = "applicationMessage",
    ): String =
        """{"wakeKind":"$wakeKind","conversationId":"$conversationId","generation":$generation,"seq":$seq,"epoch":$epoch,"fetchRequired":$fetchRequired}"""

    fun plaintext(header: String, ciphertext: ByteArray): ByteArray {
        val headerBytes = header.toByteArray(Charsets.UTF_8)
        val plain = ByteArray(SealedWakeEnvelope.PLAINTEXT_LEN)
        var at = 0
        plain[at++] = (headerBytes.size shr 8).toByte()
        plain[at++] = headerBytes.size.toByte()
        headerBytes.copyInto(plain, at)
        at += headerBytes.size
        plain[at++] = (ciphertext.size shr 8).toByte()
        plain[at++] = ciphertext.size.toByte()
        ciphertext.copyInto(plain, at)
        return plain
    }

    fun sealedString(
        pushKey: String,
        appId: String,
        plain: ByteArray,
        nonce: ByteArray = VECTOR_NONCE,
    ): String {
        val keys = SealedWakeEnvelope.deriveKeys(pushKey)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(SealedWakeEnvelope.aad(keys.kid, appId))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(nonce + cipher.doFinal(plain))
    }

    fun envelope(
        pushKey: String,
        header: String,
        ciphertext: ByteArray = ByteArray(0),
        appId: String = SealedWakeEnvelope.ANDROID_APP_ID,
        nonce: ByteArray = VECTOR_NONCE,
    ): JsonObject = envelopeOfPlaintext(pushKey, plaintext(header, ciphertext), appId, nonce)

    fun envelopeOfPlaintext(
        pushKey: String,
        plain: ByteArray,
        appId: String = SealedWakeEnvelope.ANDROID_APP_ID,
        nonce: ByteArray = VECTOR_NONCE,
    ): JsonObject = buildJsonObject {
        put("v", 2)
        put("kid", SealedWakeEnvelope.deriveKid(pushKey))
        put("sealed", sealedString(pushKey, appId, plain, nonce))
    }

    fun sha256Hex(text: String): String =
        SealedWakeEnvelope.hexLower(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.US_ASCII)))

    fun unhex(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

class SealedWakeEnvelopeTest {
    private val pushKey = SealedWakeTestSupport.VECTOR_PUSH_KEY
    private val keys = SealedWakeEnvelope.deriveKeys(pushKey)

    @Test
    fun `HKDF matches RFC 5869 test case 1`() {
        val prk = SealedWakeEnvelope.hkdfExtract(
            SealedWakeTestSupport.unhex("000102030405060708090a0b0c"),
            ByteArray(22) { 0x0b },
        )
        assertEquals(
            "077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5",
            SealedWakeEnvelope.hexLower(prk),
        )
        val okm = SealedWakeEnvelope.hkdfExpand(prk, SealedWakeTestSupport.unhex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            SealedWakeEnvelope.hexLower(okm),
        )
    }

    @Test
    fun `known answer vector matches the gateway for key, kid and sealed bytes`() {
        assertEquals("2cabdf528c8de4de63eb1450b059454b100d32b8d27bc6ec72c7913435c37bba", keys.keyHex())
        assertEquals("147038276a8a4cab", keys.kid)

        val sealed = SealedWakeTestSupport.sealedString(
            pushKey = pushKey,
            appId = "blue.catbird",
            plain = SealedWakeTestSupport.plaintext(
                SealedWakeTestSupport.VECTOR_HEADER,
                SealedWakeTestSupport.VECTOR_CIPHERTEXT,
            ),
        )
        assertEquals(3451, sealed.length)
        assertEquals("ERERERERERERERERbo1f3fz0vDFIWBf2fNbQdl6ql0646ibw", sealed.take(48))
        assertEquals(
            "9064f0f4ba65680f4e952537d3fefae8df1eb17814affa3446dbc988d9d96e3b",
            SealedWakeTestSupport.sha256Hex(sealed),
        )

        val envelope = buildJsonObject {
            put("v", 2)
            put("kid", keys.kid)
            put("sealed", sealed)
        }
        val opened = SealedWakeEnvelope.open(keys, envelope, appId = "blue.catbird")
        assertNotNull("the vector must open with the iOS appId it was sealed for", opened)
        assertEquals("applicationMessage", opened!!.wakeKind)
        assertEquals("3f0e6f0a-6f0b-4c5e-9d55-0a4e4f6c2b11", opened.conversationId)
        assertEquals(0L, opened.generation)
        assertEquals(7L, opened.seq)
        assertEquals(3L, opened.epoch)
        assertFalse(opened.fetchRequired)
        assertArrayEquals(SealedWakeTestSupport.VECTOR_CIPHERTEXT, opened.ciphertext)

        assertNull(
            "a wake sealed for blue.catbird must not open as blue.catbird.android",
            SealedWakeEnvelope.open(keys, envelope),
        )
    }

    @Test
    fun `opens a fetch-only wake and a wake at the inline limit with the Android appId`() {
        val fetchOnly = SealedWakeEnvelope.open(
            keys,
            SealedWakeTestSupport.envelope(pushKey, SealedWakeTestSupport.header("convo-a", 9, fetchRequired = true)),
        )
        assertNotNull(fetchOnly)
        assertTrue(fetchOnly!!.fetchRequired)
        assertNull(fetchOnly.ciphertext)
        assertEquals(9L, fetchOnly.seq)

        val big = ByteArray(SealedWakeEnvelope.MAX_INLINE_CIPHERTEXT) { (it % 251).toByte() }
        val inline = SealedWakeEnvelope.open(
            keys,
            SealedWakeTestSupport.envelope(pushKey, SealedWakeTestSupport.header("convo-a", 10, false), big),
        )
        assertNotNull(inline)
        assertArrayEquals(big, inline!!.ciphertext)
    }

    @Test
    fun `rejects a wrong key, a foreign kid, tampering and a wrong sealed length`() {
        val good = SealedWakeTestSupport.envelope(pushKey, SealedWakeTestSupport.header("convo-a", 1, true))
        assertNotNull(SealedWakeEnvelope.open(keys, good))

        val otherKeys = SealedWakeEnvelope.deriveKeys("some-other-push-key")
        assertNull("kid addressed to another key", SealedWakeEnvelope.open(otherKeys, good))

        val sealed = good["sealed"]!!.jsonPrimitive.content
        val forgedKid = buildJsonObject {
            put("v", 2)
            put("kid", otherKeys.kid)
            put("sealed", sealed)
        }
        assertNull("kid is bound by the AAD", SealedWakeEnvelope.open(otherKeys, forgedKid))

        val flipped = sealed.toCharArray().also { it[100] = if (it[100] == 'A') 'B' else 'A' }.concatToString()
        assertNull(SealedWakeEnvelope.open(keys, withSealed(flipped)))

        assertNull("truncated", SealedWakeEnvelope.open(keys, withSealed(sealed.dropLast(4))))
        assertNull("padded base64", SealedWakeEnvelope.open(keys, withSealed("$sealed=")))
        assertNull("not base64url", SealedWakeEnvelope.open(keys, withSealed("!!!")))

        val shortPlain = SealedWakeTestSupport.plaintext(SealedWakeTestSupport.header("convo-a", 1, true), ByteArray(0))
            .copyOf(SealedWakeEnvelope.PLAINTEXT_LEN - 1)
        assertNull(
            "authentic but not the fixed size",
            SealedWakeEnvelope.open(keys, SealedWakeTestSupport.envelopeOfPlaintext(pushKey, shortPlain)),
        )
    }

    @Test
    fun `rejects wrong version, extra envelope members and wrongly typed members`() {
        val good = SealedWakeTestSupport.envelope(pushKey, SealedWakeTestSupport.header("convo-a", 1, true))
        val sealed = good["sealed"]!!.jsonPrimitive.content

        assertNull(SealedWakeEnvelope.open(keys, buildJsonObject {
            put("v", 3)
            put("kid", keys.kid)
            put("sealed", sealed)
        }))
        assertNull(SealedWakeEnvelope.open(keys, buildJsonObject {
            put("v", "2")
            put("kid", keys.kid)
            put("sealed", sealed)
        }))
        assertNull(SealedWakeEnvelope.open(keys, buildJsonObject {
            put("v", 2)
            put("kid", keys.kid)
            put("sealed", sealed)
            put("conversationId", "leak")
        }))
        assertNull(SealedWakeEnvelope.open(keys, buildJsonObject {
            put("v", 2)
            put("kid", keys.kid)
        }))
        assertFalse(SealedWakeEnvelope.isVersion2(buildJsonObject { put("wakeKind", "applicationMessage") }))
        assertTrue(SealedWakeEnvelope.isVersion2(buildJsonObject { put("v", 2) }))
    }

    @Test
    fun `rejects non-zero padding, unknown or missing header members and fetchRequired mismatches`() {
        fun open(plain: ByteArray) =
            SealedWakeEnvelope.open(keys, SealedWakeTestSupport.envelopeOfPlaintext(pushKey, plain))

        val dirty = SealedWakeTestSupport.plaintext(SealedWakeTestSupport.header("convo-a", 1, true), ByteArray(0))
        dirty[dirty.size - 1] = 1
        assertNull("padding must be all zero", open(dirty))

        val extra =
            """{"wakeKind":"applicationMessage","conversationId":"c","generation":0,"seq":1,"epoch":3,"fetchRequired":true,"senderDid":"did:plc:x"}"""
        assertNull("unknown header member", open(SealedWakeTestSupport.plaintext(extra, ByteArray(0))))

        val missing = """{"wakeKind":"applicationMessage","conversationId":"c","generation":0,"seq":1,"fetchRequired":true}"""
        assertNull("missing header member", open(SealedWakeTestSupport.plaintext(missing, ByteArray(0))))

        val stringSeq =
            """{"wakeKind":"applicationMessage","conversationId":"c","generation":0,"seq":"1","epoch":3,"fetchRequired":true}"""
        assertNull("wrongly typed header member", open(SealedWakeTestSupport.plaintext(stringSeq, ByteArray(0))))

        assertNull(
            "fetchRequired=true with a ciphertext",
            open(SealedWakeTestSupport.plaintext(SealedWakeTestSupport.header("c", 1, true), byteArrayOf(1))),
        )
        assertNull(
            "fetchRequired=false without a ciphertext",
            open(SealedWakeTestSupport.plaintext(SealedWakeTestSupport.header("c", 1, false), ByteArray(0))),
        )

        val overrun = SealedWakeTestSupport.plaintext(SealedWakeTestSupport.header("c", 1, false), byteArrayOf(1))
        overrun[0] = 0x7f
        assertNull("header length overruns the envelope", open(overrun))

        val tooBig = ByteArray(SealedWakeEnvelope.MAX_INLINE_CIPHERTEXT + 1) { 1 }
        assertNull(
            "ciphertext over the inline limit",
            open(SealedWakeTestSupport.plaintext(SealedWakeTestSupport.header("c", 1, false), tooBig)),
        )
    }

    private fun withSealed(sealed: String): JsonObject = buildJsonObject {
        put("v", 2)
        put("kid", keys.kid)
        put("sealed", sealed)
    }
}

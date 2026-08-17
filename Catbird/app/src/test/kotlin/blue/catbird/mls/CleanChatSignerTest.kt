package blue.catbird.mls

import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CleanChatSignerTest {
    @Test
    fun `authority returns only public signature and verified binding`() {
        val publicKey = ByteArray(32) { it.toByte() }
        val keyId = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(publicKey),
        )
        val authority = buildCleanChatSigningAuthority(
            authenticatedDid = DID,
            userDid = DID,
            transcript = TRANSCRIPT,
            keyId = keyId,
            binding = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT, JKT),
            authGeneration = 9L,
            publicKey = publicKey,
            sign = { _, bytes -> assertEquals(TRANSCRIPT.toList(), bytes.toList()); ByteArray(64) { 7 } },
        )

        requireNotNull(authority)
        assertEquals(publicKey.toList(), authority.publicKey.toList())
        assertEquals(ByteArray(64) { 7 }.toList(), authority.signature.toList())
        assertEquals(DEVICE_ID, authority.deviceId)
        assertEquals(JKT, authority.dpopJkt)
        assertEquals(9L, authority.authGeneration)
    }

    @Test
    fun `missing or mismatched authority fails before signer invocation`() {
        var signCalls = 0
        val result = buildCleanChatSigningAuthority(
            authenticatedDid = DID,
            userDid = DID,
            transcript = TRANSCRIPT,
            keyId = "wrong-key-id",
            binding = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT, JKT),
            authGeneration = 9L,
            publicKey = ByteArray(32),
            sign = { _, _ -> signCalls += 1; ByteArray(64) },
        )
        assertNull(result)
        assertEquals(0, signCalls)
        assertNull(
            buildCleanChatSigningAuthority(
                authenticatedDid = DID,
                userDid = DID,
                transcript = TRANSCRIPT,
                keyId = "unused",
                binding = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT, null),
                authGeneration = 9L,
                publicKey = ByteArray(32),
                sign = { _, _ -> ByteArray(64) },
            ),
        )
    }

    private companion object {
        const val DID = "did:plc:abcdefghijklmnopqrstuvwx"
        const val DEVICE_ID = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        const val BOUND_AT = "2026-08-16T00:00:00Z"
        const val JKT = "thumb-abc"
        val TRANSCRIPT = "CATBIRD-CHAT\u0000body".encodeToByteArray()
    }
}

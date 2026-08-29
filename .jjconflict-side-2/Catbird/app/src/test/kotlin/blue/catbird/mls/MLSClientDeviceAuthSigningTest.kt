package blue.catbird.mls

import blue.catbird.crypto.KeyStoreManager
import dagger.Lazy
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Modifier

class MLSClientDeviceAuthSigningTest {
    @Test
    fun `refuses wrong account context before invoking signer`() {
        val client = subject()
        client.setPrivate("currentUserDid", BOB_DID)

        try {
            client.signDeviceAuthChallenge(ALICE_DID, CHALLENGE)
            fail("Expected context mismatch")
        } catch (_: IllegalStateException) {
            // Expected: no wrong-account signer invocation.
        }

    }

    @Test
    fun `fails closed for matching account until signed-auth adapter exists`() {
        val client = subject()
        client.setPrivate("currentUserDid", ALICE_DID)
        try {
            client.signDeviceAuthChallenge(ALICE_DID, CHALLENGE)
            fail("Expected canonical signed-auth adapter blocker")
        } catch (e: CanonicalChatBindingUnavailableException) {
            assertTrue(e.operation == "deviceAuthSigning")
        }
        val method = MLSClient::class.java.getDeclaredMethod(
            "signDeviceAuthChallenge",
            String::class.java,
            ByteArray::class.java,
        )
        assertTrue(Modifier.isSynchronized(method.modifiers))
    }

    private fun subject(): MLSClient = MLSClient(
        appContext = mockk(relaxed = true),
        keyStoreManager = mockk<KeyStoreManager>(relaxed = true),
        platformLayer = mockk(relaxed = true),
        blockCoordinator = Lazy { mockk(relaxed = true) },
        quarantineObserver = mockk(relaxed = true),
    )

    private fun MLSClient.setPrivate(name: String, value: Any?) {
        MLSClient::class.java.getDeclaredField(name).apply {
            isAccessible = true
            set(this@setPrivate, value)
        }
    }

    private companion object {
        const val ALICE_DID = "did:plc:alice"
        const val BOB_DID = "did:plc:bob"
        val CHALLENGE = byteArrayOf(0, 1, 2, 3)
    }
}

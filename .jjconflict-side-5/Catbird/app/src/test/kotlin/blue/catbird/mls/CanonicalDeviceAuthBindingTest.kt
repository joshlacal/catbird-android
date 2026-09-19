package blue.catbird.mls

import android.app.Application
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDeviceView
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsDeviceStatus
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CanonicalDeviceAuthBindingTest {
    private val owner = "did:plc:alice"
    private val device = "11111111-1111-4111-8111-111111111111"
    private val publicKey = ByteArray(32) { (it + 1).toByte() }
    private val time = ATProtocolDate("2026-09-19T12:00:00.000Z")
    private fun record() = BlueCatbirdChatDefsDeviceView(device, deriveCleanChatKeyId(publicKey), Bytes(publicKey), 7,
        BlueCatbirdChatDefsDefsDeviceStatus.value_active, time, time, 1, 0)

    @Test fun `registry must exactly bind native key device status and server generation`() {
        validateCanonicalDeviceAuthority(record(), device, publicKey)
        listOf(
            record().copy(deviceId = "22222222-2222-4222-8222-222222222222"),
            record().copy(keyId = "wrong"),
            record().copy(signaturePublicKey = Bytes(ByteArray(32))),
            record().copy(authGeneration = 0),
            record().copy(status = BlueCatbirdChatDefsDefsDeviceStatus.value_revoked),
        ).forEach { candidate ->
            assertThrows(IllegalArgumentException::class.java) { validateCanonicalDeviceAuthority(candidate, device, publicKey) }
        }
    }

    @Test fun `canonical receipt persists server generation without incrementing it across restart`() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("canonical-binding", 0)
        val store = MLSCredentialStore { prefs }
        store.storeOrchestratorDeviceId(owner, device)
        store.storeCanonicalBinding(owner, device, publicKey, 7, time.value)
        val restarted = MLSCredentialStore { prefs }
        restarted.storeCanonicalBinding(owner, device, publicKey, 7, time.value)
        assertEquals(7L, restarted.deviceAuthGeneration(owner))
        assertArrayEquals(publicKey, restarted.getSigningPublicKey(owner))
        assertEquals(device, restarted.getDeviceAuthBinding(owner)?.deviceId)
        assertThrows(IllegalStateException::class.java) {
            restarted.storeCanonicalBinding(owner, "22222222-2222-4222-8222-222222222222", publicKey, 8, time.value)
        }
        assertEquals(7L, restarted.deviceAuthGeneration(owner))
    }
}

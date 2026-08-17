package blue.catbird.mls

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MLSCredentialStoreDeviceAuthTest {
    @Test
    fun `persists only non-secret binding status and revocation invalidates generation`() {
        val store = testStore()
        val status = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT)

        val generation = store.begin(USER_DID)
        assertEquals(true, store.saveIfCurrent(USER_DID, generation, status))
        assertEquals(status, store.getDeviceAuthBinding(USER_DID))

        store.clearDeviceAuthBinding(USER_DID, OTHER_DEVICE_ID)
        assertNull(store.getDeviceAuthBinding(USER_DID))
        assertEquals(false, store.saveIfCurrent(USER_DID, generation, status))
    }

    @Test
    fun `logout credential cleanup removes binding status`() {
        val store = testStore()
        val status = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT)
        val generation = store.begin(USER_DID)
        assertEquals(true, store.saveIfCurrent(USER_DID, generation, status))

        store.clearAll(USER_DID)

        assertNull(store.getDeviceAuthBinding(USER_DID))
        assertEquals(false, store.saveIfCurrent(USER_DID, generation, status))
    }

    @Test
    fun `server device and public signer remain separate from local and durable key blobs`() {
        val store = testStore()
        val publicKey = ByteArray(32) { it.toByte() }
        val durableKey = ByteArray(64) { (it + 1).toByte() }

        store.storeDeviceUuid(USER_DID, LOCAL_DEVICE_ID)
        store.storeServerDeviceId(USER_DID, DEVICE_ID)
        store.storeSigningPublicKey(USER_DID, publicKey)
        store.storeSigningKey(USER_DID, durableKey)

        assertEquals(LOCAL_DEVICE_ID, store.getDeviceUuid(USER_DID))
        assertEquals(DEVICE_ID, store.getServerDeviceId(USER_DID))
        assertEquals(publicKey.toList(), store.getSigningPublicKey(USER_DID)?.toList())
        assertEquals(durableKey.toList(), store.getSigningKey(USER_DID)?.toList())
    }

    private fun testStore(): MLSCredentialStore = MLSCredentialStore {
        RuntimeEnvironment.getApplication().getSharedPreferences("test_mls_binding", 0)
    }

    private companion object {
        const val USER_DID = "did:plc:alice"
        const val LOCAL_DEVICE_ID = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        const val OTHER_DEVICE_ID = "22222222-2222-4222-8222-222222222222"
        const val BOUND_AT = "2026-07-13T12:00:00Z"
    }
}

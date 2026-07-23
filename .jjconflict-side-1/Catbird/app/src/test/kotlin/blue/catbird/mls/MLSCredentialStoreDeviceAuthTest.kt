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

    private fun testStore(): MLSCredentialStore = MLSCredentialStore {
        RuntimeEnvironment.getApplication().getSharedPreferences("test_mls_binding", 0)
    }

    private companion object {
        const val USER_DID = "did:plc:alice"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        const val OTHER_DEVICE_ID = "22222222-2222-4222-8222-222222222222"
        const val BOUND_AT = "2026-07-13T12:00:00Z"
    }
}

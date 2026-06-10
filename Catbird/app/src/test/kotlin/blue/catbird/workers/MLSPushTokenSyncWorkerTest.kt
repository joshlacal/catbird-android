package blue.catbird.workers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MLSPushTokenSyncWorkerTest {

    @Test
    fun `input data stores nonblank push token`() {
        val data = MLSPushTokenSyncWorker.inputDataFor(" fcm-token ")

        assertEquals("fcm-token", data.getString(MLSPushTokenSyncWorker.KEY_PUSH_TOKEN))
    }

    @Test
    fun `input data omits blank push token`() {
        val data = MLSPushTokenSyncWorker.inputDataFor("   ")

        assertNull(data.getString(MLSPushTokenSyncWorker.KEY_PUSH_TOKEN))
    }

    @Test
    fun `retry classifier retries transient responses only`() {
        assertTrue(MLSPushTokenSyncWorker.shouldRetryResponse(0))
        assertTrue(MLSPushTokenSyncWorker.shouldRetryResponse(429))
        assertTrue(MLSPushTokenSyncWorker.shouldRetryResponse(503))
        assertFalse(MLSPushTokenSyncWorker.shouldRetryResponse(400))
        assertFalse(MLSPushTokenSyncWorker.shouldRetryResponse(401))
        assertFalse(MLSPushTokenSyncWorker.shouldRetryResponse(404))
    }

    @Test
    fun `device name normalizes manufacturer and model`() {
        assertEquals(
            "Google Pixel 8",
            MLSPushTokenSyncWorker.deviceNameFor("google", "Pixel 8"),
        )
        assertEquals(
            "Android Pixel 8",
            MLSPushTokenSyncWorker.deviceNameFor("", "Pixel 8"),
        )
    }
}

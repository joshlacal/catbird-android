package blue.catbird.workers

import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import blue.catbird.data.settings.MLSPushTokenTerminalFailureNotice
import blue.catbird.data.settings.SettingsRepository
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSPushTokenSyncWorkerTest {

    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("catbird_settings", 0).edit().clear().commit()
        settingsRepository = SettingsRepository(context)
    }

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

    @Test
    fun `cancel sync cancels unique work name`() {
        val workManager = mockk<WorkManager>(relaxed = true)

        MLSPushTokenSyncWorker.cancelSync(workManager)

        verify(exactly = 1) {
            workManager.cancelUniqueWork(MLSPushTokenSyncWorker.UNIQUE_WORK_NAME)
        }
    }

    @Test
    fun `enqueue sync schedules unique replacement work with latest token`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        val request = slot<OneTimeWorkRequest>()

        MLSPushTokenSyncWorker.enqueueSync(workManager, " fcm-token ")

        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                MLSPushTokenSyncWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                capture(request),
            )
        }
        assertEquals(
            "fcm-token",
            request.captured.workSpec.input.getString(MLSPushTokenSyncWorker.KEY_PUSH_TOKEN),
        )
        assertEquals(
            NetworkType.CONNECTED,
            request.captured.workSpec.constraints.requiredNetworkType,
        )
    }

    @Test
    fun `terminal failure records diagnostic notice before returning failure`() {
        val result = MLSPushTokenSyncWorker.recordTerminalFailure(
            settingsRepository = settingsRepository,
            responseCode = 401,
            reason = "Unauthorized",
            attempts = 3,
            occurredAtMs = 1_700_000_123_000L,
        )

        assertEquals("Failure", result.javaClass.simpleName)
        assertEquals(
            MLSPushTokenTerminalFailureNotice(
                responseCode = 401,
                reason = "Unauthorized",
                attempts = 3,
                occurredAtMs = 1_700_000_123_000L,
            ),
            settingsRepository.mlsPushTokenTerminalFailureNotice,
        )
    }
}

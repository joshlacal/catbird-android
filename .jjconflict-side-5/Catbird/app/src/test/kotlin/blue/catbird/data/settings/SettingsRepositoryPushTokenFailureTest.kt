package blue.catbird.data.settings

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class SettingsRepositoryPushTokenFailureTest {

    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("catbird_settings", 0).edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun `push token terminal failure notice persists and clears`() {
        repository.recordMlsPushTokenTerminalFailure(
            responseCode = 401,
            reason = "Unauthorized",
            attempts = 3,
            occurredAtMs = 1_700_000_123_000L,
        )

        assertEquals(
            MLSPushTokenTerminalFailureNotice(
                responseCode = 401,
                reason = "Unauthorized",
                attempts = 3,
                occurredAtMs = 1_700_000_123_000L,
            ),
            repository.mlsPushTokenTerminalFailureNotice,
        )

        repository.clearMlsPushTokenTerminalFailure()

        assertNull(repository.mlsPushTokenTerminalFailureNotice)
    }
}

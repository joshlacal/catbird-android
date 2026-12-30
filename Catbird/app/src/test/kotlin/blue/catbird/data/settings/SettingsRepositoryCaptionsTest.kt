package blue.catbird.data.settings

import android.os.Build
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class SettingsRepositoryCaptionsTest {
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context
            .getSharedPreferences("catbird_settings", 0)
            .edit()
            .clear()
            .commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun captionsEnabled_defaultsToFalseAndPersistsAcrossInstances() {
        assertFalse(repository.captionsEnabled)

        repository.captionsEnabled = true
        assertTrue(repository.captionsEnabled)

        val reloaded = SettingsRepository(RuntimeEnvironment.getApplication())
        assertTrue(reloaded.captionsEnabled)

        reloaded.captionsEnabled = false
        assertFalse(SettingsRepository(RuntimeEnvironment.getApplication()).captionsEnabled)
    }

    @Test
    fun observeCaptionsEnabled_emitsInitialAndUpdatedValues() =
        runTest {
            assertFalse(repository.observeCaptionsEnabled().first())

            val emissions = mutableListOf<Boolean>()
            val job =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.observeCaptionsEnabled().collect { emissions.add(it) }
                }

            repository.captionsEnabled = true
            repository.captionsEnabled = false

            assertEquals(listOf(false, true, false), emissions)
            job.cancel()
        }
}

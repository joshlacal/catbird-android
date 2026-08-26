package blue.catbird.ui.video

import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FeedPlaybackCoordinatorTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val settings = SettingsRepository(context)

    @Test
    fun mostCentralVisibleVideo_becomesActive() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        settings.autoplayDisabled = false
        val coordinator = FeedPlaybackCoordinator(context, settings, testDispatcher)

        coordinator.reportVisibility("a", 0.9f, 400f)
        coordinator.reportVisibility("b", 1.0f, 80f)
        testScheduler.advanceTimeBy(150)

        assertEquals("b", coordinator.activeKey.value)

        coordinator.reportGone("b")
        testScheduler.advanceTimeBy(150)

        assertEquals("a", coordinator.activeKey.value)
    }

    @Test
    fun autoplayDisabled_requiresExplicitActivation() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        settings.autoplayDisabled = true
        val coordinator = FeedPlaybackCoordinator(context, settings, testDispatcher)

        coordinator.reportVisibility("a", 1.0f, 0f)
        testScheduler.advanceTimeBy(150)

        assertNull(coordinator.activeKey.value)

        coordinator.requestActivation("a")
        assertEquals("a", coordinator.activeKey.value)
    }
}

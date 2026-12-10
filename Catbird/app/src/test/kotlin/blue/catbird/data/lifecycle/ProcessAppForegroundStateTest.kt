package blue.catbird.data.lifecycle

import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The process observer must be registered on the main thread. LifecycleRegistry enforces
 * that, which is exactly what silently disabled chat background backoff when the
 * registration ran on Dispatchers.IO.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ProcessAppForegroundStateTest {
    private val scope = CoroutineScope(SupervisorJob())
    private val owner =
        object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `registers on the main dispatcher and tracks start and stop`() {
        owner.registry.currentState = Lifecycle.State.CREATED
        val main = android.os.Handler(Looper.getMainLooper()).asCoroutineDispatcher()
        val state = ProcessAppForegroundState(scope, main) { owner.registry }
        idleMain()
        assertEquals(1, owner.registry.observerCount)

        owner.registry.currentState = Lifecycle.State.STARTED
        assertTrue(state.isForegrounded.value)
        owner.registry.currentState = Lifecycle.State.CREATED
        assertFalse(state.isForegrounded.value)
        owner.registry.currentState = Lifecycle.State.RESUMED
        assertTrue(state.isForegrounded.value)
    }

    @Test
    fun `registration from a background dispatcher is rejected by the lifecycle`() {
        val state = ProcessAppForegroundState(scope, Dispatchers.IO) { owner.registry }
        // Let the IO launch run; LifecycleRegistry throws IllegalStateException off-main,
        // so no observer is ever attached. This is the bug the main dispatcher fixes.
        Thread.sleep(200)
        idleMain()
        assertEquals(0, owner.registry.observerCount)
        assertTrue(state.isForegrounded.value)
    }
}

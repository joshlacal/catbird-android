package blue.catbird.ui.components

import android.os.Build
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class ShimmerHapticsTest {

    @Test
    fun `HapticFeedbackController performs haptic feedback when enabled`() {
        val mockHaptic = mockk<HapticFeedback>(relaxed = true)
        val controller = HapticFeedbackController(mockHaptic, hapticsDisabled = false)

        controller.performTap()
        verify(exactly = 1) { mockHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

        controller.performLongPress()
        verify(exactly = 1) { mockHaptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    }

    @Test
    fun `HapticFeedbackController suppresses feedback when disabled`() {
        val mockHaptic = mockk<HapticFeedback>(relaxed = true)
        val controller = HapticFeedbackController(mockHaptic, hapticsDisabled = true)

        controller.performTap()
        controller.performLongPress()
        verify(exactly = 0) { mockHaptic.performHapticFeedback(any()) }
    }
}

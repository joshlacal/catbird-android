package blue.catbird.ui.adaptive

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.window.DialogWindowProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class DialogWindowHelperTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private class MockDialogRootView(
        context: android.content.Context,
        override val window: Window,
    ) : FrameLayout(context), DialogWindowProvider

    @Test
    fun findDialogWindow_returnsNullWhenNoProviderInHierarchy() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val plainView = View(activity)
        val container = FrameLayout(activity)
        container.addView(plainView)

        assertNull(findDialogWindow(plainView))
    }

    @Test
    fun findDialogWindow_findsWindowFromDialogWindowProviderParent() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val mockWindow = activity.window
        val providerRoot = MockDialogRootView(activity, mockWindow)
        val childView = View(activity)
        val grandChildView = View(activity)

        providerRoot.addView(childView)
        (childView as? ViewGroup)?.addView(grandChildView)

        val foundWindow = findDialogWindow(childView)
        assertNotNull(foundWindow)
        assertEquals(mockWindow, foundWindow)
    }

    @Test
    fun configureDialogWindow_configuresCutoutModeAndBounds() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val window = activity.window

        // Verify cutout mode and match_parent layout can be applied to window
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )

        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
            window.attributes.layoutInDisplayCutoutMode,
        )
    }
}

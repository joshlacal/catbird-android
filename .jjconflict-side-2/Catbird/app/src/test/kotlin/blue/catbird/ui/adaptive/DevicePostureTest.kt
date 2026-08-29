package blue.catbird.ui.adaptive

import android.graphics.Rect as AndroidRect
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.material3.adaptive.Posture
import androidx.compose.ui.geometry.Rect
import androidx.window.layout.FoldingFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for [DevicePosture] calculation, WindowManager [FoldingFeature] mapping,
 * and Compose [Posture] conversion.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DevicePostureTest {

    private class FakeFoldingFeature(
        override val bounds: AndroidRect,
        override val state: FoldingFeature.State,
        override val orientation: FoldingFeature.Orientation,
        override val isSeparating: Boolean = true,
        override val occlusionType: FoldingFeature.OcclusionType = FoldingFeature.OcclusionType.NONE,
    ) : FoldingFeature

    @Test
    fun calculateDevicePosture_returnsNormalForEmptyList() {
        val posture = calculateDevicePosture(emptyList())
        assertFalse(posture.isTabletop)
        assertFalse(posture.isBook)
        assertFalse(posture.isSeparating)
        assertTrue(posture.isFlat)
        assertNull(posture.hingeBounds)
        assertNull(posture.hingeOrientation)
    }

    @Test
    fun calculateDevicePosture_detectsTabletopPosture() {
        // Horizontal hinge across 1080x2160 screen at y=1080
        val bounds = AndroidRect(0, 1070, 1080, 1090)
        val feature = FakeFoldingFeature(
            bounds = bounds,
            state = FoldingFeature.State.HALF_OPENED,
            orientation = FoldingFeature.Orientation.HORIZONTAL,
            isSeparating = true,
        )

        val posture = calculateDevicePosture(listOf(feature))
        assertTrue("Expected isTabletop to be true", posture.isTabletop)
        assertFalse("Expected isBook to be false", posture.isBook)
        assertTrue("Expected isSeparating to be true", posture.isSeparating)
        assertFalse("Expected isFlat to be false when half-opened", posture.isFlat)
        assertEquals(HingeOrientation.Horizontal, posture.hingeOrientation)
        assertNotNull(posture.hingeBounds)
        assertEquals(1070f, posture.hingeBounds!!.top)
        assertEquals(1090f, posture.hingeBounds!!.bottom)
    }

    @Test
    fun calculateDevicePosture_detectsBookPosture() {
        // Vertical hinge across 2160x1080 screen at x=1080
        val bounds = AndroidRect(1070, 0, 1090, 1080)
        val feature = FakeFoldingFeature(
            bounds = bounds,
            state = FoldingFeature.State.HALF_OPENED,
            orientation = FoldingFeature.Orientation.VERTICAL,
            isSeparating = true,
        )

        val posture = calculateDevicePosture(listOf(feature))
        assertFalse("Expected isTabletop to be false", posture.isTabletop)
        assertTrue("Expected isBook to be true", posture.isBook)
        assertTrue("Expected isSeparating to be true", posture.isSeparating)
        assertFalse("Expected isFlat to be false when half-opened", posture.isFlat)
        assertEquals(HingeOrientation.Vertical, posture.hingeOrientation)
        assertNotNull(posture.hingeBounds)
        assertEquals(1070f, posture.hingeBounds!!.left)
        assertEquals(1090f, posture.hingeBounds!!.right)
    }

    @Test
    fun calculateDevicePosture_detectsFlatSeparatingPosture() {
        // Flat dual-screen device (Surface Duo style): state FLAT, isSeparating true
        val bounds = AndroidRect(1060, 0, 1100, 1800)
        val feature = FakeFoldingFeature(
            bounds = bounds,
            state = FoldingFeature.State.FLAT,
            orientation = FoldingFeature.Orientation.VERTICAL,
            isSeparating = true,
        )

        val posture = calculateDevicePosture(listOf(feature))
        assertFalse("Expected isTabletop to be false", posture.isTabletop)
        assertFalse("Expected isBook to be false when completely flat", posture.isBook)
        assertTrue("Expected isSeparating to be true", posture.isSeparating)
        assertTrue("Expected isFlat to be true", posture.isFlat)
        assertTrue("Expected isFlatSeparating to be true", posture.isFlatSeparating)
        assertTrue("Expected hasSeparatingHinge to be true", posture.hasSeparatingHinge)
    }

    @Test
    fun calculateDevicePosture_detectsFlatContinuousFoldable() {
        // Unfolded continuous screen (Galaxy Z Fold style): state FLAT, isSeparating false
        val bounds = AndroidRect(1079, 0, 1081, 2160)
        val feature = FakeFoldingFeature(
            bounds = bounds,
            state = FoldingFeature.State.FLAT,
            orientation = FoldingFeature.Orientation.VERTICAL,
            isSeparating = false,
        )

        val posture = calculateDevicePosture(listOf(feature))
        assertFalse(posture.isTabletop)
        assertFalse(posture.isBook)
        assertFalse(posture.isSeparating)
        assertTrue(posture.isFlat)
        assertFalse(posture.isFlatSeparating)
    }

    @Test
    fun calculateDevicePosture_fromComposePosture_mapsTabletop() {
        val composePosture = Posture(
            isTabletop = true,
            hingeList = listOf(
                HingeInfo(
                    bounds = Rect(0f, 500f, 800f, 520f),
                    isFlat = false,
                    isVertical = false,
                    isSeparating = true,
                    isOccluding = false,
                ),
            ),
        )

        val devicePosture = calculateDevicePosture(composePosture)
        assertTrue(devicePosture.isTabletop)
        assertFalse(devicePosture.isBook)
        assertTrue(devicePosture.isSeparating)
        assertEquals(Rect(0f, 500f, 800f, 520f), devicePosture.hingeBounds)
    }

    @Test
    fun calculateDevicePosture_fromComposePosture_mapsBook() {
        val composePosture = Posture(
            isTabletop = false,
            hingeList = listOf(
                HingeInfo(
                    bounds = Rect(400f, 0f, 420f, 1000f),
                    isFlat = false,
                    isVertical = true,
                    isSeparating = true,
                    isOccluding = true,
                ),
            ),
        )

        val devicePosture = calculateDevicePosture(composePosture)
        assertFalse(devicePosture.isTabletop)
        assertTrue(devicePosture.isBook)
        assertTrue(devicePosture.isSeparating)
        assertEquals(Rect(400f, 0f, 420f, 1000f), devicePosture.hingeBounds)
    }
}

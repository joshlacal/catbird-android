package blue.catbird.ui.adaptive

import android.graphics.Rect as AndroidRect
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect

/**
 * Represents the physical posture and hinge geometry of a foldable or dual-screen device.
 *
 * @property isTabletop True when the device is half-opened with a horizontal fold (top half upright, bottom half flat).
 * @property isBook True when the device is half-opened with a vertical fold (held like an open book).
 * @property hingeBounds The bounding box of the physical hinge/crease in window coordinates, or null if none.
 * @property isSeparating True if the fold or hinge divides the display into physically separate view areas.
 * @property isFlat True if the device screen is fully unfolded to 180 degrees.
 */
@Immutable
data class DevicePosture(
    val isTabletop: Boolean = false,
    val isBook: Boolean = false,
    val hingeBounds: Rect? = null,
    val isSeparating: Boolean = false,
    val isFlat: Boolean = !isTabletop && !isBook,
) {
    /**
     * Whether a physical hinge or seam requires content separation.
     */
    val hasSeparatingHinge: Boolean
        get() = isSeparating && hingeBounds != null

    /**
     * True if the device is flat (180 degrees) but has a physical separating bezel/gap (e.g. dual-screen devices).
     */
    val isFlatSeparating: Boolean
        get() = isFlat && isSeparating

    /**
     * Returns the hinge bounds converted to an Android Framework [android.graphics.Rect], or null.
     */
    val androidHingeBounds: AndroidRect?
        get() = hingeBounds?.let {
            AndroidRect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt())
        }

    /**
     * The orientation of the physical hinge, or null if no hinge is present.
     */
    val hingeOrientation: HingeOrientation?
        get() = when {
            hingeBounds == null -> null
            isTabletop || (hingeBounds.width > hingeBounds.height) -> HingeOrientation.Horizontal
            isBook || (hingeBounds.height > hingeBounds.width) -> HingeOrientation.Vertical
            else -> null
        }

    companion object {
        val Normal = DevicePosture(
            isTabletop = false,
            isBook = false,
            hingeBounds = null,
            isSeparating = false,
            isFlat = true,
        )
    }
}

/**
 * Axis orientation of a physical device hinge.
 */
enum class HingeOrientation {
    Horizontal,
    Vertical,
}

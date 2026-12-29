package blue.catbird.ui.adaptive

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toComposeRect
import androidx.window.layout.FoldingFeature

/**
 * Derives a [DevicePosture] from a list of Jetpack WindowManager [FoldingFeature]s.
 */
fun calculateDevicePosture(foldingFeatures: List<FoldingFeature>): DevicePosture {
    val separatingFeature = foldingFeatures.firstOrNull { it.isSeparating }
        ?: foldingFeatures.firstOrNull()

    if (separatingFeature == null) {
        return DevicePosture.Normal
    }

    val isHalfOpened = separatingFeature.state == FoldingFeature.State.HALF_OPENED
    val isTabletop = isHalfOpened && separatingFeature.orientation == FoldingFeature.Orientation.HORIZONTAL
    val isBook = isHalfOpened && separatingFeature.orientation == FoldingFeature.Orientation.VERTICAL
    val isSeparating = separatingFeature.isSeparating
    val isFlat = separatingFeature.state == FoldingFeature.State.FLAT
    val bounds: Rect = separatingFeature.bounds.toComposeRect()

    return DevicePosture(
        isTabletop = isTabletop,
        isBook = isBook,
        hingeBounds = bounds,
        isSeparating = isSeparating,
        isFlat = isFlat,
    )
}

/**
 * Derives a [DevicePosture] from Compose Material 3 Adaptive's [Posture].
 */
fun calculateDevicePosture(posture: Posture): DevicePosture {
    val separatingHinge = posture.hingeList.firstOrNull { it.isSeparating }
        ?: posture.hingeList.firstOrNull()

    val isTabletop = posture.isTabletop
    val isBook = separatingHinge?.let { it.isVertical && !it.isFlat && it.isSeparating } ?: false
    val isSeparating = separatingHinge?.isSeparating ?: false
    val isFlat = separatingHinge?.isFlat ?: (!isTabletop && !isBook)
    val hingeBounds = separatingHinge?.bounds

    return DevicePosture(
        isTabletop = isTabletop,
        isBook = isBook,
        hingeBounds = hingeBounds,
        isSeparating = isSeparating,
        isFlat = isFlat,
    )
}

/**
 * Composable returning the current [DevicePosture], reacting to orientation and fold angle transitions.
 */
@Composable
fun currentDevicePosture(): DevicePosture {
    val adaptiveInfo = currentWindowAdaptiveInfo()
    return remember(adaptiveInfo.windowPosture) {
        calculateDevicePosture(adaptiveInfo.windowPosture)
    }
}

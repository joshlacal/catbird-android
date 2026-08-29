package blue.catbird.ui.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Layout container that automatically bifurcates content when the device is in Tabletop posture.
 *
 * In Tabletop posture:
 * - [topContent] is placed in the upper half of the window (upright presentation surface).
 * - A hinge avoidance [Spacer] is inserted if the physical hinge has non-zero thickness.
 * - [bottomContent] is placed in the lower half of the window (flat control/interaction surface).
 *
 * In standard postures (flat or phone), [standardContent] is displayed. If [standardContent] is null,
 * falls back to a vertical column containing [topContent] and [bottomContent].
 */
@Composable
fun TabletopContainer(
    posture: DevicePosture,
    topContent: @Composable () -> Unit,
    bottomContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    standardContent: (@Composable () -> Unit)? = null,
) {
    if (posture.isTabletop) {
        val density = LocalDensity.current
        val hingeHeightDp: Dp = remember(posture.hingeBounds, density) {
            posture.hingeBounds?.let { with(density) { it.height.toDp() } } ?: 0.dp
        }

        Column(modifier = modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                topContent()
            }

            if (hingeHeightDp > 0.dp) {
                Spacer(modifier = Modifier.height(hingeHeightDp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                bottomContent()
            }
        }
    } else {
        if (standardContent != null) {
            standardContent()
        } else {
            Column(modifier = modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    topContent()
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    bottomContent()
                }
            }
        }
    }
}

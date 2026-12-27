package blue.catbird.ui.insets

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

/**
 * Measures bottom chrome already occupying space below a nested scaffold (for example an outer
 * bottom navigation bar whose height includes system navigation bar insets) and unions it into
 * the consumed window insets before applying [imePadding].
 *
 * Uses [WindowInsets] consumption (union/max) rather than
 * [androidx.compose.foundation.layout.PaddingValues] consumption (additive) because
 * `rootHeight - screenBottom` is an absolute distance from the window bottom edge and already
 * includes any `WindowInsets.navigationBars` consumed by an outer shell such as
 * [blue.catbird.ui.CatbirdScaffold]. Additive padding consumption would subtract
 * `navigationBars` twice and clip 24–48dp of content behind the IME.
 */
@Composable
internal fun Modifier.nestedScaffoldImePadding(): Modifier {
    var consumedBottomPx by remember { mutableIntStateOf(0) }
    val outerBottomInsets =
        remember {
            object : WindowInsets {
                override fun getLeft(
                    density: Density,
                    layoutDirection: LayoutDirection,
                ): Int = 0

                override fun getTop(density: Density): Int = 0

                override fun getRight(
                    density: Density,
                    layoutDirection: LayoutDirection,
                ): Int = 0

                override fun getBottom(density: Density): Int = consumedBottomPx
            }
        }

    return this
        .onGloballyPositioned { coordinates ->
            val rootHeight = coordinates.findRootCoordinates().size.height
            val screenBottom = coordinates.positionInRoot().y + coordinates.size.height
            consumedBottomPx = calculateOuterConsumedBottomPx(rootHeight, screenBottom)
        }.consumeWindowInsets(outerBottomInsets)
        .imePadding()
}

internal fun calculateOuterConsumedBottomPx(
    rootHeightPx: Int,
    screenBottomPx: Float,
): Int = (rootHeightPx - screenBottomPx).roundToInt().coerceAtLeast(0)

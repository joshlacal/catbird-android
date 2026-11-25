package blue.catbird.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** One quiet pulse when the placeholder appears, then no more frames on a slow connection. */
@Composable
internal fun Modifier.loadingPulse(): Modifier {
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(opacity) {
        // Both finite animations snap immediately when the system motion scale is zero.
        opacity.animateTo(0.62f, tween(450, easing = FastOutSlowInEasing))
        opacity.animateTo(1f, tween(600, easing = FastOutSlowInEasing))
    }
    return graphicsLayer {
        // The avatar is a single fill. A layer alpha update needs neither an offscreen
        // buffer nor recomposition of the surrounding row.
        compositingStrategy = CompositingStrategy.ModulateAlpha
        alpha = opacity.value
    }
}

package blue.catbird.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import blue.catbird.theme.CatbirdMotionSpecs
import blue.catbird.theme.LocalAccessibilityPreferences

/** One quiet pulse when the placeholder appears, then no more frames on a slow connection. */
@Composable
internal fun Modifier.loadingPulse(): Modifier {
    if (LocalAccessibilityPreferences.current.reduceMotion) return this
    val pulseSpec = CatbirdMotionSpecs.effectsSlow<Float>()
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(opacity) {
        // Finite effects-spec pulse snaps immediately when the system motion scale is zero.
        opacity.animateTo(0.62f, pulseSpec)
        opacity.animateTo(1f, pulseSpec)
    }
    return graphicsLayer {
        // The avatar is a single fill. A layer alpha update needs neither an offscreen
        // buffer nor recomposition of the surrounding row.
        compositingStrategy = CompositingStrategy.ModulateAlpha
        alpha = opacity.value
    }
}

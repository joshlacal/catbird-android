package blue.catbird.ui.lightbox

import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import blue.catbird.theme.CatbirdMotionIntent
import blue.catbird.theme.CatbirdMotionSpecs
import kotlin.math.abs

/**
 * Shared-transition locals allowing call sites wrapped in a SharedTransitionLayout to
 * opt into smooth shared-bounds morphs into [LightboxOverlay] without forcing every caller
 * to restructure its hierarchy.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalLightboxSharedTransitionScope =
    compositionLocalOf<SharedTransitionScope?> { null }

val LocalLightboxAnimatedVisibilityScope =
    compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Computed visual transform applied to the lightbox media stage and scrim during
 * Predictive Back or vertical drag-to-dismiss gestures.
 */
data class LightboxDismissTransform(
    val scale: Float = 1f,
    val translationXPx: Float = 0f,
    val translationYPx: Float = 0f,
    val cornerRadiusDp: Float = 0f,
    val scrimAlpha: Float = 1f,
    val chromeAlpha: Float = 1f,
)

/**
 * Calculates dismiss physics for both Android Predictive Back and vertical drag gestures.
 * Strictly suppresses scale, translation, and corner morphing when [reduceMotion] is enabled.
 */
fun computeLightboxDismissTransform(
    predictiveBackProgress: Float,
    swipeEdge: Int,
    verticalDragOffsetPx: Float,
    dismissDistancePx: Float,
    densityScale: Float,
    reduceMotion: Boolean,
): LightboxDismissTransform {
    val backP = predictiveBackProgress.coerceIn(0f, 1f)
    val safeDismissDistance = dismissDistancePx.coerceAtLeast(1f)
    val dragP = (abs(verticalDragOffsetPx) / (safeDismissDistance * 2f)).coerceIn(0f, 1f)

    if (reduceMotion) {
        val combined = maxOf(backP, dragP)
        return LightboxDismissTransform(
            scale = 1f,
            translationXPx = 0f,
            translationYPx = 0f,
            cornerRadiusDp = 0f,
            scrimAlpha = (1f - combined * 0.5f).coerceIn(0.45f, 1f),
            chromeAlpha = (1f - combined * 0.6f).coerceIn(0.3f, 1f),
        )
    }

    val backScale = 1f - (backP * 0.14f)
    val dragScale = 1f - (dragP * 0.16f)
    val scale = minOf(backScale, dragScale).coerceIn(0.82f, 1f)

    val edgeSign =
        when (swipeEdge) {
            BackEventCompat.EDGE_LEFT -> 1f
            BackEventCompat.EDGE_RIGHT -> -1f
            else -> 0f
        }
    val tx = edgeSign * backP * 24f * densityScale
    val ty = verticalDragOffsetPx + (backP * 16f * densityScale)
    val cornerDp = (maxOf(backP, dragP) * 28f).coerceIn(0f, 28f)
    val scrimAlpha = (1f - (backP * 0.72f) - (dragP * 0.8f)).coerceIn(0.15f, 1f)
    val chromeAlpha = (1f - (maxOf(backP, dragP) * 1.8f)).coerceIn(0f, 1f)

    return LightboxDismissTransform(
        scale = scale,
        translationXPx = tx,
        translationYPx = ty,
        cornerRadiusDp = cornerDp,
        scrimAlpha = scrimAlpha,
        chromeAlpha = chromeAlpha,
    )
}

/**
 * Stable shared-bounds key builder for thumbnails and lightbox images.
 */
fun lightboxSharedElementKey(
    sourceKey: String?,
    imageUri: String,
    index: Int,
): String =
    if (!sourceKey.isNullOrBlank()) {
        "lightbox:$sourceKey:$index"
    } else {
        "lightbox:$imageUri:$index"
    }

/**
 * Applies Compose sharedBounds when both [LocalLightboxSharedTransitionScope] and
 * [LocalLightboxAnimatedVisibilityScope] are present in composition.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.lightboxSharedBounds(
    key: String,
    reduceMotion: Boolean = false,
): Modifier {
    val sharedScope = LocalLightboxSharedTransitionScope.current
    val animatedScope = LocalLightboxAnimatedVisibilityScope.current
    if (sharedScope == null || animatedScope == null || reduceMotion) {
        return this
    }
    return with(sharedScope) {
        this@lightboxSharedBounds.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = animatedScope,
        )
    }
}

/**
 * Transition presets for entering and exiting the lightbox overlay.
 */
object LightboxTransitions {
    fun enter(reduceMotion: Boolean): EnterTransition =
        if (reduceMotion) {
            EnterTransition.None
        } else {
            fadeIn() + scaleIn(initialScale = 0.92f)
        }

    fun exit(reduceMotion: Boolean): ExitTransition =
        if (reduceMotion) {
            ExitTransition.None
        } else {
            fadeOut() + scaleOut(targetScale = 0.92f)
        }
}

/**
 * Hero media wrapper that performs a gentle spring scale/alpha entrance when no shared-transition
 * host is active, and snaps immediately when [reduceMotion] is true.
 */
@Composable
fun LightboxHeroContainer(
    sharedKey: String,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val enterProgress = remember(sharedKey) { Animatable(if (reduceMotion) 1f else 0f) }
    val enterSpec = CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.ENTER)

    LaunchedEffect(sharedKey, reduceMotion) {
        if (reduceMotion) {
            enterProgress.snapTo(1f)
        } else {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = enterSpec as? SpringSpec<Float> ?: enterSpec,
            )
        }
    }

    Box(
        modifier =
            modifier
                .lightboxSharedBounds(key = sharedKey, reduceMotion = reduceMotion)
                .graphicsLayer {
                    val p = enterProgress.value.coerceIn(0f, 1f)
                    val scale = 0.94f + (0.06f * p)
                    scaleX = scale
                    scaleY = scale
                    alpha = p
                },
    ) {
        content()
    }
}

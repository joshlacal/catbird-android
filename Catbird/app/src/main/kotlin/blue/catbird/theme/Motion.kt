package blue.catbird.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * Five shared Catbird motion intent tokens (docs/brand/tokens/Motion.pkl v0.2.1).
 * Platform curves bind to Material 3 Expressive springs/tweens on Android and swap
 * cleanly to reduced-motion fallbacks when Reduce Motion is active.
 */
enum class CatbirdMotionIntent {
    INSTANT,
    ENTER,
    EXIT,
    EMPHASIS,
    GESTURE,
}

/**
 * Native Compose bindings for the five motion intents in the Catbird brand spec.
 * Compose animation specs automatically respect the system animator scale,
 * including completing immediately when animations are disabled.
 */
object CatbirdMotion {
    fun <T> instant() =
        tween<T>(
            durationMillis = CatbirdDurations.INSTANT,
            easing = FastOutLinearInEasing,
        )

    fun <T> enter(): SpringSpec<T> =
        spring(
            dampingRatio = 0.75f,
            stiffness = 400f,
        )

    fun <T> exit() =
        tween<T>(
            durationMillis = CatbirdDurations.EXIT,
            easing = FastOutLinearInEasing,
        )

    fun <T> emphasis(): SpringSpec<T> =
        spring(
            dampingRatio = 0.32f,
            stiffness = 250f,
        )

    fun <T> gesture(): SpringSpec<T> =
        spring(
            dampingRatio = 0.82f,
            stiffness = 600f,
        )

    /** Interactive spatial spring spec: snappy touch feedback for buttons and cards. */
    fun <T> interactive(): SpringSpec<T> =
        spring(
            dampingRatio = 0.6f,
            stiffness = 800f,
        )

    /** Composable accessor for Material 3 Expressive fast spatial spring. */
    @Composable
    fun <T> spatialFast(): FiniteAnimationSpec<T> =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            CatbirdMotionSpecs.specFor(CatbirdMotionIntent.INSTANT, reduceMotion = true)
        } else {
            MaterialTheme.motionScheme.fastSpatialSpec()
        }

    /** Composable accessor for Material 3 Expressive default spatial spring. */
    @Composable
    fun <T> spatialDefault(): FiniteAnimationSpec<T> =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            CatbirdMotionSpecs.specFor(CatbirdMotionIntent.ENTER, reduceMotion = true)
        } else {
            MaterialTheme.motionScheme.defaultSpatialSpec()
        }

    /** Composable accessor for Material 3 Expressive slow spatial spring. */
    @Composable
    fun <T> spatialSlow(): FiniteAnimationSpec<T> =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            CatbirdMotionSpecs.specFor(CatbirdMotionIntent.ENTER, reduceMotion = true)
        } else {
            MaterialTheme.motionScheme.slowSpatialSpec()
        }

    /** Composable accessor for Material 3 Expressive fast effects spec. */
    @Composable
    fun <T> effectsFast(): FiniteAnimationSpec<T> =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            CatbirdMotionSpecs.specFor(CatbirdMotionIntent.INSTANT, reduceMotion = true)
        } else {
            MaterialTheme.motionScheme.fastEffectsSpec()
        }

    /** Composable accessor for Material 3 Expressive default effects spec. */
    @Composable
    fun <T> effectsDefault(): FiniteAnimationSpec<T> =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            CatbirdMotionSpecs.specFor(CatbirdMotionIntent.ENTER, reduceMotion = true)
        } else {
            MaterialTheme.motionScheme.defaultEffectsSpec()
        }
}

/**
 * Expressive Material 3 transition builders that degrade spatial displacement/scale
 * to calm crossfades when Reduce Motion is active.
 */
object CatbirdMotionTransitions {
    /** Expressive fast fade-in honoring Reduce Motion. */
    @Composable
    fun fadeInFast(): EnterTransition = fadeIn(animationSpec = CatbirdMotion.effectsFast())

    /** Expressive fast fade-out honoring Reduce Motion. */
    @Composable
    fun fadeOutFast(): ExitTransition = fadeOut(animationSpec = CatbirdMotion.effectsFast())

    /** Expressive vertical expand + fade enter; degrades to pure fade under Reduce Motion. */
    @Composable
    fun expandVerticallyEnter(): EnterTransition =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            fadeInFast()
        } else {
            expandVertically(animationSpec = CatbirdMotion.spatialDefault()) + fadeInFast()
        }

    /** Expressive vertical shrink + fade exit; degrades to pure fade under Reduce Motion. */
    @Composable
    fun shrinkVerticallyExit(): ExitTransition =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            fadeOutFast()
        } else {
            shrinkVertically(animationSpec = CatbirdMotion.spatialDefault()) + fadeOutFast()
        }

    /** Expressive top floating-pill entrance; degrades to pure fade under Reduce Motion. */
    @Composable
    fun floatingPillEnter(withScale: Boolean = true): EnterTransition =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            fadeInFast()
        } else {
            val base = fadeInFast() + slideInVertically(animationSpec = CatbirdMotion.spatialDefault()) { -it - 24 }
            if (withScale) {
                base + scaleIn(initialScale = 0.85f, animationSpec = CatbirdMotion.spatialFast())
            } else {
                base
            }
        }

    /** Expressive top floating-pill exit; degrades to pure fade under Reduce Motion. */
    @Composable
    fun floatingPillExit(withScale: Boolean = true): ExitTransition =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            fadeOutFast()
        } else {
            val base = fadeOutFast() + slideOutVertically(animationSpec = CatbirdMotion.spatialDefault()) { -it - 24 }
            if (withScale) {
                base + scaleOut(targetScale = 0.88f, animationSpec = CatbirdMotion.effectsFast())
            } else {
                base
            }
        }

    /**
     * Expressive [ContentTransform] for step/page transitions inside `AnimatedContent`.
     * Uses spatial horizontal slide + fast effects fade normally, and pure crossfade under Reduce Motion.
     */
    @Composable
    fun stepContentTransform(
        forward: Boolean = true,
        slideFraction: Float = 0.12f,
    ): ContentTransform {
        val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
        val effects = CatbirdMotion.effectsFast<Float>()
        if (reduceMotion) {
            return ContentTransform(
                targetContentEnter = fadeIn(animationSpec = effects),
                initialContentExit = fadeOut(animationSpec = effects),
                sizeTransform = null,
            )
        }
        val spatialOffset = CatbirdMotion.spatialDefault<IntOffset>()
        val spatialSize = CatbirdMotion.spatialDefault<IntSize>()
        val sizeTransform = SizeTransform(clip = false) { _, _ -> spatialSize }
        val direction = if (forward) 1 else -1
        val enterSlide = slideInHorizontally(animationSpec = spatialOffset) { (it * slideFraction).toInt() * direction }
        val exitSlide = slideOutHorizontally(animationSpec = spatialOffset) { -(it * slideFraction).toInt() * direction }
        return ContentTransform(
            targetContentEnter = fadeIn(animationSpec = effects) + enterSlide,
            initialContentExit = fadeOut(animationSpec = effects) + exitSlide,
            sizeTransform = sizeTransform,
        )
    }
}

/**
 * Reduce Motion aware intent resolver implementing the explicit fallbacks from
 * `docs/brand/tokens/Motion.pkl` v0.2.1 (`crossfade` 150ms, `linear` 200ms/180ms/200ms, `none` 0ms).
 */
object CatbirdMotionSpecs {
    /** Composable accessor for Material 3 Expressive slow effects spec. */
    @Composable
    fun <T> effectsSlow(): FiniteAnimationSpec<T> =
        if (LocalAccessibilityPreferences.current.reduceMotion) {
            specFor(CatbirdMotionIntent.ENTER, reduceMotion = true)
        } else {
            MaterialTheme.motionScheme.slowEffectsSpec()
        }

    /** Short impulse beat for companion squash/stretch/wiggle micro-choreography. */
    fun <T> impulse(durationMillis: Int): TweenSpec<T> =
        tween(
            durationMillis = durationMillis,
            easing = FastOutSlowInEasing,
        )

    /**
     * Repeating ambient oscillation (typing indicator dots, companion breathing).
     * Callers must bypass this transition and render a static state when Reduce Motion is active.
     */
    fun <T> ambientPulse(
        durationMillis: Int,
        delayMillis: Int = 0,
    ): InfiniteRepeatableSpec<T> =
        infiniteRepeatable(
            animation =
                tween(
                    durationMillis = durationMillis,
                    delayMillis = delayMillis,
                    easing = FastOutSlowInEasing,
                ),
            repeatMode = RepeatMode.Reverse,
        )

    fun <T> specFor(
        intent: CatbirdMotionIntent,
        reduceMotion: Boolean,
    ): FiniteAnimationSpec<T> =
        if (reduceMotion) {
            reducedSpecFor(intent)
        } else {
            normalSpecFor(intent)
        }

    @Composable
    fun <T> specFor(intent: CatbirdMotionIntent): FiniteAnimationSpec<T> =
        specFor(intent = intent, reduceMotion = LocalAccessibilityPreferences.current.reduceMotion)

    private fun <T> normalSpecFor(intent: CatbirdMotionIntent): FiniteAnimationSpec<T> =
        when (intent) {
            CatbirdMotionIntent.INSTANT -> CatbirdMotion.instant()
            CatbirdMotionIntent.ENTER -> CatbirdMotion.enter()
            CatbirdMotionIntent.EXIT -> CatbirdMotion.exit()
            CatbirdMotionIntent.EMPHASIS -> CatbirdMotion.emphasis()
            CatbirdMotionIntent.GESTURE -> CatbirdMotion.gesture()
        }

    private fun <T> reducedSpecFor(intent: CatbirdMotionIntent): FiniteAnimationSpec<T> =
        when (intent) {
            CatbirdMotionIntent.INSTANT ->
                tween(
                    durationMillis = CatbirdDurations.REDUCE_MOTION_INSTANT,
                    easing = LinearEasing,
                )
            CatbirdMotionIntent.ENTER ->
                tween(
                    durationMillis = CatbirdDurations.REDUCE_MOTION_ENTER,
                    easing = LinearEasing,
                )
            CatbirdMotionIntent.EXIT ->
                tween(
                    durationMillis = CatbirdDurations.REDUCE_MOTION_EXIT,
                    easing = LinearEasing,
                )
            CatbirdMotionIntent.EMPHASIS ->
                tween(
                    durationMillis = CatbirdDurations.REDUCE_MOTION_EMPHASIS,
                    easing = LinearEasing,
                )
            CatbirdMotionIntent.GESTURE -> snap()
        }
}

val ChatSendSpring = CatbirdMotion.emphasis<Float>()
val NavTransitionSpring = CatbirdMotion.enter<Float>()
val EmphasisSpring = CatbirdMotion.emphasis<Float>()

object CatbirdDurations {
    const val INSTANT = 120
    const val EXIT = 220
    const val SHORT = INSTANT
    const val MEDIUM = EXIT
    const val LONG = 500
    const val TYPING_PULSE = 600
    const val TYPING_STAGGER = 200
    const val REDUCE_MOTION_INSTANT = 150
    const val REDUCE_MOTION_ENTER = 200
    const val REDUCE_MOTION_EXIT = 180
    const val REDUCE_MOTION_EMPHASIS = 200
    const val REDUCE_MOTION_GESTURE = 0
}

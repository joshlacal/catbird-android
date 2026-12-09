package blue.catbird.theme

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable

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
 * Reduce Motion aware intent resolver implementing the explicit fallbacks from
 * `docs/brand/tokens/Motion.pkl` v0.2.1 (`crossfade` 150ms, `linear` 200ms/180ms/200ms, `none` 0ms).
 */
object CatbirdMotionSpecs {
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

/**
 * Concrete [MotionScheme] implementation bridging Catbird brand motion
 * into the Jetpack Compose Material 3 Expressive motion system.
 */
object CatbirdExpressiveMotionScheme : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = CatbirdMotion.enter()

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = CatbirdMotion.interactive()

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = 200f)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1.0f, stiffness = 1600f)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1.0f, stiffness = 3800f)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 1.0f, stiffness = 800f)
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
    const val REDUCE_MOTION_INSTANT = 150
    const val REDUCE_MOTION_ENTER = 200
    const val REDUCE_MOTION_EXIT = 180
    const val REDUCE_MOTION_EMPHASIS = 200
    const val REDUCE_MOTION_GESTURE = 0
}

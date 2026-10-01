package blue.catbird.theme

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

/** Native Compose bindings for the motion intents in the Catbird brand spec.
 * Compose animation specs automatically respect the system animator scale,
 * including completing immediately when animations are disabled. */
object CatbirdMotion {
    fun <T> instant() = tween<T>(
        durationMillis = CatbirdDurations.INSTANT,
        easing = FastOutLinearInEasing,
    )

    fun <T> enter(): SpringSpec<T> = spring(
        dampingRatio = 0.75f,
        stiffness = 400f,
    )

    fun <T> exit() = tween<T>(
        durationMillis = CatbirdDurations.EXIT,
        easing = FastOutLinearInEasing,
    )

    fun <T> emphasis(): SpringSpec<T> = spring(
        dampingRatio = 0.32f,
        stiffness = 250f,
    )

    fun <T> gesture(): SpringSpec<T> = spring(
        dampingRatio = 0.82f,
        stiffness = 600f,
    )

    /** Interactive spatial spring spec: snappy touch feedback for buttons and cards. */
    fun <T> interactive(): SpringSpec<T> = spring(
        dampingRatio = 0.6f,
        stiffness = 800f,
    )

    /** Composable accessor for Material 3 Expressive fast spatial spring. */
    @Composable
    fun <T> spatialFast(): FiniteAnimationSpec<T> =
        MaterialTheme.motionScheme.fastSpatialSpec()

    /** Composable accessor for Material 3 Expressive default spatial spring. */
    @Composable
    fun <T> spatialDefault(): FiniteAnimationSpec<T> =
        MaterialTheme.motionScheme.defaultSpatialSpec()

    /** Composable accessor for Material 3 Expressive slow spatial spring. */
    @Composable
    fun <T> spatialSlow(): FiniteAnimationSpec<T> =
        MaterialTheme.motionScheme.slowSpatialSpec()

    /** Composable accessor for Material 3 Expressive fast effects spec. */
    @Composable
    fun <T> effectsFast(): FiniteAnimationSpec<T> =
        MaterialTheme.motionScheme.fastEffectsSpec()

    /** Composable accessor for Material 3 Expressive default effects spec. */
    @Composable
    fun <T> effectsDefault(): FiniteAnimationSpec<T> =
        MaterialTheme.motionScheme.defaultEffectsSpec()
}

/**
 * Interface contract representing Material 3 Expressive motion tokens.
 */
interface MotionScheme {
    fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T>
    fun <T> fastSpatialSpec(): FiniteAnimationSpec<T>
    fun <T> slowSpatialSpec(): FiniteAnimationSpec<T>
    fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T>
    fun <T> fastEffectsSpec(): FiniteAnimationSpec<T>
    fun <T> slowEffectsSpec(): FiniteAnimationSpec<T>
}

/**
 * Concrete [MotionScheme] implementation bridging Catbird brand motion
 * into the Jetpack Compose Material 3 Expressive motion system.
 */
object CatbirdExpressiveMotionScheme : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
        CatbirdMotion.enter()

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        CatbirdMotion.interactive()

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.8f, stiffness = 200f)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 1.0f, stiffness = 1600f)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 1.0f, stiffness = 3800f)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 1.0f, stiffness = 800f)
}

val LocalMotionScheme = staticCompositionLocalOf<MotionScheme> { CatbirdExpressiveMotionScheme }

/**
 * Accessor for the active [MotionScheme] from [MaterialTheme].
 */
val MaterialTheme.motionScheme: MotionScheme
    @Composable
    @ReadOnlyComposable
    get() = LocalMotionScheme.current

val ChatSendSpring = CatbirdMotion.emphasis<Float>()
val NavTransitionSpring = CatbirdMotion.enter<Float>()
val EmphasisSpring = CatbirdMotion.emphasis<Float>()

object CatbirdDurations {
    const val INSTANT = 120
    const val EXIT = 220
    const val SHORT = INSTANT
    const val MEDIUM = EXIT
    const val LONG = 500
}

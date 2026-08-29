package blue.catbird.theme

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/** Native Compose bindings for the motion intents in the Catbird brand spec.
 * Compose animation specs automatically respect the system animator scale,
 * including completing immediately when animations are disabled. */
object CatbirdMotion {
    fun <T> instant() = tween<T>(
        durationMillis = CatbirdDurations.INSTANT,
        easing = FastOutLinearInEasing,
    )

    fun <T> enter() = spring<T>(
        dampingRatio = 0.75f,
        stiffness = 400f,
    )

    fun <T> exit() = tween<T>(
        durationMillis = CatbirdDurations.EXIT,
        easing = FastOutLinearInEasing,
    )

    fun <T> emphasis() = spring<T>(
        dampingRatio = 0.32f,
        stiffness = 250f,
    )

    fun <T> gesture() = spring<T>(
        dampingRatio = 0.82f,
        stiffness = 600f,
    )
}

val ChatSendSpring = CatbirdMotion.emphasis<Float>()
val NavTransitionSpring = CatbirdMotion.enter<Float>()

object CatbirdDurations {
    const val INSTANT = 120
    const val EXIT = 220
    const val SHORT = INSTANT
    const val MEDIUM = EXIT
    const val LONG = 500
}

package blue.catbird.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring

// Chat message send — bouncy spring
val ChatSendSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMedium,
)

// Navigation transitions — standard spring
val NavTransitionSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

// Durations for non-spring animations
object CatbirdDurations {
    const val SHORT = 150
    const val MEDIUM = 300
    const val LONG = 500
}

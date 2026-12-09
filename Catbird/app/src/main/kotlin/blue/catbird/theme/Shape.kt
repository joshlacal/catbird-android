package blue.catbird.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Canonical Catbird squircle corner radius scale (docs/brand/tokens/Radius.pkl v0.2.1):
 * `xs 4 / sm 8 / md 12 / lg 16 / xl 24 / pill` (`full` alias for `pill`).
 */
object CatbirdRadius {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 24.dp
    val pill: Dp = 9999.dp
    val full: Dp = pill
}

/**
 * Compose [RoundedCornerShape] bindings for [CatbirdRadius] matching the Catbird
 * continuous squircle corner scale (`xs / sm / md / lg / xl / pill`).
 */
object CatbirdCornerShapes {
    val xs = RoundedCornerShape(CatbirdRadius.xs)
    val sm = RoundedCornerShape(CatbirdRadius.sm)
    val md = RoundedCornerShape(CatbirdRadius.md)
    val lg = RoundedCornerShape(CatbirdRadius.lg)
    val xl = RoundedCornerShape(CatbirdRadius.xl)
    val pill = CircleShape
    val full = pill
}

/** Material 3 Expressive [Shapes] table bound into [CatbirdTheme]. */
val CatbirdShapes =
    Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(32.dp),
    )

// Chat bubble shapes — asymmetric tail cut to radius.xs (4dp) with radius.lg (16dp)
// primary corners per docs/brand/08-components/chat-bubble.md.
val SentBubbleShape =
    RoundedCornerShape(
        topStart = CatbirdRadius.lg,
        topEnd = CatbirdRadius.lg,
        bottomStart = CatbirdRadius.lg,
        bottomEnd = CatbirdRadius.xs,
    )
val ReceivedBubbleShape =
    RoundedCornerShape(
        topStart = CatbirdRadius.lg,
        topEnd = CatbirdRadius.lg,
        bottomStart = CatbirdRadius.xs,
        bottomEnd = CatbirdRadius.lg,
    )

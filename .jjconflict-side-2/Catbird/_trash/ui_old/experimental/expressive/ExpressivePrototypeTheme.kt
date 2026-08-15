package blue.catbird.ui.experimental.expressive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdThemePreview

@Immutable
internal data class ExpressivePrototypeTokens(
    val heroFrom: Color,
    val heroTo: Color,
    val signal: Color,
    val signalMuted: Color,
    val editorial: Color,
    val quietSurface: Color,
    val focusRing: Color,
    val heroCorner: Dp = 32.dp,
    val panelCorner: Dp = 28.dp,
    val railCorner: Dp = 22.dp,
    val roomyGap: Dp = 28.dp,
    val sectionGap: Dp = 20.dp,
    val compactGap: Dp = 12.dp,
    val quickMotionMs: Int = 180,
    val standardMotionMs: Int = 320,
)

private val LightExpressivePrototypeTokens = ExpressivePrototypeTokens(
    heroFrom = Color(0xFF8ED0FF),
    heroTo = Color(0xFFE2D9FF),
    signal = Color(0xFF0A6FE0),
    signalMuted = Color(0xFFDCEBFF),
    editorial = Color(0xFFFFC857),
    quietSurface = Color(0xFFF4F2FF),
    focusRing = Color(0xFF7856FF),
)

private val DarkExpressivePrototypeTokens = ExpressivePrototypeTokens(
    heroFrom = Color(0xFF174D7C),
    heroTo = Color(0xFF35235C),
    signal = Color(0xFF8BC5FF),
    signalMuted = Color(0xFF17324D),
    editorial = Color(0xFFFFD37C),
    quietSurface = Color(0xFF1D1E33),
    focusRing = Color(0xFFC8B6FF),
)

private val LocalExpressivePrototypeTokens =
    staticCompositionLocalOf { LightExpressivePrototypeTokens }

internal object ExpressivePrototypeTheme {
    val tokens: ExpressivePrototypeTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalExpressivePrototypeTokens.current
}

@Composable
internal fun ExpressivePrototypePreviewTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    CatbirdThemePreview(darkTheme = darkTheme) {
        CompositionLocalProvider(
            LocalExpressivePrototypeTokens provides if (darkTheme) {
                DarkExpressivePrototypeTokens
            } else {
                LightExpressivePrototypeTokens
            },
            content = content,
        )
    }
}

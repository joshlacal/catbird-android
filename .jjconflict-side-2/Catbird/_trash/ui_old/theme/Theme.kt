package blue.catbird.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// ---------------------------------------------------------------------------
// Material 3 color schemes
// ---------------------------------------------------------------------------

/** Light color scheme for Catbird with Bluesky blue branding. */
private val LightColorScheme = lightColorScheme(
    primary = CatbirdBlue,
    onPrimary = Color.White,
    primaryContainer = CatbirdBlueLight,
    onPrimaryContainer = LightOnBackground,

    secondary = SecondaryBlue,
    onSecondary = Color.White,
    secondaryContainer = SecondaryBlueLight,
    onSecondaryContainer = LightOnBackground,

    tertiary = TertiaryPurple,
    onTertiary = Color.White,
    tertiaryContainer = TertiaryPurpleLight,
    onTertiaryContainer = LightOnBackground,

    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,

    background = LightBackground,
    onBackground = LightOnBackground,

    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,

    surfaceContainerLowest = LightSurfaceContainerLowest,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,

    outline = LightOutline,
    outlineVariant = LightOutlineVariant,

    scrim = ScrimLight,

    inverseSurface = DarkSurface,
    inverseOnSurface = DarkOnSurface,
    inversePrimary = CatbirdBlueLight,

    surfaceTint = CatbirdBlue,
)

/** Dark color scheme for Catbird with Bluesky blue branding. */
private val DarkColorScheme = darkColorScheme(
    primary = CatbirdBlueLight,
    onPrimary = DarkBackground,
    primaryContainer = CatbirdBlueDark,
    onPrimaryContainer = DarkOnBackground,

    secondary = SecondaryBlueLight,
    onSecondary = DarkBackground,
    secondaryContainer = SecondaryBlueDark,
    onSecondaryContainer = DarkOnBackground,

    tertiary = TertiaryPurpleLight,
    onTertiary = DarkBackground,
    tertiaryContainer = TertiaryPurpleDark,
    onTertiaryContainer = DarkOnBackground,

    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,

    background = DarkBackground,
    onBackground = DarkOnBackground,

    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,

    surfaceContainerLowest = DarkSurfaceContainerLowest,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    surfaceContainerHighest = DarkSurfaceContainerHighest,

    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,

    scrim = ScrimDark,

    inverseSurface = LightSurface,
    inverseOnSurface = LightOnSurface,
    inversePrimary = CatbirdBlueDark,

    surfaceTint = CatbirdBlueLight,
)

// ---------------------------------------------------------------------------
// CatbirdTheme
// ---------------------------------------------------------------------------

/**
 * Catbird Material 3 theme.
 *
 * Features:
 * - Light and dark color schemes with Catbird / Bluesky branding
 * - Dynamic color on Android 12+ (optional)
 * - Extended semantic colors (success, warning, info) via [CatbirdTheme.extendedColors]
 * - Edge-to-edge system bar configuration
 * - Material 3 typography and shapes
 *
 * @param darkTheme Whether to use dark theme (defaults to system preference)
 * @param dynamicColor Whether to use dynamic color (Android 12+). Defaults to true.
 * @param content The composable content to theme
 */
@Composable
fun CatbirdTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    val spacing = CatbirdSpacing()
    val elevation = CatbirdElevation()
    val motion = CatbirdMotion()

    // Configure system bars for edge-to-edge
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()

            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(
        LocalCatbirdColors provides extendedColors,
        LocalCatbirdSpacing provides spacing,
        LocalCatbirdElevation provides elevation,
        LocalCatbirdMotion provides motion,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CatbirdTypography,
            shapes = CatbirdShapes,
            content = content,
        )
    }
}

/**
 * Accessor object for Catbird-specific design tokens.
 *
 * Usage:
 * ```
 * val success = CatbirdTheme.extendedColors.success
 * ```
 */
object CatbirdTheme {
    /** Extended semantic colors not covered by [MaterialTheme.colorScheme]. */
    val extendedColors: CatbirdExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalCatbirdColors.current

    val spacing: CatbirdSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalCatbirdSpacing.current

    val elevation: CatbirdElevation
        @Composable
        @ReadOnlyComposable
        get() = LocalCatbirdElevation.current

    val motion: CatbirdMotion
        @Composable
        @ReadOnlyComposable
        get() = LocalCatbirdMotion.current
}

/**
 * Preview theme for composable previews.
 * Always uses Catbird brand colors (not dynamic) for consistent previews.
 */
@Composable
fun CatbirdThemePreview(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(
        LocalCatbirdColors provides extendedColors,
        LocalCatbirdSpacing provides CatbirdSpacing(),
        LocalCatbirdElevation provides CatbirdElevation(),
        LocalCatbirdMotion provides CatbirdMotion(),
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            typography = CatbirdTypography,
            shapes = CatbirdShapes,
            content = content,
        )
    }
}

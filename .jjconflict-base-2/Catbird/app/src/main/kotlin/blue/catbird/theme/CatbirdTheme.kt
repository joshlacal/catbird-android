package blue.catbird.theme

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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import blue.catbird.brand.BrandConstants

val LocalDarkThemeMode = staticCompositionLocalOf { DarkThemeMode.Dim }
val LocalAccentColor = staticCompositionLocalOf { AccentColor.Catbird }

/** Mode-adaptive accent color for inline text (links, @mentions, hashtags,
 *  unread indicators). Reads the current AccentColor palette and picks
 *  `text` or `textDark` based on the rendered surface's luminance. */
@Composable
@ReadOnlyComposable
fun accentTextColor(): Color {
    val palette = LocalAccentColor.current
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    return if (isLight) palette.text else palette.textDark
}

private val CatbirdDarkScheme = darkColorScheme(
    primary = BrandConstants.CatbirdAccentDark,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF004787),
    onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = Color(0xFFBBC7DB),
    surface = DimSurface,
    background = DimBackground,
    surfaceContainerLowest = DimBackground,
    surfaceContainerLow = DimSurface,
    surfaceContainer = DimSurfaceContainer,
    surfaceContainerHigh = DimSurfaceContainerHigh,
    surfaceContainerHighest = DimSurfaceContainerHigh,
)

private val CatbirdLightScheme = lightColorScheme(
    primary = BrandConstants.CatbirdAccentLight,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD1E4FF),
    onPrimaryContainer = Color(0xFF001D36),
)

@Composable
fun CatbirdTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    darkThemeMode: DarkThemeMode = DarkThemeMode.Dim,
    accentColor: AccentColor = AccentColor.Catbird,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> CatbirdDarkScheme
        else -> CatbirdLightScheme
    }.let { scheme ->
        // Apply dark theme mode surface overrides
        if (darkTheme && darkThemeMode == DarkThemeMode.TrueBlack) {
            scheme.copy(
                surface = TrueBlackSurface,
                background = TrueBlackBackground,
                surfaceContainerLowest = TrueBlackBackground,
                surfaceContainerLow = TrueBlackSurface,
                surfaceContainer = TrueBlackSurfaceContainer,
                surfaceContainerHigh = TrueBlackSurfaceContainerHigh,
                surfaceContainerHighest = TrueBlackSurfaceContainerHigh,
            )
        } else {
            scheme
        }
    }

    CompositionLocalProvider(
        LocalDarkThemeMode provides darkThemeMode,
        LocalAccentColor provides accentColor,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CatbirdTypography,
            shapes = CatbirdShapes,
            content = content,
        )
    }
}

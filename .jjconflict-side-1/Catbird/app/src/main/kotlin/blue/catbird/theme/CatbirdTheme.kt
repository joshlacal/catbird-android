package blue.catbird.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.graphics.lerp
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

val CatbirdDarkScheme: ColorScheme = darkColorScheme(
    primary = BrandConstants.CatbirdAccentDark,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF004787),
    onPrimaryContainer = Color(0xFFD1E4FF),
    inversePrimary = BrandConstants.CatbirdAccentLight,
    secondary = Color(0xFFBBC7DB),
    onSecondary = Color(0xFF253140),
    secondaryContainer = Color(0xFF3B4858),
    onSecondaryContainer = Color(0xFFD7E3F8),
    tertiary = Color(0xFFD6BEE4),
    onTertiary = Color(0xFF3B2948),
    tertiaryContainer = Color(0xFF523F5F),
    onTertiaryContainer = Color(0xFFF2DAFF),
    background = DimBackground,
    onBackground = DimOnSurface,
    surface = DimSurface,
    onSurface = DimOnSurface,
    surfaceVariant = DimSurfaceContainerHigh,
    onSurfaceVariant = DimOnSurfaceVariant,
    surfaceTint = BrandConstants.CatbirdAccentDark,
    inverseSurface = Color(0xFFE5E5EB),
    inverseOnSurface = Color(0xFF111318),
    error = BrandConstants.Danger,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = DimOutline,
    outlineVariant = DimOutlineVariant,
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF363942),
    surfaceDim = DimBackground,
    surfaceContainer = DimSurfaceContainer,
    surfaceContainerHigh = DimSurfaceContainerHigh,
    surfaceContainerHighest = DimSurfaceContainerHighest,
    surfaceContainerLow = DimSurfaceContainerLow,
    surfaceContainerLowest = DimSurfaceContainerLowest,
)

val TrueBlackScheme: ColorScheme = darkColorScheme(
    primary = BrandConstants.CatbirdAccentDark,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF004787),
    onPrimaryContainer = Color(0xFFD1E4FF),
    inversePrimary = BrandConstants.CatbirdAccentLight,
    secondary = Color(0xFFBBC7DB),
    onSecondary = Color(0xFF253140),
    secondaryContainer = Color(0xFF1E2228),
    onSecondaryContainer = Color(0xFFD7E3F8),
    tertiary = Color(0xFFD6BEE4),
    onTertiary = Color(0xFF3B2948),
    tertiaryContainer = Color(0xFF2A2035),
    onTertiaryContainer = Color(0xFFF2DAFF),
    background = TrueBlackBackground,
    onBackground = TrueBlackOnSurface,
    surface = TrueBlackSurface,
    onSurface = TrueBlackOnSurface,
    surfaceVariant = TrueBlackSurfaceContainerHigh,
    onSurfaceVariant = TrueBlackOnSurfaceVariant,
    surfaceTint = BrandConstants.CatbirdAccentDark,
    inverseSurface = Color(0xFFF5F5F7),
    inverseOnSurface = Color(0xFF0A0A0A),
    error = BrandConstants.Danger,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = TrueBlackOutline,
    outlineVariant = TrueBlackOutlineVariant,
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF202020),
    surfaceDim = TrueBlackBackground,
    surfaceContainer = TrueBlackSurfaceContainer,
    surfaceContainerHigh = TrueBlackSurfaceContainerHigh,
    surfaceContainerHighest = TrueBlackSurfaceContainerHighest,
    surfaceContainerLow = TrueBlackSurfaceContainerLow,
    surfaceContainerLowest = TrueBlackSurfaceContainerLowest,
)

val CatbirdLightScheme: ColorScheme = lightColorScheme(
    primary = BrandConstants.CatbirdAccentLight,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD1E4FF),
    onPrimaryContainer = Color(0xFF001D36),
    inversePrimary = BrandConstants.CatbirdAccentDark,
    secondary = Color(0xFF535F70),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD7E3F8),
    onSecondaryContainer = Color(0xFF101C2B),
    tertiary = Color(0xFF6B5778),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF2DAFF),
    onTertiaryContainer = Color(0xFF251432),
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceContainerHighest,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceTint = BrandConstants.CatbirdAccentLight,
    inverseSurface = Color(0xFF1D1F26),
    inverseOnSurface = Color(0xFFE6E6EC),
    error = BrandConstants.Danger,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    scrim = Color(0xFF000000),
    surfaceBright = LightSurface,
    surfaceDim = Color(0xFFD9D9E0),
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainerLowest = LightSurfaceContainerLowest,
)

private fun ColorScheme.withAccent(accent: AccentColor, darkTheme: Boolean): ColorScheme {
    if (accent == AccentColor.Catbird) return this
    return if (darkTheme) {
        copy(
            primary = accent.dark,
            onPrimary = Color(0xFFFFFFFF),
            inversePrimary = accent.seed,
            primaryContainer = lerp(surfaceContainer, accent.dark, 0.30f),
            onPrimaryContainer = accent.textDark,
            secondary = accent.textDark,
            onSecondary = Color(0xFF111318),
            secondaryContainer = lerp(surfaceContainerHigh, accent.dark, 0.34f),
            onSecondaryContainer = accent.textDark,
            surfaceTint = accent.dark,
        )
    } else {
        copy(
            primary = accent.seed,
            onPrimary = Color(0xFFFFFFFF),
            inversePrimary = accent.dark,
            primaryContainer = lerp(surfaceContainerLow, accent.seed, 0.18f),
            onPrimaryContainer = accent.text,
            secondary = accent.text,
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = lerp(surfaceContainerLow, accent.seed, 0.22f),
            onSecondaryContainer = accent.text,
            surfaceTint = accent.seed,
        )
    }
}

@Composable
fun CatbirdTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    darkThemeMode: DarkThemeMode = DarkThemeMode.Dim,
    accentColor: AccentColor = AccentColor.Catbird,
    dynamicColor: Boolean = true,
    useEditorialTypography: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            val base = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (darkTheme && darkThemeMode == DarkThemeMode.TrueBlack) {
                base.copy(
                    surface = TrueBlackSurface,
                    onSurface = TrueBlackOnSurface,
                    surfaceVariant = TrueBlackSurfaceContainerHigh,
                    onSurfaceVariant = TrueBlackOnSurfaceVariant,
                    background = TrueBlackBackground,
                    onBackground = TrueBlackOnSurface,
                    surfaceContainerLowest = TrueBlackSurfaceContainerLowest,
                    surfaceContainerLow = TrueBlackSurfaceContainerLow,
                    surfaceContainer = TrueBlackSurfaceContainer,
                    surfaceContainerHigh = TrueBlackSurfaceContainerHigh,
                    surfaceContainerHighest = TrueBlackSurfaceContainerHighest,
                    outline = TrueBlackOutline,
                    outlineVariant = TrueBlackOutlineVariant,
                )
            } else {
                base
            }
        }
        darkTheme -> {
            val base = if (darkThemeMode == DarkThemeMode.TrueBlack) TrueBlackScheme else CatbirdDarkScheme
            base.withAccent(accentColor, darkTheme = true)
        }
        else -> CatbirdLightScheme.withAccent(accentColor, darkTheme = false)
    }

    val typography = if (useEditorialTypography) CatbirdEditorialTypography else CatbirdTypography

    CompositionLocalProvider(
        LocalDarkThemeMode provides darkThemeMode,
        LocalAccentColor provides accentColor,
        LocalMotionScheme provides CatbirdExpressiveMotionScheme,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = CatbirdShapes,
            content = content,
        )
    }
}

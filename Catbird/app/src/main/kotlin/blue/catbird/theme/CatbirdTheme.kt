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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val LocalDarkThemeMode = staticCompositionLocalOf { DarkThemeMode.Dim }
val LocalAccentColor = staticCompositionLocalOf { AccentColor.Catbird }

private val BlueSkyDarkScheme = darkColorScheme(
    primary = Color(0xFF7FB8FF),
    onPrimary = Color(0xFF003060),
    primaryContainer = Color(0xFF004787),
    onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = Color(0xFFBBC7DB),
    surface = DimSurface,
    background = DimBackground,
    surfaceContainer = DimSurfaceContainer,
    surfaceContainerHigh = DimSurfaceContainerHigh,
)

private val BlueSkyLightScheme = lightColorScheme(
    primary = Color(0xFF3B82F6),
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
        darkTheme -> BlueSkyDarkScheme
        else -> BlueSkyLightScheme
    }.let { scheme ->
        // Apply dark theme mode surface overrides
        if (darkTheme && darkThemeMode == DarkThemeMode.TrueBlack) {
            scheme.copy(
                surface = TrueBlackSurface,
                background = TrueBlackBackground,
                surfaceContainer = TrueBlackSurfaceContainer,
                surfaceContainerHigh = TrueBlackSurfaceContainerHigh,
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

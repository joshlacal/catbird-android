package blue.catbird.theme

import android.app.UiModeManager
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.brand.BrandConstants
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.UiPreferences
import blue.catbird.ui.delight.BirdSpriteDrawables
import blue.catbird.ui.delight.LocalBirdSpriteDrawables
import blue.catbird.ui.delight.LocalCatbirdFeedback
import blue.catbird.ui.delight.LocalReduceMotionOverride
import blue.catbird.ui.delight.rememberCatbirdFeedback
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@Immutable
data class AccessibilityPreferences(
    val largeAltBadgeEnabled: Boolean = false,
    val hapticsDisabled: Boolean = false,
    val reduceMotion: Boolean = false,
    val interfaceSoundsEnabled: Boolean = true,
    val systemReduceMotion: Boolean = false,
    val systemContrast: Float = 0f,
)

/**
 * Mode-indexed border tokens from `docs/brand/tokens/Color.pkl` v0.2.1.
 * [subtle] draws decorative hairlines/cards; [prominent] draws high-contrast
 * control boundaries and True Black opaque panel borders.
 */
@Immutable
data class CatbirdBorders(
    val subtle: Color,
    val prominent: Color,
)

val LightCatbirdBorders =
    CatbirdBorders(
        subtle = BrandConstants.BorderLightSubtle,
        prominent = BrandConstants.BorderLightProminent,
    )

val DimCatbirdBorders =
    CatbirdBorders(
        subtle = BrandConstants.BorderDimSubtle,
        prominent = BrandConstants.BorderDimProminent,
    )

val TrueBlackCatbirdBorders =
    CatbirdBorders(
        subtle = BrandConstants.BorderTrueBlackSubtle,
        prominent = BrandConstants.BorderTrueBlackProminent,
    )

/**
 * Android Material 3 tonal-elevation surface binding for a Catbird material token
 * (`docs/brand/tokens/Material.pkl` v0.2.1).
 *
 * On Light and Dim modes, surfaces use M3 tonal elevation (`1dp / 3dp / 6dp`) over
 * `surfaceContainerLow / surfaceContainerHigh / surfaceContainerHighest`. On True Black
 * (OLED), [tonalElevation] drops to `0dp`, [isOpaqueFallback] is `true`, and [borderColor]
 * promotes to [CatbirdBorders.prominent] so panels separate cleanly without milky haze.
 */
@Immutable
data class CatbirdMaterialSurface(
    val containerColor: Color,
    val tonalElevation: Dp,
    val borderColor: Color,
    val isOpaqueFallback: Boolean,
) {
    fun borderStroke(width: Dp = 1.dp): BorderStroke = BorderStroke(width, borderColor)
}

@Immutable
data class CatbirdMaterials(
    val glassSubtle: CatbirdMaterialSurface,
    val glassRegular: CatbirdMaterialSurface,
    val glassStrong: CatbirdMaterialSurface,
)

fun catbirdBordersFor(
    darkTheme: Boolean,
    darkThemeMode: DarkThemeMode = DarkThemeMode.Dim,
): CatbirdBorders =
    when {
        !darkTheme -> LightCatbirdBorders
        darkThemeMode == DarkThemeMode.TrueBlack -> TrueBlackCatbirdBorders
        else -> DimCatbirdBorders
    }

fun catbirdMaterialsFor(
    colorScheme: ColorScheme,
    borders: CatbirdBorders,
    isTrueBlack: Boolean,
    isHighContrast: Boolean = false,
): CatbirdMaterials {
    val useOpaqueBorder = isTrueBlack || isHighContrast
    val borderColor = if (useOpaqueBorder) borders.prominent else borders.subtle
    return CatbirdMaterials(
        glassSubtle =
            CatbirdMaterialSurface(
                containerColor = colorScheme.surfaceContainerLow,
                tonalElevation = if (isTrueBlack) 0.dp else 1.dp,
                borderColor = borderColor,
                isOpaqueFallback = useOpaqueBorder,
            ),
        glassRegular =
            CatbirdMaterialSurface(
                containerColor = colorScheme.surfaceContainerHigh,
                tonalElevation = if (isTrueBlack) 0.dp else 3.dp,
                borderColor = borderColor,
                isOpaqueFallback = useOpaqueBorder,
            ),
        glassStrong =
            CatbirdMaterialSurface(
                containerColor = colorScheme.surfaceContainerHighest,
                tonalElevation = if (isTrueBlack) 0.dp else 6.dp,
                borderColor = borderColor,
                isOpaqueFallback = useOpaqueBorder,
            ),
    )
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CatbirdUiPreferencesEntryPoint {
    fun settingsRepository(): SettingsRepository
}

private object NoOpHapticFeedback : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

private fun isSystemReduceMotionEnabled(context: Context): Boolean =
    runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)

@Composable
private fun rememberSystemReduceMotion(context: Context): Boolean {
    var reduceMotion by remember(context) { mutableStateOf(isSystemReduceMotionEnabled(context)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    reduceMotion = isSystemReduceMotionEnabled(context)
                }
            }
        val registered =
            runCatching {
                resolver.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                    false,
                    observer,
                )
            }.isSuccess
        reduceMotion = isSystemReduceMotionEnabled(context)
        onDispose {
            if (registered) {
                runCatching { resolver.unregisterContentObserver(observer) }
            }
        }
    }
    return reduceMotion
}

@RequiresApi(34)
@Composable
private fun rememberSystemContrast(context: Context): Float {
    val manager = remember(context) { context.getSystemService(UiModeManager::class.java) }
    var contrast by remember(manager) { mutableStateOf(manager?.contrast ?: 0f) }
    DisposableEffect(manager, context) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        manager?.addContrastChangeListener(context.mainExecutor, listener)
        contrast = manager?.contrast ?: 0f
        onDispose { manager?.removeContrastChangeListener(listener) }
    }
    return contrast
}

val LocalDarkThemeMode = staticCompositionLocalOf { DarkThemeMode.Dim }
val LocalAccentColor = staticCompositionLocalOf { AccentColor.Catbird }
val LocalAccessibilityPreferences = staticCompositionLocalOf { AccessibilityPreferences() }
val LocalUiPreferences = staticCompositionLocalOf { UiPreferences() }
val LocalCatbirdBorders = staticCompositionLocalOf { LightCatbirdBorders }
val LocalCatbirdMaterials =
    staticCompositionLocalOf {
        catbirdMaterialsFor(CatbirdLightScheme, LightCatbirdBorders, isTrueBlack = false)
    }

/** Convenience composable accessors for Catbird brand theme extensions. */
object CatbirdThemeTokens {
    val borders: CatbirdBorders
        @Composable
        @ReadOnlyComposable
        get() = LocalCatbirdBorders.current

    val materials: CatbirdMaterials
        @Composable
        @ReadOnlyComposable
        get() = LocalCatbirdMaterials.current

    val semanticColors: CatbirdSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalCatbirdSemanticColors.current

    val accentColor: AccentColor
        @Composable
        @ReadOnlyComposable
        get() = LocalAccentColor.current

    val darkThemeMode: DarkThemeMode
        @Composable
        @ReadOnlyComposable
        get() = LocalDarkThemeMode.current
}

private val LocalLinkColor = staticCompositionLocalOf { BrandConstants.CatbirdAccentText }

@Composable
@ReadOnlyComposable
fun accentTextColor(): Color = LocalLinkColor.current

/** Keep the chosen hue while meeting body-text contrast on the current surface. */
private fun readableAccent(
    accent: Color,
    surface: Color,
    ink: Color,
    minimum: Double = 4.5,
): Color {
    val background = surface.luminance()

    fun contrast(color: Color): Float {
        val foreground = color.luminance()
        return (maxOf(foreground, background) + 0.05f) / (minOf(foreground, background) + 0.05f)
    }
    if (contrast(accent) >= minimum) return accent
    // Ten tonal steps are sufficient here. This runs once per palette change.
    for (step in 1..9) {
        val candidate = lerp(accent, ink, step / 10f)
        if (contrast(candidate) >= minimum) return candidate
    }
    return ink
}

/** Increase foreground contrast while retaining the selected palette and surface tones. */
internal fun ColorScheme.withSystemContrast(contrast: Float): ColorScheme {
    if (contrast <= 0f) return this
    val ink = legibleInk(surface)
    val target = 4.5 + 2.5 * contrast

    fun textColor(color: Color) = readableAccent(color, surface, ink, target)
    val primaryFill = textColor(primary)
    val secondaryFill = textColor(secondary)
    val tertiaryFill = textColor(tertiary)
    val errorFill = textColor(error)
    return copy(
        primary = primaryFill,
        onPrimary = legibleInk(primaryFill),
        secondary = secondaryFill,
        onSecondary = legibleInk(secondaryFill),
        tertiary = tertiaryFill,
        onTertiary = legibleInk(tertiaryFill),
        error = errorFill,
        onError = legibleInk(errorFill),
        onSurface = textColor(onSurface),
        onSurfaceVariant = textColor(onSurfaceVariant),
        outline = readableAccent(outline, surface, ink, 3.0 + contrast),
        outlineVariant = readableAccent(outlineVariant, surface, ink, 3.0),
    )
}

val CatbirdDarkScheme: ColorScheme =
    darkColorScheme(
        primary = BrandConstants.CatbirdAccentDark,
        onPrimary = legibleInk(BrandConstants.CatbirdAccentDark),
        primaryContainer = Color(0xFF004787),
        onPrimaryContainer = Color(0xFFD1E4FF),
        inversePrimary = BrandConstants.CatbirdAccentLight,
        secondary = Color(0xFFFFB79B),
        onSecondary = Color(0xFF511F0E),
        secondaryContainer = Color(0xFF743D26),
        onSecondaryContainer = Color(0xFFFFDDCD),
        tertiary = Color(0xFF8DDCC4),
        onTertiary = Color(0xFF00382B),
        tertiaryContainer = Color(0xFF15503F),
        onTertiaryContainer = Color(0xFFB6F1D9),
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
        onError = legibleInk(BrandConstants.Danger),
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

val TrueBlackScheme: ColorScheme =
    CatbirdDarkScheme.copy(
        background = TrueBlackBackground,
        onBackground = TrueBlackOnSurface,
        surface = TrueBlackSurface,
        onSurface = TrueBlackOnSurface,
        surfaceVariant = TrueBlackSurfaceContainerHigh,
        onSurfaceVariant = TrueBlackOnSurfaceVariant,
        surfaceTint = BrandConstants.CatbirdAccentDark,
        inverseSurface = Color(0xFFF5F5F7),
        inverseOnSurface = Color(0xFF0A0A0A),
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

val CatbirdLightScheme: ColorScheme =
    lightColorScheme(
        primary = BrandConstants.CatbirdAccentText,
        onPrimary = BrandConstants.CatbirdOnAccentLight,
        primaryContainer = Color(0xFFDBE5FF),
        onPrimaryContainer = Color(0xFF001D36),
        inversePrimary = BrandConstants.CatbirdAccentDark,
        secondary = Color(0xFF8D462B),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDDCD),
        onSecondaryContainer = Color(0xFF462013),
        tertiary = Color(0xFF166752),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFB6F1D9),
        onTertiaryContainer = Color(0xFF063B2E),
        background = LightBackground,
        onBackground = LightOnSurface,
        surface = LightSurface,
        onSurface = LightOnSurface,
        surfaceVariant = LightSurfaceContainerHighest,
        onSurfaceVariant = LightOnSurfaceVariant,
        surfaceTint = BrandConstants.CatbirdAccentText,
        inverseSurface = Color(0xFF1D1F26),
        inverseOnSurface = Color(0xFFE6E6EC),
        error = LightCatbirdSemanticColors.danger,
        onError = legibleInk(LightCatbirdSemanticColors.danger),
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

// At this luminance black and white have equal WCAG contrast.
internal fun legibleInk(fill: Color) = if (fill.luminance() > 0.179f) Color.Black else Color.White

internal fun ColorScheme.withAccent(
    accent: AccentColor,
    darkTheme: Boolean,
): ColorScheme {
    if (accent == AccentColor.Catbird) return this
    return if (darkTheme) {
        copy(
            primary = accent.dark,
            onPrimary = legibleInk(accent.dark),
            inversePrimary = accent.seed,
            primaryContainer = lerp(surfaceContainer, accent.dark, 0.30f),
            onPrimaryContainer = onSurface,
            secondary = accent.textDark,
            onSecondary = legibleInk(accent.textDark),
            secondaryContainer = lerp(surfaceContainerHigh, accent.dark, 0.34f),
            onSecondaryContainer = onSurface,
            surfaceTint = accent.dark,
        )
    } else {
        copy(
            primary = accent.text,
            onPrimary = legibleInk(accent.text),
            inversePrimary = accent.dark,
            primaryContainer = lerp(surfaceContainerLow, accent.seed, 0.18f),
            onPrimaryContainer = onSurface,
            secondary = accent.text,
            onSecondary = legibleInk(accent.text),
            secondaryContainer = lerp(surfaceContainerLow, accent.seed, 0.22f),
            onSecondaryContainer = onSurface,
            surfaceTint = accent.text,
        )
    }
}

@Composable
fun CatbirdTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    darkThemeMode: DarkThemeMode = DarkThemeMode.Dim,
    accentColor: AccentColor = AccentColor.Catbird,
    dynamicColor: Boolean = false,
    useEditorialTypography: Boolean = false,
    accessibilityPreferences: AccessibilityPreferences? = null,
    uiPreferences: UiPreferences? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val observedUiPrefs =
        if (uiPreferences == null && accessibilityPreferences == null) {
            val repo =
                remember(context) {
                    runCatching {
                        EntryPointAccessors
                            .fromApplication(
                                context.applicationContext,
                                CatbirdUiPreferencesEntryPoint::class.java,
                            ).settingsRepository()
                    }.getOrNull()
                }
            if (repo != null) {
                val uiPrefsFlow = remember(repo) { repo.observeUiPreferences() }
                val initialUiPrefs = remember(repo) { repo.uiPreferences }
                val collected by uiPrefsFlow.collectAsStateWithLifecycle(initialValue = initialUiPrefs)
                collected
            } else {
                UiPreferences()
            }
        } else {
            uiPreferences ?: UiPreferences(
                largeAltBadgeEnabled = accessibilityPreferences?.largeAltBadgeEnabled == true,
                hapticsDisabled = accessibilityPreferences?.hapticsDisabled == true,
                interfaceSoundsEnabled = accessibilityPreferences?.interfaceSoundsEnabled ?: true,
            )
        }

    val resolvedAccessibility =
        observedUiPrefs.resolveAccessibility(
            systemReduceMotion = rememberSystemReduceMotion(context),
            systemContrast = if (Build.VERSION.SDK_INT >= 34) rememberSystemContrast(context) else 0f,
            inherited = accessibilityPreferences,
            reduceMotionOverride = LocalReduceMotionOverride.current,
        )

    val isTrueBlack = darkTheme && darkThemeMode == DarkThemeMode.TrueBlack
    val baseColorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val base = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                if (isTrueBlack) {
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
                val base = if (isTrueBlack) TrueBlackScheme else CatbirdDarkScheme
                base.withAccent(accentColor, darkTheme = true)
            }
            else -> CatbirdLightScheme.withAccent(accentColor, darkTheme = false)
        }

    val contrast = observedUiPrefs.effectiveContrast(resolvedAccessibility.systemContrast)
    val colorScheme = remember(baseColorScheme, contrast) { baseColorScheme.withSystemContrast(contrast) }

    val effectiveEditorial = useEditorialTypography || (uiPreferences?.fontFamily == AppFontFamily.THEME)
    val typography = if (effectiveEditorial) CatbirdEditorialTypography else SystemTypography

    val linkColor =
        remember(colorScheme, accentColor, dynamicColor, darkTheme, contrast) {
            val accent =
                when {
                    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> colorScheme.primary
                    darkTheme -> accentColor.textDark
                    else -> accentColor.text
                }
            readableAccent(accent, colorScheme.surface, colorScheme.onSurface, 4.5 + 2.5 * contrast.coerceAtLeast(0f))
        }

    val borders =
        remember(darkTheme, darkThemeMode, colorScheme, contrast) {
            if (contrast > 0f) {
                CatbirdBorders(colorScheme.outlineVariant, colorScheme.outline)
            } else {
                catbirdBordersFor(darkTheme = darkTheme, darkThemeMode = darkThemeMode)
            }
        }
    val materials =
        remember(colorScheme, borders, isTrueBlack, contrast) {
            catbirdMaterialsFor(
                colorScheme = colorScheme,
                borders = borders,
                isTrueBlack = isTrueBlack,
                isHighContrast = contrast > 0f,
            )
        }

    val semanticColors = if (darkTheme) DarkCatbirdSemanticColors else LightCatbirdSemanticColors
    val currentHaptic = LocalHapticFeedback.current
    val effectiveHaptic = if (resolvedAccessibility.hapticsDisabled) NoOpHapticFeedback else currentHaptic
    val bundledBirdSprites =
        remember {
            BirdSpriteDrawables(
                rest = R.drawable.bird_companion_rest,
                blink = R.drawable.bird_companion_blink,
                curious = R.drawable.bird_companion_curious,
                thinking = R.drawable.bird_companion_thinking,
                sleepy = R.drawable.bird_companion_sleepy,
                happy = R.drawable.bird_companion_happy,
                chirp = R.drawable.bird_companion_chirp,
            )
        }
    val inheritedBirdSprites = LocalBirdSpriteDrawables.current
    val effectiveBirdSprites =
        if (inheritedBirdSprites.hasAnySprite()) inheritedBirdSprites else bundledBirdSprites
    val catbirdFeedback = rememberCatbirdFeedback()

    CompositionLocalProvider(
        LocalLinkColor provides linkColor,
        LocalDarkThemeMode provides darkThemeMode,
        LocalAccentColor provides accentColor,
        LocalCatbirdBorders provides borders,
        LocalCatbirdMaterials provides materials,
        LocalCatbirdSemanticColors provides semanticColors,
        LocalUiPreferences provides observedUiPrefs,
        LocalAccessibilityPreferences provides resolvedAccessibility,
        LocalHapticFeedback provides effectiveHaptic,
        LocalBirdSpriteDrawables provides effectiveBirdSprites,
        LocalReduceMotionOverride provides resolvedAccessibility.reduceMotion,
        LocalCatbirdFeedback provides catbirdFeedback,
    ) {
        MaterialExpressiveTheme(
            motionScheme = MotionScheme.expressive(),
            colorScheme = colorScheme,
            typography = typography,
            shapes = CatbirdShapes,
            content = content,
        )
    }
}

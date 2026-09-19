package blue.catbird.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import blue.catbird.brand.BrandConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * Adversarial Theme Contrast & Material 3 ColorScheme Verification Suite.
 * Validates WCAG 2.1 AA/AAA contrast ratios and slot integrity across
 * Catbird Light, Dim Dark, and True Black color schemes.
 */
class Challenger2AdversarialThemeTest {

    private fun linearComponent(c: Float): Double =
        if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).toDouble().pow(2.4)

    private fun relativeLuminance(color: Color): Double =
        0.2126 * linearComponent(color.red) +
        0.7152 * linearComponent(color.green) +
        0.0722 * linearComponent(color.blue)

    private fun contrast(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    // =========================================================================
    // 1. ColorScheme 30-Slot Completeness & Integrity Tests
    // =========================================================================

    private fun assertAll30SlotsSpecified(name: String, scheme: ColorScheme) {
        val slots = listOf(
            "primary" to scheme.primary,
            "onPrimary" to scheme.onPrimary,
            "primaryContainer" to scheme.primaryContainer,
            "onPrimaryContainer" to scheme.onPrimaryContainer,
            "inversePrimary" to scheme.inversePrimary,
            "secondary" to scheme.secondary,
            "onSecondary" to scheme.onSecondary,
            "secondaryContainer" to scheme.secondaryContainer,
            "onSecondaryContainer" to scheme.onSecondaryContainer,
            "tertiary" to scheme.tertiary,
            "onTertiary" to scheme.onTertiary,
            "tertiaryContainer" to scheme.tertiaryContainer,
            "onTertiaryContainer" to scheme.onTertiaryContainer,
            "background" to scheme.background,
            "onBackground" to scheme.onBackground,
            "surface" to scheme.surface,
            "onSurface" to scheme.onSurface,
            "surfaceVariant" to scheme.surfaceVariant,
            "onSurfaceVariant" to scheme.onSurfaceVariant,
            "surfaceTint" to scheme.surfaceTint,
            "inverseSurface" to scheme.inverseSurface,
            "inverseOnSurface" to scheme.inverseOnSurface,
            "error" to scheme.error,
            "onError" to scheme.onError,
            "errorContainer" to scheme.errorContainer,
            "onErrorContainer" to scheme.onErrorContainer,
            "outline" to scheme.outline,
            "outlineVariant" to scheme.outlineVariant,
            "scrim" to scheme.scrim,
            "surfaceContainerLowest" to scheme.surfaceContainerLowest,
            "surfaceContainerLow" to scheme.surfaceContainerLow,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
            "surfaceContainerHighest" to scheme.surfaceContainerHighest,
        )

        for ((slotName, color) in slots) {
            assertTrue("ColorScheme $name slot $slotName must be specified", color.isSpecified)
            assertTrue("ColorScheme $name slot $slotName must not be Unspecified", color != Color.Unspecified)
        }
    }

    @Test
    fun testAll30SlotsSpecifiedAcrossAllThreeThemes() {
        assertAll30SlotsSpecified("Light", CatbirdLightScheme)
        assertAll30SlotsSpecified("Dim Dark", CatbirdDarkScheme)
        assertAll30SlotsSpecified("True Black", TrueBlackScheme)
    }

    // =========================================================================
    // 2. WCAG 2.1 Contrast Audits Across Light, Dim Dark, and True Black
    // =========================================================================

    @Test
    fun lightTheme_meetsWcagContrastRatios() {
        val scheme = CatbirdLightScheme

        // Core text on surfaces (>= 7.0:1 for AAA, >= 4.5:1 for AA)
        val onSurfaceRatio = contrast(scheme.onSurface, scheme.surface)
        assertTrue("Light onSurface on surface ($onSurfaceRatio) >= 7.0:1 (AAA)", onSurfaceRatio >= 7.0)

        val onBgRatio = contrast(scheme.onBackground, scheme.background)
        assertTrue("Light onBackground on background ($onBgRatio) >= 7.0:1 (AAA)", onBgRatio >= 7.0)

        val onSurfaceVariantRatio = contrast(scheme.onSurfaceVariant, scheme.surface)
        assertTrue("Light onSurfaceVariant on surface ($onSurfaceVariantRatio) >= 4.5:1 (AA)", onSurfaceVariantRatio >= 4.5)

        // Primary on primaryContainer & onPrimary on primary
        val onPrimaryRatio = contrast(scheme.onPrimary, scheme.primary)
        assertTrue("Light onPrimary on primary ($onPrimaryRatio) >= 3.0:1 (AA-Large)", onPrimaryRatio >= 3.0)

        val onPrimaryContainerRatio = contrast(scheme.onPrimaryContainer, scheme.primaryContainer)
        assertTrue("Light onPrimaryContainer on primaryContainer ($onPrimaryContainerRatio) >= 4.5:1 (AA)", onPrimaryContainerRatio >= 4.5)

        // Error & ErrorContainer
        val onErrorRatio = contrast(scheme.onError, scheme.error)
        assertTrue("Light onError on error ($onErrorRatio) >= 3.0:1 (AA-Large)", onErrorRatio >= 3.0)

        val onErrorContainerRatio = contrast(scheme.onErrorContainer, scheme.errorContainer)
        assertTrue("Light onErrorContainer on errorContainer ($onErrorContainerRatio) >= 4.5:1 (AA)", onErrorContainerRatio >= 4.5)

        // SurfaceContainers text contrast
        val onSurfaceContLow = contrast(scheme.onSurface, scheme.surfaceContainerLow)
        assertTrue("Light onSurface on surfaceContainerLow ($onSurfaceContLow) >= 4.5:1", onSurfaceContLow >= 4.5)

        val onSurfaceCont = contrast(scheme.onSurface, scheme.surfaceContainer)
        assertTrue("Light onSurface on surfaceContainer ($onSurfaceCont) >= 4.5:1", onSurfaceCont >= 4.5)

        val onSurfaceContHigh = contrast(scheme.onSurface, scheme.surfaceContainerHigh)
        assertTrue("Light onSurface on surfaceContainerHigh ($onSurfaceContHigh) >= 4.5:1", onSurfaceContHigh >= 4.5)
    }

    @Test
    fun dimDarkTheme_meetsWcagContrastRatios() {
        val scheme = CatbirdDarkScheme

        val onSurfaceRatio = contrast(scheme.onSurface, scheme.surface)
        assertTrue("Dim onSurface on surface ($onSurfaceRatio) >= 7.0:1 (AAA)", onSurfaceRatio >= 7.0)

        val onBgRatio = contrast(scheme.onBackground, scheme.background)
        assertTrue("Dim onBackground on background ($onBgRatio) >= 7.0:1 (AAA)", onBgRatio >= 7.0)

        val onSurfaceVariantRatio = contrast(scheme.onSurfaceVariant, scheme.surface)
        assertTrue("Dim onSurfaceVariant on surface ($onSurfaceVariantRatio) >= 4.5:1 (AA)", onSurfaceVariantRatio >= 4.5)

        val onPrimaryRatio = contrast(scheme.onPrimary, scheme.primary)
        assertTrue("Dim onPrimary on primary ($onPrimaryRatio) >= 3.0:1 (AA-Large)", onPrimaryRatio >= 3.0)

        val onPrimaryContainerRatio = contrast(scheme.onPrimaryContainer, scheme.primaryContainer)
        assertTrue("Dim onPrimaryContainer on primaryContainer ($onPrimaryContainerRatio) >= 4.5:1 (AA)", onPrimaryContainerRatio >= 4.5)

        val onErrorRatio = contrast(scheme.onError, scheme.error)
        assertTrue("Dim onError on error ($onErrorRatio) >= 3.0:1 (AA-Large)", onErrorRatio >= 3.0)

        val onErrorContainerRatio = contrast(scheme.onErrorContainer, scheme.errorContainer)
        assertTrue("Dim onErrorContainer on errorContainer ($onErrorContainerRatio) >= 4.5:1 (AA)", onErrorContainerRatio >= 4.5)
    }

    @Test
    fun trueBlackTheme_meetsWcagContrastRatios() {
        val scheme = TrueBlackScheme

        val onSurfaceRatio = contrast(scheme.onSurface, scheme.surface)
        assertTrue("TrueBlack onSurface on surface ($onSurfaceRatio) >= 7.0:1 (AAA)", onSurfaceRatio >= 7.0)

        val onBgRatio = contrast(scheme.onBackground, scheme.background)
        assertTrue("TrueBlack onBackground on background ($onBgRatio) >= 7.0:1 (AAA)", onBgRatio >= 7.0)

        val onSurfaceVariantRatio = contrast(scheme.onSurfaceVariant, scheme.surface)
        assertTrue("TrueBlack onSurfaceVariant on surface ($onSurfaceVariantRatio) >= 4.5:1 (AA)", onSurfaceVariantRatio >= 4.5)

        val onPrimaryRatio = contrast(scheme.onPrimary, scheme.primary)
        assertTrue("TrueBlack onPrimary on primary ($onPrimaryRatio) >= 3.0:1 (AA-Large)", onPrimaryRatio >= 3.0)

        val onPrimaryContainerRatio = contrast(scheme.onPrimaryContainer, scheme.primaryContainer)
        assertTrue("TrueBlack onPrimaryContainer on primaryContainer ($onPrimaryContainerRatio) >= 4.5:1 (AA)", onPrimaryContainerRatio >= 4.5)

        val onErrorRatio = contrast(scheme.onError, scheme.error)
        assertTrue("TrueBlack onError on error ($onErrorRatio) >= 3.0:1 (AA-Large)", onErrorRatio >= 3.0)

        val onErrorContainerRatio = contrast(scheme.onErrorContainer, scheme.errorContainer)
        assertTrue("TrueBlack onErrorContainer on errorContainer ($onErrorContainerRatio) >= 4.5:1 (AA)", onErrorContainerRatio >= 4.5)
    }

    // =========================================================================
    // 3. Brand Accent Colors WCAG Conformance
    // =========================================================================

    @Test
    fun brandAccentTokens_meetContrastRequirements() {
        // CatbirdAccentText (#005EFF)
        val textOnWhite = contrast(BrandConstants.CatbirdAccentText, Color.White)
        assertTrue("CatbirdAccentText on White ($textOnWhite) >= 4.5:1 (AA)", textOnWhite >= 4.5)

        val textOnLightSurface = contrast(BrandConstants.CatbirdAccentText, LightSurface)
        assertTrue("CatbirdAccentText on LightSurface ($textOnLightSurface) >= 4.5:1 (AA)", textOnLightSurface >= 4.5)

        // CatbirdAccentDark (#5192FF)
        val darkOnDimSurface = contrast(BrandConstants.CatbirdAccentDark, DimSurface)
        assertTrue("CatbirdAccentDark on DimSurface ($darkOnDimSurface) >= 4.5:1 (AA)", darkOnDimSurface >= 4.5)

        val darkOnTrueBlack = contrast(BrandConstants.CatbirdAccentDark, TrueBlackSurface)
        assertTrue("CatbirdAccentDark on TrueBlackSurface ($darkOnTrueBlack) >= 4.5:1 (AA)", darkOnTrueBlack >= 4.5)

        // All 7 accent palettes
        for (palette in AccentColor.entries) {
            val ratioDim = contrast(palette.dark, DimSurface)
            assertTrue("Palette ${palette.name} dark accent on DimSurface ($ratioDim) >= 4.5:1", ratioDim >= 4.5)

            val ratioBlack = contrast(palette.dark, TrueBlackSurface)
            assertTrue("Palette ${palette.name} dark accent on TrueBlackSurface ($ratioBlack) >= 4.5:1", ratioBlack >= 4.5)
        }
    }
}

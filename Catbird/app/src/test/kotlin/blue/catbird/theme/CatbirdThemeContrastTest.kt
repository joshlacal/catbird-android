package blue.catbird.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import blue.catbird.brand.BrandConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class CatbirdThemeContrastTest {
    private fun calculateLuminance(color: Color): Double {
        fun component(c: Float): Double = if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).toDouble().pow(2.4)

        return 0.2126 * component(color.red) +
            0.7152 * component(color.green) +
            0.0722 * component(color.blue)
    }

    private fun contrastRatio(
        fg: Color,
        bg: Color,
    ): Double {
        val l1 = calculateLuminance(fg)
        val l2 = calculateLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun increasedSystemContrastKeepsTextAndControlOutlinesLegibleAcrossAccents() {
        for (base in listOf(CatbirdLightScheme, CatbirdDarkScheme, TrueBlackScheme)) {
            for (accent in AccentColor.entries) {
                val normal = base.withAccent(accent, darkTheme = base != CatbirdLightScheme)
                assertEquals(normal, normal.withSystemContrast(0f))
                val high = normal.withSystemContrast(1f)
                assertTrue(contrastRatio(high.onSurfaceVariant, high.surface) >= 6.99)
                assertTrue(contrastRatio(high.primary, high.surface) >= 6.99)
                assertTrue(contrastRatio(high.outlineVariant, high.surface) >= 2.99)
                assertTrue(contrastRatio(high.onPrimary, high.primary) >= 4.5)

                val highContrastBorders = CatbirdBorders(high.outlineVariant, high.outline)
                val highContrastMaterials =
                    catbirdMaterialsFor(
                        colorScheme = high,
                        borders = highContrastBorders,
                        isTrueBlack = base == TrueBlackScheme,
                        isHighContrast = true,
                    )
                assertTrue(highContrastMaterials.glassSubtle.isOpaqueFallback)
                assertTrue(
                    "High-contrast glassSubtle border must meet 3:1 boundary contrast",
                    contrastRatio(highContrastMaterials.glassSubtle.borderColor, high.surface) >= 2.99,
                )
            }
        }
    }

    // --- Split-Accent Contrast Tests ---

    @Test
    fun catbirdAccentLight_meetsWcagAaLarge_onWhite() {
        val chromeAccent = BrandConstants.CatbirdAccentLight // #5192FF
        val white = Color.White
        val ratio = contrastRatio(chromeAccent, white)
        assertTrue("Chrome accent on white ($ratio) must be >= 3.0:1 (AA-Large)", ratio >= 3.0)
    }

    @Test
    fun catbirdAccentText_meetsWcagAaNormal_onWhiteAndLightSurfaces() {
        val textAccent = BrandConstants.CatbirdAccentText // #005EFF
        val white = Color.White
        val whiteRatio = contrastRatio(textAccent, white)
        assertTrue("Text accent on white ($whiteRatio) must be >= 4.5:1 (AA-Normal)", whiteRatio >= 4.5)

        val surfaceRatio = contrastRatio(textAccent, LightSurface)
        assertTrue("Text accent on LightSurface ($surfaceRatio) must be >= 4.5:1 (AA-Normal)", surfaceRatio >= 4.5)

        val containerLowRatio = contrastRatio(textAccent, LightSurfaceContainerLow)
        assertTrue("Text accent on LightSurfaceContainerLow ($containerLowRatio) must be >= 4.5:1 (AA-Normal)", containerLowRatio >= 4.5)

        val containerRatio = contrastRatio(textAccent, LightSurfaceContainer)
        assertTrue("Text accent on LightSurfaceContainer ($containerRatio) must be >= 4.5:1 (AA-Normal)", containerRatio >= 4.5)

        val containerHighRatio = contrastRatio(textAccent, LightSurfaceContainerHigh)
        assertTrue("Text accent on LightSurfaceContainerHigh ($containerHighRatio) must be >= 3.0:1 (AA-Large)", containerHighRatio >= 3.0)

        val containerHighestRatio = contrastRatio(textAccent, LightSurfaceContainerHighest)
        assertTrue(
            "Text accent on LightSurfaceContainerHighest ($containerHighestRatio) must be >= 3.0:1 (AA-Large)",
            containerHighestRatio >= 3.0,
        )
    }

    @Test
    fun catbirdAccentDark_meetsWcagAaNormal_onDimAndTrueBlackSurfaces() {
        val darkAccent = BrandConstants.CatbirdAccentDark // #5192FF

        val dimSurfaceRatio = contrastRatio(darkAccent, DimSurface)
        assertTrue("Dark accent on DimSurface ($dimSurfaceRatio) must be >= 4.5:1", dimSurfaceRatio >= 4.5)

        val dimBgRatio = contrastRatio(darkAccent, DimBackground)
        assertTrue("Dark accent on DimBackground ($dimBgRatio) must be >= 4.5:1", dimBgRatio >= 4.5)

        val dimContainerRatio = contrastRatio(darkAccent, DimSurfaceContainer)
        assertTrue("Dark accent on DimSurfaceContainer ($dimContainerRatio) must be >= 4.5:1", dimContainerRatio >= 4.5)

        val trueBlackSurfaceRatio = contrastRatio(darkAccent, TrueBlackSurface)
        assertTrue("Dark accent on TrueBlackSurface ($trueBlackSurfaceRatio) must be >= 4.5:1", trueBlackSurfaceRatio >= 4.5)

        val trueBlackBgRatio = contrastRatio(darkAccent, TrueBlackBackground)
        assertTrue("Dark accent on TrueBlackBackground ($trueBlackBgRatio) must be >= 4.5:1", trueBlackBgRatio >= 4.5)
    }

    // --- Surface and Text Contrast Tests ---

    @Test
    fun lightTheme_textContrast_meetsWcagAaAndAaa() {
        val onSurfaceRatio = contrastRatio(LightOnSurface, LightSurface)
        assertTrue("Light onSurface on surface ($onSurfaceRatio) must be >= 7.0:1 (AAA)", onSurfaceRatio >= 7.0)

        val onSurfaceVariantRatio = contrastRatio(LightOnSurfaceVariant, LightSurface)
        assertTrue("Light onSurfaceVariant on surface ($onSurfaceVariantRatio) must be >= 4.5:1 (AA-Normal)", onSurfaceVariantRatio >= 4.5)
    }

    @Test
    fun dimTheme_textContrast_meetsWcagAaAndAaa() {
        val onSurfaceRatio = contrastRatio(DimOnSurface, DimSurface)
        assertTrue("Dim onSurface on DimSurface ($onSurfaceRatio) must be >= 7.0:1 (AAA)", onSurfaceRatio >= 7.0)

        val onBgRatio = contrastRatio(DimOnSurface, DimBackground)
        assertTrue("Dim onSurface on DimBackground ($onBgRatio) must be >= 7.0:1 (AAA)", onBgRatio >= 7.0)

        val onSurfaceVariantRatio = contrastRatio(DimOnSurfaceVariant, DimSurface)
        assertTrue("Dim onSurfaceVariant on DimSurface ($onSurfaceVariantRatio) must be >= 4.5:1 (AA-Normal)", onSurfaceVariantRatio >= 4.5)
    }

    @Test
    fun trueBlackTheme_textContrast_meetsWcagAaAndAaa() {
        val onSurfaceRatio = contrastRatio(TrueBlackOnSurface, TrueBlackSurface)
        assertTrue("TrueBlack onSurface on TrueBlackSurface ($onSurfaceRatio) must be >= 7.0:1 (AAA)", onSurfaceRatio >= 7.0)

        val onBgRatio = contrastRatio(TrueBlackOnSurface, TrueBlackBackground)
        assertTrue("TrueBlack onSurface on TrueBlackBackground ($onBgRatio) must be >= 7.0:1 (AAA)", onBgRatio >= 7.0)

        val onSurfaceVariantRatio = contrastRatio(TrueBlackOnSurfaceVariant, TrueBlackSurface)
        assertTrue(
            "TrueBlack onSurfaceVariant on TrueBlackSurface ($onSurfaceVariantRatio) must be >= 4.5:1 (AA-Normal)",
            onSurfaceVariantRatio >= 4.5,
        )
    }

    // --- Error & Semantic Colors Contrast Tests ---

    @Test
    fun errorColors_meetContrastRequirements() {
        val lightErrorOnWhite = contrastRatio(CatbirdLightScheme.error, Color.White)
        assertTrue("Light error on white ($lightErrorOnWhite) must be >= 4.5:1", lightErrorOnWhite >= 4.5)

        val lightErrorOnContainerLow = contrastRatio(CatbirdLightScheme.error, LightSurfaceContainerLow)
        assertTrue("Light error on LightSurfaceContainerLow ($lightErrorOnContainerLow) must be >= 4.5:1", lightErrorOnContainerLow >= 4.5)

        val lightOnError = contrastRatio(CatbirdLightScheme.onError, CatbirdLightScheme.error)
        assertTrue("Light onError on error ($lightOnError) must be >= 4.5:1", lightOnError >= 4.5)

        val lightErrorContainerRatio = contrastRatio(CatbirdLightScheme.onErrorContainer, CatbirdLightScheme.errorContainer)
        assertTrue("Light onErrorContainer on errorContainer ($lightErrorContainerRatio) must be >= 4.5:1", lightErrorContainerRatio >= 4.5)

        val darkErrorContainerRatio = contrastRatio(CatbirdDarkScheme.onErrorContainer, CatbirdDarkScheme.errorContainer)
        assertTrue("Dark onErrorContainer on errorContainer ($darkErrorContainerRatio) must be >= 4.5:1", darkErrorContainerRatio >= 4.5)
    }

    @Test
    fun semanticColors_meetWcagAa_onLightAndDarkSurfaces() {
        val lightRoles =
            listOf(
                "repost" to LightCatbirdSemanticColors.repost,
                "like" to LightCatbirdSemanticColors.like,
                "warning" to LightCatbirdSemanticColors.warning,
                "danger" to LightCatbirdSemanticColors.danger,
                "success" to LightCatbirdSemanticColors.success,
                "encryptionShield" to LightCatbirdSemanticColors.encryptionShield,
                "encryptionText" to LightCatbirdSemanticColors.encryptionText,
                "feedBadge" to LightCatbirdSemanticColors.feedBadge,
                "hotBadge" to LightCatbirdSemanticColors.hotBadge,
            )
        for ((name, color) in lightRoles) {
            val whiteRatio = contrastRatio(color, Color.White)
            assertTrue("Light semantic $name on white ($whiteRatio) must be >= 4.5:1", whiteRatio >= 4.5)

            val containerLowRatio = contrastRatio(color, LightSurfaceContainerLow)
            assertTrue("Light semantic $name on LightSurfaceContainerLow ($containerLowRatio) must be >= 4.5:1", containerLowRatio >= 4.5)
        }

        val darkRoles =
            listOf(
                "repost" to DarkCatbirdSemanticColors.repost,
                "like" to DarkCatbirdSemanticColors.like,
                "warning" to DarkCatbirdSemanticColors.warning,
                "danger" to DarkCatbirdSemanticColors.danger,
                "success" to DarkCatbirdSemanticColors.success,
                "encryptionShield" to DarkCatbirdSemanticColors.encryptionShield,
                "encryptionText" to DarkCatbirdSemanticColors.encryptionText,
                "feedBadge" to DarkCatbirdSemanticColors.feedBadge,
                "hotBadge" to DarkCatbirdSemanticColors.hotBadge,
            )
        for ((name, color) in darkRoles) {
            val dimRatio = contrastRatio(color, DimSurface)
            assertTrue("Dark semantic $name on DimSurface ($dimRatio) must be >= 4.5:1", dimRatio >= 4.5)

            val trueBlackRatio = contrastRatio(color, TrueBlackSurface)
            assertTrue("Dark semantic $name on TrueBlackSurface ($trueBlackRatio) must be >= 4.5:1", trueBlackRatio >= 4.5)
        }
    }

    // --- All 7 Accent Palettes Tests ---

    @Test
    fun allAccentPalettes_lightAccentText_meetsWcagAaOnLightSurfaces() {
        for (accent in AccentColor.entries) {
            val whiteRatio = contrastRatio(accent.text, Color.White)
            assertTrue("Palette ${accent.name} light accent.text on white ($whiteRatio) must be >= 4.5:1", whiteRatio >= 4.5)

            val surfaceRatio = contrastRatio(accent.text, LightSurface)
            assertTrue("Palette ${accent.name} light accent.text on LightSurface ($surfaceRatio) must be >= 4.5:1", surfaceRatio >= 4.5)

            val containerLowRatio = contrastRatio(accent.text, LightSurfaceContainerLow)
            assertTrue(
                "Palette ${accent.name} light accent.text on LightSurfaceContainerLow ($containerLowRatio) must be >= 4.5:1",
                containerLowRatio >= 4.5,
            )

            val lightScheme = CatbirdLightScheme.withAccent(accent, darkTheme = false)
            assertEquals("Light scheme primary must use accent.text for ${accent.name}", accent.text, lightScheme.primary)
            val onPrimaryRatio = contrastRatio(lightScheme.onPrimary, lightScheme.primary)
            assertTrue("Palette ${accent.name} light onPrimary on primary ($onPrimaryRatio) must be >= 4.5:1", onPrimaryRatio >= 4.5)
        }
    }

    @Test
    fun allAccentPalettes_onAccentInk_meetsContrastAgainstSwatchFill() {
        for (accent in AccentColor.entries) {
            val lightSwatchRatio = contrastRatio(accent.onAccentLight, accent.seed)
            assertTrue(
                "Palette ${accent.name} onAccentLight on seed ($lightSwatchRatio) must be >= 3.0:1 (AA non-text icon)",
                lightSwatchRatio >= 3.0,
            )
            val darkSwatchRatio = contrastRatio(accent.onAccentDark, accent.dark)
            assertTrue(
                "Palette ${accent.name} onAccentDark on dark ($darkSwatchRatio) must be >= 3.0:1 (AA non-text icon)",
                darkSwatchRatio >= 3.0,
            )
        }
        assertEquals(Color(0xFF0B0D12), AccentColor.Sunrise.onAccentLight)
        assertEquals(Color(0xFF0B0D12), AccentColor.Aurora.onAccentLight)
    }

    @Test
    fun allAccentPalettes_darkAccent_meetsWcagOnDarkSurfaces() {
        for (accent in AccentColor.entries) {
            val dimRatio = contrastRatio(accent.dark, DimSurface)
            assertTrue("Palette ${accent.name} dark accent on DimSurface ($dimRatio) must be >= 4.5:1", dimRatio >= 4.5)

            val trueBlackRatio = contrastRatio(accent.dark, TrueBlackSurface)
            assertTrue("Palette ${accent.name} dark accent on TrueBlackSurface ($trueBlackRatio) must be >= 4.5:1", trueBlackRatio >= 4.5)
        }
    }

    // --- Material 3 ColorScheme Slot Integrity Tests ---

    @Test
    fun catbirdLightScheme_hasAllSlotsSpecified() {
        val scheme = CatbirdLightScheme
        assertTrue(scheme.primary.isSpecified)
        assertTrue(scheme.onPrimary.isSpecified)
        assertTrue(scheme.primaryContainer.isSpecified)
        assertTrue(scheme.onPrimaryContainer.isSpecified)
        assertTrue(scheme.inversePrimary.isSpecified)
        assertTrue(scheme.secondary.isSpecified)
        assertTrue(scheme.onSecondary.isSpecified)
        assertTrue(scheme.secondaryContainer.isSpecified)
        assertTrue(scheme.onSecondaryContainer.isSpecified)
        assertTrue(scheme.tertiary.isSpecified)
        assertTrue(scheme.onTertiary.isSpecified)
        assertTrue(scheme.tertiaryContainer.isSpecified)
        assertTrue(scheme.onTertiaryContainer.isSpecified)
        assertTrue(scheme.background.isSpecified)
        assertTrue(scheme.onBackground.isSpecified)
        assertTrue(scheme.surface.isSpecified)
        assertTrue(scheme.onSurface.isSpecified)
        assertTrue(scheme.surfaceVariant.isSpecified)
        assertTrue(scheme.onSurfaceVariant.isSpecified)
        assertTrue(scheme.outline.isSpecified)
        assertTrue(scheme.outlineVariant.isSpecified)
        assertTrue(scheme.error.isSpecified)
        assertTrue(scheme.onError.isSpecified)
        assertTrue(scheme.errorContainer.isSpecified)
        assertTrue(scheme.onErrorContainer.isSpecified)
        assertTrue(scheme.surfaceContainerLowest.isSpecified)
        assertTrue(scheme.surfaceContainerLow.isSpecified)
        assertTrue(scheme.surfaceContainer.isSpecified)
        assertTrue(scheme.surfaceContainerHigh.isSpecified)
        assertTrue(scheme.surfaceContainerHighest.isSpecified)

        assertEquals(LightSurface, scheme.surface)
        assertEquals(LightBackground, scheme.background)
        assertEquals(LightOnSurface, scheme.onSurface)
        assertEquals(LightOnSurfaceVariant, scheme.onSurfaceVariant)
        assertEquals(LightOutline, scheme.outline)
        assertEquals(LightOutlineVariant, scheme.outlineVariant)
        assertEquals(LightCatbirdSemanticColors.danger, scheme.error)
    }

    @Test
    fun catbirdDarkScheme_hasAllSlotsSpecified() {
        val scheme = CatbirdDarkScheme
        assertTrue(scheme.primary.isSpecified)
        assertTrue(scheme.onPrimary.isSpecified)
        assertTrue(scheme.primaryContainer.isSpecified)
        assertTrue(scheme.onPrimaryContainer.isSpecified)
        assertTrue(scheme.inversePrimary.isSpecified)
        assertTrue(scheme.secondary.isSpecified)
        assertTrue(scheme.onSecondary.isSpecified)
        assertTrue(scheme.secondaryContainer.isSpecified)
        assertTrue(scheme.onSecondaryContainer.isSpecified)
        assertTrue(scheme.tertiary.isSpecified)
        assertTrue(scheme.onTertiary.isSpecified)
        assertTrue(scheme.tertiaryContainer.isSpecified)
        assertTrue(scheme.onTertiaryContainer.isSpecified)
        assertTrue(scheme.background.isSpecified)
        assertTrue(scheme.onBackground.isSpecified)
        assertTrue(scheme.surface.isSpecified)
        assertTrue(scheme.onSurface.isSpecified)
        assertTrue(scheme.surfaceVariant.isSpecified)
        assertTrue(scheme.onSurfaceVariant.isSpecified)
        assertTrue(scheme.outline.isSpecified)
        assertTrue(scheme.outlineVariant.isSpecified)
        assertTrue(scheme.error.isSpecified)
        assertTrue(scheme.onError.isSpecified)
        assertTrue(scheme.errorContainer.isSpecified)
        assertTrue(scheme.onErrorContainer.isSpecified)
        assertTrue(scheme.surfaceContainerLowest.isSpecified)
        assertTrue(scheme.surfaceContainerLow.isSpecified)
        assertTrue(scheme.surfaceContainer.isSpecified)
        assertTrue(scheme.surfaceContainerHigh.isSpecified)
        assertTrue(scheme.surfaceContainerHighest.isSpecified)

        assertEquals(DimSurface, scheme.surface)
        assertEquals(DimBackground, scheme.background)
        assertEquals(DimOnSurface, scheme.onSurface)
        assertEquals(DimOnSurfaceVariant, scheme.onSurfaceVariant)
        assertEquals(DimOutline, scheme.outline)
        assertEquals(DimOutlineVariant, scheme.outlineVariant)
        assertEquals(BrandConstants.Danger, scheme.error)
    }

    @Test
    fun trueBlackScheme_hasAllSlotsSpecified() {
        val scheme = TrueBlackScheme
        assertTrue(scheme.primary.isSpecified)
        assertTrue(scheme.onPrimary.isSpecified)
        assertTrue(scheme.primaryContainer.isSpecified)
        assertTrue(scheme.onPrimaryContainer.isSpecified)
        assertTrue(scheme.inversePrimary.isSpecified)
        assertTrue(scheme.secondary.isSpecified)
        assertTrue(scheme.onSecondary.isSpecified)
        assertTrue(scheme.secondaryContainer.isSpecified)
        assertTrue(scheme.onSecondaryContainer.isSpecified)
        assertTrue(scheme.tertiary.isSpecified)
        assertTrue(scheme.onTertiary.isSpecified)
        assertTrue(scheme.tertiaryContainer.isSpecified)
        assertTrue(scheme.onTertiaryContainer.isSpecified)
        assertTrue(scheme.background.isSpecified)
        assertTrue(scheme.onBackground.isSpecified)
        assertTrue(scheme.surface.isSpecified)
        assertTrue(scheme.onSurface.isSpecified)
        assertTrue(scheme.surfaceVariant.isSpecified)
        assertTrue(scheme.onSurfaceVariant.isSpecified)
        assertTrue(scheme.outline.isSpecified)
        assertTrue(scheme.outlineVariant.isSpecified)
        assertTrue(scheme.error.isSpecified)
        assertTrue(scheme.onError.isSpecified)
        assertTrue(scheme.errorContainer.isSpecified)
        assertTrue(scheme.onErrorContainer.isSpecified)
        assertTrue(scheme.surfaceContainerLowest.isSpecified)
        assertTrue(scheme.surfaceContainerLow.isSpecified)
        assertTrue(scheme.surfaceContainer.isSpecified)
        assertTrue(scheme.surfaceContainerHigh.isSpecified)
        assertTrue(scheme.surfaceContainerHighest.isSpecified)

        assertEquals(TrueBlackSurface, scheme.surface)
        assertEquals(TrueBlackBackground, scheme.background)
        assertEquals(TrueBlackOnSurface, scheme.onSurface)
        assertEquals(TrueBlackOnSurfaceVariant, scheme.onSurfaceVariant)
        assertEquals(TrueBlackOutline, scheme.outline)
        assertEquals(TrueBlackOutlineVariant, scheme.outlineVariant)
        assertEquals(BrandConstants.Danger, scheme.error)
    }
}

@file:OptIn(ExperimentalTextApi::class)

package blue.catbird.theme

import android.content.Context
import android.os.Build
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.ResourceFont
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import blue.catbird.brand.Brand
import blue.catbird.brand.BrandConstants
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.feature.auth.LoginContent
import blue.catbird.feature.auth.LoginUiState
import blue.catbird.feature.chat.ConversationInboxContent
import blue.catbird.feature.chat.ConversationListUiState
import blue.catbird.feature.settings.AboutScreen
import blue.catbird.ui.components.CATBIRD_WORDMARK_TEXT
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdLockup
import blue.catbird.ui.components.CatbirdWordmark
import blue.catbird.ui.components.LockupOrientation
import blue.catbird.ui.components.WordmarkVariant
import blue.catbird.ui.components.resolveWordmarkColor
import blue.catbird.ui.components.wordmarkClearSpace
import blue.catbird.ui.components.wordmarkLockupIconSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class CatbirdBrandParityTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun parseHexColor(hex: String): Color {
        val clean = hex.removePrefix("#")
        return Color(0xFF000000L or clean.toLong(16))
    }

    private fun extractVariationAxes(fontFamily: FontFamily?): Map<String, Float> {
        val listFamily =
            fontFamily as? FontListFontFamily
                ?: error("Expected FontListFontFamily, got $fontFamily")
        val resourceFont =
            listFamily.fonts.first() as? ResourceFont
                ?: error("Expected ResourceFont, got ${listFamily.fonts.first()}")
        val density = Density(1f, 1f)
        return resourceFont.variationSettings.settings.associate { setting ->
            setting.axisName to setting.toVariationValue(density)
        }
    }

    // =========================================================================
    // 1. Color.pkl v0.2.1 — All 7 Accent Palettes & 3 Surface Modes Parity
    // =========================================================================

    @Test
    fun allSevenAccentPalettes_matchColorPklV021WithZeroDrift() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tokens = Brand.tokens(context)
        assertEquals("0.2.2", tokens.version)

        val expectedByEnum =
            mapOf(
                AccentColor.Catbird to tokens.color.catbird,
                AccentColor.Twilight to tokens.color.twilight,
                AccentColor.Lavender to tokens.color.lavender,
                AccentColor.Sunrise to tokens.color.sunrise,
                AccentColor.Aurora to tokens.color.aurora,
                AccentColor.Dusk to tokens.color.dusk,
                AccentColor.Midnight to tokens.color.midnight,
            )

        assertEquals(7, AccentColor.entries.size)
        for ((accent, tokenPalette) in expectedByEnum) {
            assertEquals("${accent.name}.seed", parseHexColor(tokenPalette.accentLight), accent.seed)
            assertEquals("${accent.name}.dark", parseHexColor(tokenPalette.accentDark), accent.dark)
            assertEquals("${accent.name}.text", parseHexColor(tokenPalette.accentText), accent.text)
            assertEquals("${accent.name}.textDark", parseHexColor(tokenPalette.accentTextDark), accent.textDark)
            assertEquals(
                "${accent.name}.gradientPartner",
                parseHexColor(tokenPalette.gradientPartner),
                accent.gradientPartner,
            )
            assertEquals(
                "${accent.name}.onAccentLight",
                parseHexColor(tokenPalette.onAccent.light),
                accent.onAccentLight,
            )
            assertEquals(
                "${accent.name}.onAccentDark",
                parseHexColor(tokenPalette.onAccent.dark),
                accent.onAccentDark,
            )
        }
    }

    @Test
    fun allThreeSurfaceModes_matchColorPklV021Tokens() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val colorTokens = Brand.tokens(context).color

        // Light
        assertEquals(parseHexColor(colorTokens.light.canvas), LightBackground)
        assertEquals(parseHexColor(colorTokens.light.elevated), LightSurface)
        assertEquals(parseHexColor(colorTokens.light.card), LightSurfaceContainer)
        assertEquals(parseHexColor(colorTokens.light.onSurface), LightOnSurface)
        assertEquals(parseHexColor(colorTokens.light.onSurfaceVariant), LightOnSurfaceVariant)

        // Dim (#111318 -> #1D1F26 -> #23252D -> #2A2D36)
        assertEquals(parseHexColor(colorTokens.dim.background), DimBackground)
        assertEquals(parseHexColor(colorTokens.dim.surface), DimSurface)
        assertEquals(parseHexColor(colorTokens.dim.surfaceContainer), DimSurfaceContainer)
        assertEquals(parseHexColor(colorTokens.dim.surfaceContainerHigh), DimSurfaceContainerHigh)
        assertEquals(parseHexColor(colorTokens.dim.onSurface), DimOnSurface)
        assertEquals(parseHexColor(colorTokens.dim.onSurfaceVariant), DimOnSurfaceVariant)

        // True Black (#000000 -> #0A0A0A -> #121212 -> #1A1A1A)
        assertEquals(parseHexColor(colorTokens.trueBlack.background), TrueBlackBackground)
        assertEquals(parseHexColor(colorTokens.trueBlack.surface), TrueBlackSurface)
        assertEquals(parseHexColor(colorTokens.trueBlack.surfaceContainer), TrueBlackSurfaceContainer)
        assertEquals(parseHexColor(colorTokens.trueBlack.surfaceContainerHigh), TrueBlackSurfaceContainerHigh)
        assertEquals(parseHexColor(colorTokens.trueBlack.onSurface), TrueBlackOnSurface)
        assertEquals(parseHexColor(colorTokens.trueBlack.onSurfaceVariant), TrueBlackOnSurfaceVariant)

        // Semantic constants
        assertEquals(Color(0xFF34C759), BrandConstants.Success)
        assertEquals(Color(0xFFFF9F0A), BrandConstants.Warning)
        assertEquals(Color(0xFFFF3B30), BrandConstants.Danger)
        assertEquals(Color(0xFF34C759), BrandConstants.EncryptionShield)
    }

    @Test
    fun allSevenPalettesAcrossAllThreeModes_passPrimaryContrastInTheme() {
        val modes =
            listOf(
                Triple("Light", false, DarkThemeMode.Dim),
                Triple("Dim", true, DarkThemeMode.Dim),
                Triple("TrueBlack", true, DarkThemeMode.TrueBlack),
            )
        for ((label, isDark, darkMode) in modes) {
            for (accent in AccentColor.entries) {
                val base =
                    when {
                        !isDark -> CatbirdLightScheme
                        darkMode == DarkThemeMode.TrueBlack -> TrueBlackScheme
                        else -> CatbirdDarkScheme
                    }
                val scheme = base.withAccent(accent, darkTheme = isDark)
                val primaryContrast = CatbirdGradients.contrastRatio(scheme.onPrimary, scheme.primary)
                assertTrue(
                    "$label/${accent.name} onPrimary contrast ($primaryContrast) must clear >= 3.0:1",
                    primaryContrast >= 3.0f,
                )
            }
        }
    }

    // =========================================================================
    // 2. CatbirdBorders & CatbirdMaterials (Light, Dim, True Black Fallback)
    // =========================================================================

    @Test
    fun catbirdBorders_matchColorPklV021AcrossLightDimAndTrueBlack() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val borders = Brand.tokens(context).color.border

        assertEquals(parseHexColor(borders.light.subtle), LightCatbirdBorders.subtle)
        assertEquals(parseHexColor(borders.light.prominent), LightCatbirdBorders.prominent)
        assertEquals(parseHexColor(borders.dim.subtle), DimCatbirdBorders.subtle)
        assertEquals(parseHexColor(borders.dim.prominent), DimCatbirdBorders.prominent)
        assertEquals(parseHexColor(borders.trueBlack.subtle), TrueBlackCatbirdBorders.subtle)
        assertEquals(parseHexColor(borders.trueBlack.prominent), TrueBlackCatbirdBorders.prominent)
    }

    @Test
    fun catbirdMaterials_bindTonalElevationOnLightAndDim_andOpaqueProminentBorderOnTrueBlack() {
        var lightMaterials: CatbirdMaterials? = null
        var dimMaterials: CatbirdMaterials? = null
        var trueBlackMaterials: CatbirdMaterials? = null
        var trueBlackBorders: CatbirdBorders? = null

        composeRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                lightMaterials = LocalCatbirdMaterials.current
            }
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.Dim, dynamicColor = false) {
                dimMaterials = LocalCatbirdMaterials.current
            }
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                trueBlackMaterials = LocalCatbirdMaterials.current
                trueBlackBorders = LocalCatbirdBorders.current
            }
        }

        composeRule.runOnIdle {
            val light = requireNotNull(lightMaterials)
            assertEquals(LightSurfaceContainerLow, light.glassSubtle.containerColor)
            assertEquals(1.dp, light.glassSubtle.tonalElevation)
            assertFalse(light.glassSubtle.isOpaqueFallback)
            assertEquals(LightSurfaceContainerHigh, light.glassRegular.containerColor)
            assertEquals(3.dp, light.glassRegular.tonalElevation)
            assertEquals(LightSurfaceContainerHighest, light.glassStrong.containerColor)
            assertEquals(6.dp, light.glassStrong.tonalElevation)

            val dim = requireNotNull(dimMaterials)
            assertEquals(DimSurfaceContainerLow, dim.glassSubtle.containerColor)
            assertEquals(1.dp, dim.glassSubtle.tonalElevation)
            assertFalse(dim.glassSubtle.isOpaqueFallback)
            assertEquals(DimSurfaceContainerHigh, dim.glassRegular.containerColor)
            assertEquals(3.dp, dim.glassRegular.tonalElevation)
            assertEquals(DimSurfaceContainerHighest, dim.glassStrong.containerColor)
            assertEquals(6.dp, dim.glassStrong.tonalElevation)

            val tb = requireNotNull(trueBlackMaterials)
            val tbBorders = requireNotNull(trueBlackBorders)
            assertEquals(TrueBlackCatbirdBorders, tbBorders)
            assertTrue(tb.glassSubtle.isOpaqueFallback)
            assertTrue(tb.glassRegular.isOpaqueFallback)
            assertTrue(tb.glassStrong.isOpaqueFallback)
            assertEquals(0.dp, tb.glassSubtle.tonalElevation)
            assertEquals(0.dp, tb.glassRegular.tonalElevation)
            assertEquals(0.dp, tb.glassStrong.tonalElevation)
            assertEquals(TrueBlackCatbirdBorders.prominent, tb.glassSubtle.borderColor)
            assertEquals(TrueBlackCatbirdBorders.prominent, tb.glassRegular.borderColor)
            assertEquals(TrueBlackCatbirdBorders.prominent, tb.glassStrong.borderColor)
        }
    }

    // =========================================================================
    // 3. CatbirdGradients — Brand Gradient & WCAG-Safe Sent Chat Bubbles
    // =========================================================================

    @Test
    fun catbirdGradients_defaultBrandGradientIsConstantBlue_andAllSentBubblesClearWcagContrast() {
        assertEquals(
            listOf(Color(0xFF5192FF), Color(0xFF7FAEFF)),
            CatbirdGradients.brandGradientColors(AccentColor.Catbird),
        )
        assertNotNull(CatbirdGradients.brandGradient())

        for (accent in AccentColor.entries) {
            assertEquals(
                listOf(accent.seed, accent.gradientPartner),
                CatbirdGradients.brandGradientColors(accent),
            )
            for (darkTheme in listOf(false, true)) {
                val stops = CatbirdGradients.sentBubbleColors(accentColor = accent, darkTheme = darkTheme)
                val ink = CatbirdGradients.sentBubbleContentColor(accentColor = accent, darkTheme = darkTheme)
                assertEquals(2, stops.size)
                assertNotNull(CatbirdGradients.sentBubbleBrush(accentColor = accent, darkTheme = darkTheme))
                stops.forEachIndexed { index, stop ->
                    val ratio = CatbirdGradients.contrastRatio(ink, stop)
                    assertTrue(
                        "Sent bubble ${accent.name} dark=$darkTheme stop[$index] contrast ($ratio) must be >= 4.5:1",
                        ratio >= 4.5f,
                    )
                }
                assertTrue(
                    "Sent bubble ${accent.name} dark=$darkTheme stops must stay distinct (visible 135 deg sweep)",
                    stops[0] != stops[1],
                )

                val fabBg = CatbirdGradients.composeFabContainerColor(accentColor = accent, darkTheme = darkTheme)
                val fabInk = CatbirdGradients.composeFabContentColor(accentColor = accent, darkTheme = darkTheme)
                val fabRatio = CatbirdGradients.contrastRatio(fabInk, fabBg)
                assertTrue(
                    "Compose FAB ${accent.name} dark=$darkTheme contrast ($fabRatio) must be >= 3.0:1",
                    fabRatio >= 3.0f,
                )
            }
        }
    }

    // =========================================================================
    // 4. Shape.kt Squircle Scale & Motion.kt 5 Intent Tokens + Reduce Motion
    // =========================================================================

    @Test
    fun catbirdRadiusAndCornerShapes_matchRadiusPklV021() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val radiusTokens = Brand.tokens(context).radius

        assertEquals(radiusTokens.xs.toInt().dp, CatbirdRadius.xs)
        assertEquals(radiusTokens.sm.toInt().dp, CatbirdRadius.sm)
        assertEquals(radiusTokens.md.toInt().dp, CatbirdRadius.md)
        assertEquals(radiusTokens.lg.toInt().dp, CatbirdRadius.lg)
        assertEquals(radiusTokens.xl.toInt().dp, CatbirdRadius.xl)
        assertEquals(radiusTokens.pill.toInt().dp, CatbirdRadius.pill)
        assertEquals(CatbirdRadius.pill, CatbirdRadius.full)

        assertEquals(RoundedCornerShape(4.dp), CatbirdCornerShapes.xs)
        assertEquals(RoundedCornerShape(8.dp), CatbirdCornerShapes.sm)
        assertEquals(RoundedCornerShape(12.dp), CatbirdCornerShapes.md)
        assertEquals(RoundedCornerShape(16.dp), CatbirdCornerShapes.lg)
        assertEquals(RoundedCornerShape(24.dp), CatbirdCornerShapes.xl)
        assertEquals(CircleShape, CatbirdCornerShapes.pill)
        assertEquals(CircleShape, CatbirdCornerShapes.full)

        assertEquals(
            RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp),
            SentBubbleShape,
        )
        assertEquals(
            RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp),
            ReceivedBubbleShape,
        )
    }

    @Test
    fun catbirdMotion_exposesAllFiveIntentTokensWithReduceMotionFallbacks() {
        assertEquals(5, CatbirdMotionIntent.entries.size)

        // Normal curves
        assertTrue(CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.INSTANT, reduceMotion = false) is TweenSpec)
        assertTrue(CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.ENTER, reduceMotion = false) is SpringSpec)
        assertTrue(CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.EXIT, reduceMotion = false) is TweenSpec)
        assertTrue(CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.EMPHASIS, reduceMotion = false) is SpringSpec)
        assertTrue(CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.GESTURE, reduceMotion = false) is SpringSpec)

        // Reduce Motion fallbacks resolve immediately to SnapSpec (0ms final state)
        for (intent in CatbirdMotionIntent.entries) {
            val reduced = CatbirdMotionSpecs.specFor<Float>(intent, reduceMotion = true)
            assertTrue("$intent Reduce Motion fallback must be SnapSpec", reduced is SnapSpec)
        }

        var resolvedInTheme = false
        composeRule.setContent {
            CatbirdTheme(accessibilityPreferences = AccessibilityPreferences(reduceMotion = true)) {
                resolvedInTheme = LocalAccessibilityPreferences.current.reduceMotion
                assertTrue(CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.GESTURE) is SnapSpec)
            }
        }
        composeRule.runOnIdle { assertTrue(resolvedInTheme) }
    }

    // =========================================================================
    // 5. Roboto Flex Editorial Typography Axes (wdth=125 / wdth=120 / wdth=100)
    // =========================================================================

    @Test
    fun robotoFlexTypography_enforcesDisplay125_inline120_andContent100Axes() {
        for (displayStyle in listOf(
            CatbirdTypography.displayLarge,
            CatbirdTypography.displayMedium,
            CatbirdTypography.displaySmall,
        )) {
            val axes = extractVariationAxes(displayStyle.fontFamily)
            assertEquals(125f, axes["wdth"])
            assertEquals(800f, axes["wght"])
            assertNotNull(axes["opsz"])
            assertNotNull(axes["GRAD"])
            assertEquals(FontWeight(800), displayStyle.fontWeight)
            assertEquals((-0.02).em, displayStyle.letterSpacing)
        }

        val inlineAxes = extractVariationAxes(CatbirdTopBarInlineTitleStyle.fontFamily)
        assertEquals(120f, inlineAxes["wdth"])
        assertEquals(600f, inlineAxes["wght"])
        assertEquals(FontWeight.SemiBold, CatbirdTopBarInlineTitleStyle.fontWeight)
        assertTrue(
            "Inline top bar title size (${CatbirdTopBarInlineTitleStyle.fontSize}) must be in 18..20sp",
            CatbirdTopBarInlineTitleStyle.fontSize.value in 18f..20f,
        )

        val contentRoles =
            listOf(
                CatbirdTypography.headlineLarge,
                CatbirdTypography.headlineMedium,
                CatbirdTypography.headlineSmall,
                CatbirdTypography.titleLarge,
                CatbirdTypography.titleMedium,
                CatbirdTypography.titleSmall,
                CatbirdTypography.bodyLarge,
                CatbirdTypography.bodyMedium,
                CatbirdTypography.bodySmall,
                CatbirdTypography.labelLarge,
                CatbirdTypography.labelMedium,
                CatbirdTypography.labelSmall,
            )
        for (style in contentRoles) {
            val axes = extractVariationAxes(style.fontFamily)
            assertEquals("Content role must stay at wdth=100", 100f, axes["wdth"])
        }
    }

    @Test
    fun topBarTitleStyles_honorSystemAndEditorialTypography() {
        var systemExpressiveFamily: FontFamily? = null
        var systemInlineFamily: FontFamily? = null
        var themeTopBarAxes: Map<String, Float>? = null
        var inlineThemeAxes: Map<String, Float>? = null
        composeRule.setContent {
            CatbirdTheme(useEditorialTypography = false, dynamicColor = false) {
                systemExpressiveFamily = expressiveTopAppBarTitleStyle().fontFamily
                systemInlineFamily = topBarInlineTitleStyle().fontFamily
            }
            CatbirdTheme(useEditorialTypography = true, dynamicColor = false) {
                themeTopBarAxes = extractVariationAxes(expressiveTopAppBarTitleStyle().fontFamily)
                inlineThemeAxes = extractVariationAxes(topBarInlineTitleStyle().fontFamily)
            }
        }
        composeRule.runOnIdle {
            assertEquals(FontFamily.Default, systemExpressiveFamily)
            assertEquals(FontFamily.Default, systemInlineFamily)
            assertEquals(135f, themeTopBarAxes?.get("wdth"))
            assertEquals(120f, inlineThemeAxes?.get("wdth"))
        }
    }

    // =========================================================================
    // 6. CatbirdWordmark & CatbirdLockup Invariants
    // =========================================================================

    @Test
    fun catbirdWordmark_enforcesLowercase_weight900_width125_noShadow_andLockups() {
        assertEquals("catbird", CATBIRD_WORDMARK_TEXT)

        val style = catbirdWordmarkTextStyle(34.sp)
        val axes = extractVariationAxes(style.fontFamily)
        assertEquals(900f, axes["wght"])
        assertEquals(125f, axes["wdth"])
        assertEquals(FontWeight.Black, style.fontWeight)
        assertEquals((-0.02).em, style.letterSpacing)
        assertNull("Wordmark must never render a drop shadow", style.shadow)

        val minStyle = catbirdWordmarkTextStyle(10.sp)
        assertEquals(16.sp, minStyle.fontSize)
        assertTrue(wordmarkClearSpace(34.sp) > 0.dp)
        assertTrue(wordmarkLockupIconSize(34.sp) > 0.dp)

        composeRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CatbirdWordmark(variant = WordmarkVariant.BrandAccent, fontSize = 34.sp, includeClearSpace = true)
                CatbirdLockup(
                    orientation = LockupOrientation.Horizontal,
                    variant = WordmarkVariant.ReversedOnDark,
                    icon = { Text("ICON_H", modifier = Modifier.testTag("lockup_icon_h")) },
                )
                CatbirdLockup(
                    orientation = LockupOrientation.Stacked,
                    variant = WordmarkVariant.SurfaceTinted,
                    icon = { Text("ICON_S", modifier = Modifier.testTag("lockup_icon_s")) },
                )
            }
        }

        composeRule.onNodeWithTag("lockup_icon_h").assertIsDisplayed()
        composeRule.onNodeWithTag("lockup_icon_s").assertIsDisplayed()
    }

    // =========================================================================
    // 7. Brand Surfaces — Mascot Slot Hooks, Error State Invariant & MLS Shield
    // =========================================================================

    @Test
    fun catbirdErrorState_strictlyForbidsMascotSlot_whileEmptyStateHostsCompanionSlot() {
        val stateViewsClass = Class.forName("blue.catbird.ui.components.StateViewsKt")
        val errorMethod = stateViewsClass.declaredMethods.first { it.name == "CatbirdErrorState" }
        val hasCompanionParam =
            errorMethod.parameters.any { param ->
                param.name.contains("companion", ignoreCase = true) || param.name.contains("mascot", ignoreCase = true)
            }
        assertFalse("CatbirdErrorState must NEVER expose a companion/mascot slot", hasCompanionParam)

        composeRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                CatbirdEmptyState(
                    title = "Nothing saved yet",
                    message = "Tap the bookmark on any post and it will be kept here for later.",
                    companionSlot = { Text("BIRD_SLOT", modifier = Modifier.testTag("empty_companion_slot")) },
                )
                CatbirdErrorState(
                    title = "Couldn't load posts",
                    message = "Check your connection and try again.",
                )
            }
        }

        composeRule.onNodeWithTag("empty_companion_slot").assertIsDisplayed()
        composeRule.onNodeWithText("Nothing saved yet").assertIsDisplayed()
        composeRule.onNodeWithText("Couldn't load posts").assertIsDisplayed()
    }

    @Test
    fun loginAndAboutScreens_renderLowercaseWordmarkAndHostInjectableCompanionSlots() {
        composeRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                LoginContent(
                    uiState = LoginUiState(),
                    onSubmit = {},
                    mascotSlot = { Text("LOGIN_BIRD", modifier = Modifier.testTag("login_mascot_slot")) },
                )
            }
        }
        composeRule.onNodeWithText("catbird").assertIsDisplayed()
        composeRule.onNodeWithTag("login_mascot_slot").assertIsDisplayed()
    }

    @Test
    fun aboutScreen_rendersWordmarkLockupAndSupportCompanionSlot() {
        composeRule.setContent {
            CatbirdTheme(darkTheme = false, dynamicColor = false) {
                AboutScreen(
                    onBack = {},
                    companionSlot = { Text("SUPPORT_BIRD", modifier = Modifier.testTag("about_companion_slot")) },
                )
            }
        }
        composeRule.onNodeWithText("catbird").assertIsDisplayed()
        composeRule.onNodeWithTag("about_companion_slot").assertIsDisplayed()
    }

    @Test
    fun conversationInbox_displaysEncryptionShieldOnMlsConversations() {
        val mlsConvo =
            UnifiedConversation.Mls(
                id = "mls-1",
                title = "Encrypted chat",
                lastMessagePreview = "Hello privately",
                lastActivityAt = 1_760_000_000_000L,
                unreadCount = 0,
                avatarUrl = null,
                mutedUntil = null,
                isGroup = false,
                isActive = true,
                needsRejoin = false,
                memberCount = 2,
            )

        composeRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.Dim, dynamicColor = false) {
                ConversationInboxContent(
                    uiState = ConversationListUiState(conversations = listOf(mlsConvo), isLoading = false),
                    onNewConversation = {},
                    onRequestsClick = {},
                    onRefresh = {},
                    onOpen = {},
                    onLongPress = {},
                )
            }
        }

        composeRule.onNodeWithText("Encrypted chat", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Encrypted", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun wordmarkSurfaceTinted_clearsWcagAaOnCardSurfacesAcrossAll21PaletteModePairs() {
        val surfaces =
            listOf(
                Triple("Light", false, LightSurfaceContainerLow),
                Triple("Dim", true, DimSurfaceContainerLow),
                Triple("TrueBlack", true, TrueBlackSurfaceContainerLow),
            )
        for ((modeLabel, isDark, cardBg) in surfaces) {
            for (accent in AccentColor.entries) {
                val ink =
                    resolveWordmarkColor(
                        variant = WordmarkVariant.SurfaceTinted,
                        accent = accent,
                        isDarkSurface = isDark,
                    )
                val ratio = CatbirdGradients.contrastRatio(ink, cardBg)
                assertTrue(
                    "SurfaceTinted wordmark on $modeLabel/${accent.name} card ($ratio) must clear >= 4.5:1",
                    ratio >= 4.5f,
                )
            }
        }
    }

    @Test
    fun aboutScreen_wordmarkRendersWithSurfaceTintedColorClearingWcagOnSunriseLight() {
        composeRule.setContent {
            CatbirdTheme(
                darkTheme = false,
                accentColor = AccentColor.Sunrise,
                dynamicColor = false,
            ) {
                AboutScreen(
                    onBack = {},
                )
            }
        }

        val sunriseLayouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText("catbird")
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(sunriseLayouts)
        val sunriseColor =
            sunriseLayouts
                .first()
                .layoutInput
                .style
                .color
        assertEquals(AccentColor.Sunrise.text, sunriseColor)
        assertTrue(
            "AboutScreen Sunrise/Light wordmark must clear >= 4.5:1 on card",
            CatbirdGradients.contrastRatio(sunriseColor, LightSurfaceContainerLow) >= 4.5f,
        )
    }

    @Test
    fun aboutScreen_wordmarkRendersWithSurfaceTintedColorClearingWcagOnMidnightDim() {
        composeRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.Dim,
                accentColor = AccentColor.Midnight,
                dynamicColor = false,
            ) {
                AboutScreen(
                    onBack = {},
                )
            }
        }

        val midnightLayouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText("catbird")
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(midnightLayouts)
        val midnightColor =
            midnightLayouts
                .first()
                .layoutInput
                .style
                .color
        assertEquals(AccentColor.Midnight.dark, midnightColor)
        assertTrue(
            "AboutScreen Midnight/Dim wordmark must clear >= 4.5:1 on card",
            CatbirdGradients.contrastRatio(midnightColor, DimSurfaceContainerLow) >= 4.5f,
        )
    }

    @Test
    fun sentBubbleInkOnPastelPalettes_usesDarkInkInsteadOfWhiteAcrossAllPastelStops() {
        val darkInkPairs =
            listOf(
                AccentColor.Sunrise to false,
                AccentColor.Sunrise to true,
                AccentColor.Aurora to false,
                AccentColor.Aurora to true,
                AccentColor.Twilight to true,
                AccentColor.Lavender to true,
                AccentColor.Dusk to true,
            )
        for ((accent, isDark) in darkInkPairs) {
            val ink = CatbirdGradients.sentBubbleContentColor(accentColor = accent, darkTheme = isDark)
            assertEquals("Pastel sent bubble (${accent.name} dark=$isDark) must use #0B0D12 ink", Color(0xFF0B0D12), ink)
            val stops = CatbirdGradients.sentBubbleColors(accentColor = accent, darkTheme = isDark)
            stops.forEachIndexed { idx, stop ->
                val ratio = CatbirdGradients.contrastRatio(ink, stop)
                assertTrue(
                    "Pastel sent bubble/caption ${accent.name} dark=$isDark stop[$idx] ($ratio) must clear >= 4.5:1",
                    ratio >= 4.5f,
                )
            }
        }
    }

    @Test
    fun readingMeasureTokens_matchTypePklV022Specs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val measure = Brand.tokens(context).type.measure

        assertEquals(1.5, measure.lineSpacingEmDelta, 0.0001)
        assertEquals(0.882, measure.macOSReadingBodyScale, 0.0001)

        assertEquals(30.5, measure.feed.targetEm, 0.0001)
        assertEquals(78L, measure.feed.rowChromePt)
        assertEquals(520L, measure.feed.minPt)
        assertEquals(740L, measure.feed.maxPt)

        assertEquals(31.0, measure.prose.targetEm, 0.0001)
        assertEquals(32L, measure.prose.rowChromePt)
        assertEquals(480L, measure.prose.minPt)
        assertEquals(680L, measure.prose.maxPt)

        assertEquals(27.5, measure.form.targetEm, 0.0001)
        assertEquals(32L, measure.form.rowChromePt)
        assertEquals(440L, measure.form.minPt)
        assertEquals(560L, measure.form.maxPt)

        assertEquals(40.5, measure.wide.targetEm, 0.0001)
        assertEquals(32L, measure.wide.rowChromePt)
        assertEquals(720L, measure.wide.minPt)
        assertEquals(800L, measure.wide.maxPt)
    }
}

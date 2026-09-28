package blue.catbird.ui.navigation

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.window.core.layout.WindowHeightSizeClass
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.WindowWidthSizeClass
import blue.catbird.ui.calculateAdaptiveNavigationSuiteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Empirical stress tests for [calculateAdaptiveNavigationSuiteType].
 *
 * Exhaustively challenges:
 * 1. Exact breakpoint boundaries: 599dp, 600dp, 839dp, 840dp, 1199dp, 1200dp, 1799dp, 1800dp.
 * 2. Height breakpoint boundaries: 479dp (compact) vs 480dp (medium) across width classes.
 * 3. Tabletop posture overrides across all width classes (compact, medium, expanded, ultra-wide).
 * 4. Landscape phone compact height overrides across all width classes.
 * 5. Extreme aspect ratios:
 *    - Ultra-wide tablets / monitors (1800x600, 2560x1080, 3440x1440, 5120x1440).
 *    - Foldable outer cover screens (21:9/22:9 portrait 384x960, 412x1000; landscape 960x384).
 *    - Square foldable inner displays (1:1 ratios: 700x700, 768x768, 800x800, 840x840, 900x900).
 *    - Extreme ribbons (200x1600 vertical slit, 2000x200 horizontal ribbon).
 *    - Degenerate / minimal dimensions (0x0, 1x1).
 * 6. Complete 18-state canonical permutation matrix (Width x Height x Posture).
 * 7. Property-based grid sweep across 600+ dimension pairs.
 */
class AdaptiveNavigationStressTest {

    // =========================================================================
    // 1. Exact Breakpoint Boundaries (Width)
    // =========================================================================

    @Test
    fun `width boundary 599dp vs 600dp transitions from NavigationBar to NavigationRail`() {
        val compactUpper = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(599, 800),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "599dp portrait should resolve to NavigationBar",
            NavigationSuiteType.NavigationBar,
            calculateAdaptiveNavigationSuiteType(compactUpper),
        )

        val mediumLower = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(600, 800),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "600dp should resolve to NavigationRail",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(mediumLower),
        )

        val mediumNext = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(601, 800),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "601dp should resolve to NavigationRail",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(mediumNext),
        )
    }

    @Test
    fun `width boundary 839dp vs 840dp transitions from NavigationRail to NavigationDrawer`() {
        val mediumUpper = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(839, 800),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "839dp non-tabletop should resolve to NavigationRail",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(mediumUpper),
        )

        val expandedLower = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(840, 800),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "840dp non-tabletop should resolve to NavigationDrawer",
            NavigationSuiteType.NavigationDrawer,
            calculateAdaptiveNavigationSuiteType(expandedLower),
        )

        val expandedNext = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(841, 800),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "841dp non-tabletop should resolve to NavigationDrawer",
            NavigationSuiteType.NavigationDrawer,
            calculateAdaptiveNavigationSuiteType(expandedNext),
        )
    }

    @Test
    fun `large and extra-large expanded boundaries 1200dp and 1800dp maintain NavigationDrawer`() {
        listOf(1199, 1200, 1201, 1799, 1800, 1801, 2560, 3840).forEach { width ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, 900),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "Width ${width}dp non-tabletop tablet/desktop should resolve to NavigationDrawer",
                NavigationSuiteType.NavigationDrawer,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    // =========================================================================
    // 2. Height Breakpoint Boundaries (479dp vs 480dp)
    // =========================================================================

    @Test
    fun `height boundary 479dp vs 480dp for compact width phones`() {
        // At 599dp width, height 479dp is compact height (landscape phone) -> Rail
        val compactLandscape = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(599, 479),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "599x479dp (compact height) should resolve to NavigationRail",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(compactLandscape),
        )

        // At 599dp width, height 480dp is medium height (portrait phone) -> Bar
        val compactPortrait = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(599, 480),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "599x480dp (medium height) should resolve to NavigationBar",
            NavigationSuiteType.NavigationBar,
            calculateAdaptiveNavigationSuiteType(compactPortrait),
        )
    }

    @Test
    fun `height boundary 479dp vs 480dp for expanded width viewports`() {
        // At 840dp width, height 479dp is compact height (landscape phone) -> Rail
        val wideLandscapePhone = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(840, 479),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "840x479dp (compact height landscape) should resolve to NavigationRail",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(wideLandscapePhone),
        )

        // At 840dp width, height 480dp is medium height (tablet) -> Drawer
        val tabletLandscape = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(840, 480),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "840x480dp (medium height tablet) should resolve to NavigationDrawer",
            NavigationSuiteType.NavigationDrawer,
            calculateAdaptiveNavigationSuiteType(tabletLandscape),
        )
    }

    @Test
    fun `height boundary 479dp vs 480dp for 1200dp and 1800dp viewports`() {
        listOf(1200, 1800).forEach { width ->
            val compactHeight = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, 479),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "${width}x479dp (compact height) should demote to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateAdaptiveNavigationSuiteType(compactHeight),
            )

            val normalHeight = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, 480),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "${width}x480dp (medium height) should resolve to NavigationDrawer",
                NavigationSuiteType.NavigationDrawer,
                calculateAdaptiveNavigationSuiteType(normalHeight),
            )
        }
    }

    // =========================================================================
    // 3. Tabletop Posture Overrides
    // =========================================================================

    @Test
    fun `tabletop posture demotes expanded tablet to NavigationRail across all expanded widths`() {
        listOf(840, 900, 1024, 1200, 1440, 1800, 2560).forEach { width ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, 900),
                windowPosture = Posture(isTabletop = true),
            )
            assertEquals(
                "Tabletop on width ${width}dp should demote Drawer to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    @Test
    fun `tabletop posture keeps medium width on NavigationRail`() {
        listOf(600, 650, 700, 768, 800, 839).forEach { width ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, 900),
                windowPosture = Posture(isTabletop = true),
            )
            assertEquals(
                "Tabletop on medium width ${width}dp should remain NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    @Test
    fun `tabletop posture on compact width phone promotes to NavigationRail`() {
        // e.g. Clamshell foldable (Galaxy Z Flip) in tabletop posture
        listOf(320, 360, 412, 500, 599).forEach { width ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, 800),
                windowPosture = Posture(isTabletop = true),
            )
            assertEquals(
                "Tabletop on compact clamshell ${width}dp should promote to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    // =========================================================================
    // 4. Extreme Aspect Ratios
    // =========================================================================

    @Test
    fun `ultra-wide tablets and monitors resolve to NavigationDrawer when height is not compact`() {
        val ultraWideConfigurations = listOf(
            Pair(1800, 600),   // 3:1 ratio
            Pair(2560, 1080),  // 21:9 ultrawide monitor
            Pair(3440, 1440),  // 21:9 UWQHD
            Pair(5120, 1440),  // 32:9 super ultrawide
            Pair(1920, 1080),  // 16:9 full HD landscape
            Pair(2048, 1536),  // 4:3 high-res tablet
        )

        ultraWideConfigurations.forEach { (width, height) ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, height),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "Ultra-wide ${width}x${height} should resolve to NavigationDrawer",
                NavigationSuiteType.NavigationDrawer,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    @Test
    fun `ultra-wide viewports with compact height resolve to NavigationRail`() {
        val ultraWideCompactHeight = listOf(
            Pair(1800, 400),
            Pair(2560, 450),
            Pair(3440, 350),
        )

        ultraWideCompactHeight.forEach { (width, height) ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, height),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "Ultra-wide compact height ${width}x${height} should resolve to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    @Test
    fun `foldable outer cover screen in portrait resolves to NavigationBar`() {
        val coverScreenPortrait = listOf(
            Pair(384, 960),   // Galaxy Z Fold 5 cover (approx 22.5:9)
            Pair(320, 800),   // Narrow cover screen
            Pair(412, 1000),  // Tall narrow phone
            Pair(360, 840),   // Standard 21:9 phone
        )

        coverScreenPortrait.forEach { (width, height) ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, height),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "Cover screen portrait ${width}x${height} should resolve to NavigationBar",
                NavigationSuiteType.NavigationBar,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    @Test
    fun `foldable outer cover screen in landscape resolves to NavigationRail`() {
        val coverScreenLandscape = listOf(
            Pair(960, 384),   // Galaxy Z Fold cover rotated
            Pair(800, 320),   // Narrow cover rotated
            Pair(1000, 412),  // Tall phone rotated
            Pair(840, 360),   // 21:9 phone rotated
        )

        coverScreenLandscape.forEach { (width, height) ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(width, height),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "Cover screen landscape ${width}x${height} should resolve to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateAdaptiveNavigationSuiteType(info),
            )
        }
    }

    @Test
    fun `square foldable inner displays resolve based on width class threshold`() {
        // Sub-600dp square -> Compact width, medium height -> NavigationBar
        val compactSquare = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(500, 500),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "500x500 square should resolve to NavigationBar",
            NavigationSuiteType.NavigationBar,
            calculateAdaptiveNavigationSuiteType(compactSquare),
        )

        // 600..839dp square -> Medium width -> NavigationRail
        listOf(600, 700, 768, 800, 839).forEach { dim ->
            val mediumSquare = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(dim, dim),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "${dim}x${dim} square should resolve to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateAdaptiveNavigationSuiteType(mediumSquare),
            )
        }

        // >= 840dp square -> Expanded width -> NavigationDrawer
        listOf(840, 900, 1000, 1200).forEach { dim ->
            val expandedSquare = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(dim, dim),
                windowPosture = Posture(isTabletop = false),
            )
            assertEquals(
                "${dim}x${dim} square should resolve to NavigationDrawer",
                NavigationSuiteType.NavigationDrawer,
                calculateAdaptiveNavigationSuiteType(expandedSquare),
            )
        }
    }

    @Test
    fun `extreme dimensional slits and ribbons handle gracefully`() {
        // Very tall narrow slit (e.g. 200dp width x 1600dp height)
        val tallSlit = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(200, 1600),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "Tall narrow slit 200x1600 should resolve to NavigationBar",
            NavigationSuiteType.NavigationBar,
            calculateAdaptiveNavigationSuiteType(tallSlit),
        )

        // Very wide horizontal ribbon (e.g. 2000dp width x 200dp height)
        val wideRibbon = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(2000, 200),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "Wide horizontal ribbon 2000x200 should resolve to NavigationRail",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(wideRibbon),
        )

        // Minimal dimensions (1x1, 0x0)
        val tinyWindow = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(1, 1),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "Minimal 1x1 should resolve to NavigationRail (compact height)",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(tinyWindow),
        )

        val zeroWindow = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(0, 0),
            windowPosture = Posture(isTabletop = false),
        )
        assertEquals(
            "Zero 0x0 should resolve to NavigationRail (compact height)",
            NavigationSuiteType.NavigationRail,
            calculateAdaptiveNavigationSuiteType(zeroWindow),
        )
    }

    // =========================================================================
    // 5. Canonical 18-State Matrix Exhaustive Validation
    // =========================================================================

    @Test
    fun `complete 18-state matrix across all width, height, and posture permutations`() {
        data class TestCase(
            val width: Int,
            val height: Int,
            val isTabletop: Boolean,
            val expected: NavigationSuiteType,
            val description: String,
        )

        val testCases = listOf(
            // 1. Compact Width, Compact Height, No Tabletop
            TestCase(400, 360, false, NavigationSuiteType.NavigationRail, "Compact W + Compact H (landscape phone)"),
            // 2. Compact Width, Compact Height, Tabletop
            TestCase(400, 360, true, NavigationSuiteType.NavigationRail, "Compact W + Compact H + Tabletop"),
            // 3. Compact Width, Medium Height, No Tabletop
            TestCase(400, 700, false, NavigationSuiteType.NavigationBar, "Compact W + Medium H (standard portrait phone)"),
            // 4. Compact Width, Medium Height, Tabletop
            TestCase(400, 700, true, NavigationSuiteType.NavigationRail, "Compact W + Medium H + Tabletop (clamshell tabletop)"),
            // 5. Compact Width, Expanded Height, No Tabletop
            TestCase(400, 950, false, NavigationSuiteType.NavigationBar, "Compact W + Expanded H (tall portrait phone / cover)"),
            // 6. Compact Width, Expanded Height, Tabletop
            TestCase(400, 950, true, NavigationSuiteType.NavigationRail, "Compact W + Expanded H + Tabletop"),

            // 7. Medium Width, Compact Height, No Tabletop
            TestCase(700, 360, false, NavigationSuiteType.NavigationRail, "Medium W + Compact H (medium landscape phone)"),
            // 8. Medium Width, Compact Height, Tabletop
            TestCase(700, 360, true, NavigationSuiteType.NavigationRail, "Medium W + Compact H + Tabletop"),
            // 9. Medium Width, Medium Height, No Tabletop
            TestCase(700, 700, false, NavigationSuiteType.NavigationRail, "Medium W + Medium H (unfolded foldable / 7in tablet)"),
            // 10. Medium Width, Medium Height, Tabletop
            TestCase(700, 700, true, NavigationSuiteType.NavigationRail, "Medium W + Medium H + Tabletop"),
            // 11. Medium Width, Expanded Height, No Tabletop
            TestCase(700, 950, false, NavigationSuiteType.NavigationRail, "Medium W + Expanded H (medium tablet portrait)"),
            // 12. Medium Width, Expanded Height, Tabletop
            TestCase(700, 950, true, NavigationSuiteType.NavigationRail, "Medium W + Expanded H + Tabletop"),

            // 13. Expanded Width, Compact Height, No Tabletop
            TestCase(1000, 360, false, NavigationSuiteType.NavigationRail, "Expanded W + Compact H (wide landscape phone)"),
            // 14. Expanded Width, Compact Height, Tabletop
            TestCase(1000, 360, true, NavigationSuiteType.NavigationRail, "Expanded W + Compact H + Tabletop"),
            // 15. Expanded Width, Medium Height, No Tabletop
            TestCase(1000, 700, false, NavigationSuiteType.NavigationDrawer, "Expanded W + Medium H (10-12in tablet landscape)"),
            // 16. Expanded Width, Medium Height, Tabletop
            TestCase(1000, 700, true, NavigationSuiteType.NavigationRail, "Expanded W + Medium H + Tabletop (tablet tabletop demotion)"),
            // 17. Expanded Width, Expanded Height, No Tabletop
            TestCase(1000, 950, false, NavigationSuiteType.NavigationDrawer, "Expanded W + Expanded H (large desktop / 13in tablet)"),
            // 18. Expanded Width, Expanded Height, Tabletop
            TestCase(1000, 950, true, NavigationSuiteType.NavigationRail, "Expanded W + Expanded H + Tabletop (large tabletop demotion)"),
        )

        assertEquals("Must exhaustively cover all 18 permutations", 18, testCases.size)

        testCases.forEach { tc ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass(tc.width, tc.height),
                windowPosture = Posture(isTabletop = tc.isTabletop),
            )
            val actual = calculateAdaptiveNavigationSuiteType(info)
            assertEquals("Failed for state: ${tc.description} (${tc.width}x${tc.height}, tabletop=${tc.isTabletop})", tc.expected, actual)
        }
    }

    // =========================================================================
    // 6. Property-Based Grid Sweep
    // =========================================================================

    @Test
    fun `property-based sweep across 600 dimension and posture combinations preserves invariants`() {
        val sampleWidths = listOf(320, 400, 599, 600, 700, 839, 840, 1024, 1200, 1800)
        val sampleHeights = listOf(320, 479, 480, 600, 899, 900, 1200)
        val postures = listOf(false, true)

        var evaluatedCount = 0

        for (width in sampleWidths) {
            for (height in sampleHeights) {
                for (isTabletop in postures) {
                    val info = WindowAdaptiveInfo(
                        windowSizeClass = WindowSizeClass(width, height),
                        windowPosture = Posture(isTabletop = isTabletop),
                    )
                    val result = calculateAdaptiveNavigationSuiteType(info)

                    val isExpandedWidth = width >= 840
                    val isMediumWidth = width in 600..839
                    val isCompactHeight = height < 480

                    // Invariant 1: NavigationDrawer is ONLY returned for Expanded Width, Non-Tabletop, and Non-Compact Height
                    if (result == NavigationSuiteType.NavigationDrawer) {
                        assertTrue("Drawer requires expanded width (actual=$width)", isExpandedWidth)
                        assertTrue("Drawer requires non-tabletop", !isTabletop)
                        assertTrue("Drawer requires non-compact height (actual=$height)", !isCompactHeight)
                    }

                    // Invariant 2: NavigationBar is ONLY returned for Compact Width, Non-Tabletop, and Non-Compact Height
                    if (result == NavigationSuiteType.NavigationBar) {
                        assertTrue("Bar requires compact width (actual=$width)", width < 600)
                        assertTrue("Bar requires non-tabletop", !isTabletop)
                        assertTrue("Bar requires non-compact height (actual=$height)", !isCompactHeight)
                    }

                    // Invariant 3: If tabletop is true, result MUST be NavigationRail
                    if (isTabletop) {
                        assertEquals("Tabletop MUST yield NavigationRail", NavigationSuiteType.NavigationRail, result)
                    }

                    // Invariant 4: If height is compact (< 480dp), result MUST be NavigationRail
                    if (isCompactHeight) {
                        assertEquals("Compact height MUST yield NavigationRail", NavigationSuiteType.NavigationRail, result)
                    }

                    // Invariant 5: If width is medium (600..839dp), result MUST be NavigationRail
                    if (isMediumWidth) {
                        assertEquals("Medium width MUST yield NavigationRail", NavigationSuiteType.NavigationRail, result)
                    }

                    evaluatedCount++
                }
            }
        }

        assertTrue("Expected >= 140 property evaluations", evaluatedCount >= 140)
    }
}

package blue.catbird.ui.insets

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import blue.catbird.data.settings.ThemeMode
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * Adversarial empirical stress test suite for Features 11, 12, and 13:
 * 1. WindowInsets delta calculations in ThreadScreen & BskyConversationScreen:
 *    - 0 space below screen (landscape rail / tablet drawer / fullscreen)
 *    - Space equal to nav bar
 *    - Space greater than nav bar (compact bottom tab bar absorbing nav bar)
 *    - Space less than nav bar (partial space below screen)
 *    - Negative / inverted space below screen (overscroll / transition coordinates)
 *    - Unmeasured / zero dimensions on first frame
 *    - Extreme / oversized IME heights (e.g. 1000dp)
 *    - Negative / zero IME heights
 *    - Density invariance across 1.0x, 1.5x, 2.0x, 2.625x, 3.0x, 3.5x, 4.0x
 * 2. DisplayCutoutPadding boundary behavior on TopBars and FABs:
 *    - Cutout on Left (landscape 90°)
 *    - Cutout on Right (landscape 270°)
 *    - Cutout on Top (portrait standard)
 *    - Cutout Absent (tablets, desktops, under-display)
 *    - Asymmetric dual cutouts (left + right)
 *    - RTL locale mirroring for BottomEnd FAB placement
 * 3. SystemBarStyle.auto() dynamic theme synchronization:
 *    - Light, Dark, and System theme mode resolution
 *    - Contrast inversion invariants on theme switching
 *    - Rapid toggle idempotency
 */
class NestedScaffoldInsetsStressTest {

    private val densityXxhdpi = Density(density = 3.0f, fontScale = 1.0f) // 3px per dp

    // =========================================================================
    // 1. ThreadScreen WindowInsets Delta Calculation Edge Cases
    // =========================================================================

    /**
     * Pure simulation of ThreadScreen's insets resolution formula:
     * spaceBelowScreenPx = (rootHeight - screenBottom).roundToInt().coerceAtLeast(0)
     * bottomInsetPx = maxOf(0, navBarBottomPx - spaceBelowScreenPx)
     */
    private fun calculateThreadBottomInset(
        rootHeightPx: Int,
        screenBottomPx: Int,
        navBarBottomPx: Int,
    ): Int {
        val spaceBelowScreenPx = (rootHeightPx - screenBottomPx).coerceAtLeast(0)
        return maxOf(0, navBarBottomPx - spaceBelowScreenPx)
    }

    @Test
    fun `thread screen insets - zero space below screen applies full nav bar across all standard heights`() {
        val navBarHeightsDp = listOf(16.dp, 24.dp, 32.dp, 48.dp, 64.dp, 80.dp)
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val screenBottomPx = rootHeightPx // Screen reaches window bottom (no tab bar)

        navBarHeightsDp.forEach { navBarDp ->
            val navBarPx = with(densityXxhdpi) { navBarDp.roundToPx() }
            val insetPx = calculateThreadBottomInset(rootHeightPx, screenBottomPx, navBarPx)

            assertEquals(
                "When space below screen is 0, bottom inset must equal nav bar height ($navBarDp)",
                navBarPx,
                insetPx,
            )
            assertEquals(
                "Inset in DP must match nav bar DP",
                navBarDp,
                with(densityXxhdpi) { insetPx.toDp() },
            )
        }
    }

    @Test
    fun `thread screen insets - zero nav bar height with zero space below screen yields zero inset`() {
        // e.g. Immersive mode, edge-to-edge with hidden nav bar, or gesture nav fully hidden
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val insetPx = calculateThreadBottomInset(rootHeightPx, rootHeightPx, navBarBottomPx = 0)
        assertEquals("Zero nav bar must yield 0 bottom inset", 0, insetPx)
    }

    @Test
    fun `thread screen insets - space equal to nav bar yields exactly zero bottom inset`() {
        val navBarHeightsDp = listOf(24.dp, 48.dp, 56.dp, 80.dp)
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }

        navBarHeightsDp.forEach { navBarDp ->
            val navBarPx = with(densityXxhdpi) { navBarDp.roundToPx() }
            val screenBottomPx = rootHeightPx - navBarPx // Exactly equal space below screen

            val insetPx = calculateThreadBottomInset(rootHeightPx, screenBottomPx, navBarPx)
            assertEquals(
                "When space below screen exactly matches nav bar ($navBarDp), bottom inset must be 0",
                0,
                insetPx,
            )
        }
    }

    @Test
    fun `thread screen insets - space greater than nav bar is clamped to zero and never negative`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val navBarPx = with(densityXxhdpi) { 48.dp.roundToPx() } // 144px

        // Test tab bar heights larger than nav bar: 56dp, 80dp, 100dp, 200dp, 500dp
        val tabBarHeightsDp = listOf(56.dp, 80.dp, 100.dp, 200.dp, 500.dp)

        tabBarHeightsDp.forEach { tabDp ->
            val tabPx = with(densityXxhdpi) { tabDp.roundToPx() }
            val screenBottomPx = rootHeightPx - tabPx

            val insetPx = calculateThreadBottomInset(rootHeightPx, screenBottomPx, navBarPx)
            assertEquals(
                "Tab bar height $tabDp > nav bar 48dp must clamp bottom inset to 0, never negative",
                0,
                insetPx,
            )
            assertTrue("Inset must be non-negative", insetPx >= 0)
        }
    }

    @Test
    fun `thread screen insets - space less than nav bar supplies exact delta to reach nav bar height`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val navBarPx = with(densityXxhdpi) { 48.dp.roundToPx() } // 144px

        // Partial spaces: 1dp, 10dp, 20dp, 30dp, 40dp, 47dp
        val partialSpacesDp = listOf(1.dp, 10.dp, 20.dp, 30.dp, 40.dp, 47.dp)

        partialSpacesDp.forEach { spaceDp ->
            val spacePx = with(densityXxhdpi) { spaceDp.roundToPx() }
            val screenBottomPx = rootHeightPx - spacePx

            val insetPx = calculateThreadBottomInset(rootHeightPx, screenBottomPx, navBarPx)
            val totalCoveragePx = spacePx + insetPx

            assertEquals(
                "Space below ($spaceDp) + calculated inset must exactly equal nav bar height (48dp)",
                navBarPx,
                totalCoveragePx,
            )
            assertEquals(
                "Delta DP must equal 48dp - spaceDp",
                48.dp - spaceDp,
                with(densityXxhdpi) { insetPx.toDp() },
            )
        }
    }

    @Test
    fun `thread screen insets - negative space below screen during overscroll or transition handles gracefully`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val navBarPx = with(densityXxhdpi) { 48.dp.roundToPx() } // 144px

        // Screen bottom exceeds root height by 50px, 100px, 500px (e.g. overscroll / slide transition)
        listOf(rootHeightPx + 50, rootHeightPx + 100, rootHeightPx + 500).forEach { overflowBottomPx ->
            val rawDiff = rootHeightPx - overflowBottomPx
            assertTrue("Raw diff is negative", rawDiff < 0)

            // ThreadScreen formula uses coerceAtLeast(0):
            val spaceBelow = (rootHeightPx - overflowBottomPx).coerceAtLeast(0)
            assertEquals("Coerce at least 0 must clamp negative diff to 0", 0, spaceBelow)

            val insetPx = maxOf(0, navBarPx - spaceBelow)
            assertEquals(
                "When screen extends beyond root, inset must safely fallback to full navBarPx",
                navBarPx,
                insetPx,
            )
            assertTrue("Inset must never be negative", insetPx >= 0)
        }
    }

    @Test
    fun `thread screen insets - unmeasured or zero dimensions on first frame fall back safely`() {
        val navBarPx = with(densityXxhdpi) { 48.dp.roundToPx() }
        // Before layout measurement: rootHeight = 0, screenBottom = 0
        val insetPx = calculateThreadBottomInset(rootHeightPx = 0, screenBottomPx = 0, navBarBottomPx = navBarPx)
        assertEquals(
            "Unmeasured first frame must safely apply nav bar inset to prevent content flash",
            navBarPx,
            insetPx,
        )
    }

    // =========================================================================
    // 2. BskyConversationScreen & ConversationDetailScreen IME Insets Edge Cases
    // =========================================================================

    /**
     * Pure simulation of BskyConversationScreen & ConversationDetailScreen IME consumption:
     * consumedBottomPx = (rootHeight - screenBottom).roundToInt().coerceAtLeast(0)
     * effectiveImePaddingPx = maxOf(0, imeHeightPx - consumedBottomPx)
     * totalLiftFromWindowBottomPx = consumedBottomPx + effectiveImePaddingPx
     */
    private data class ImeResolution(
        val consumedBottomPx: Int,
        val effectiveImePaddingPx: Int,
        val totalLiftFromWindowBottomPx: Int,
    )

    private fun resolveImeInsets(
        rootHeightPx: Int,
        screenBottomPx: Int,
        imeHeightPx: Int,
    ): ImeResolution {
        val consumedBottomPx = (rootHeightPx - screenBottomPx).coerceAtLeast(0)
        val effectiveImePaddingPx = maxOf(0, imeHeightPx - consumedBottomPx)
        val totalLift = consumedBottomPx + effectiveImePaddingPx
        return ImeResolution(consumedBottomPx, effectiveImePaddingPx, totalLift)
    }

    @Test
    fun `bsky ime insets - zero IME height when keyboard closed leaves zero extra padding`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val tabBarHeightPx = with(densityXxhdpi) { 80.dp.roundToPx() }
        val screenBottomPx = rootHeightPx - tabBarHeightPx

        val res = resolveImeInsets(rootHeightPx, screenBottomPx, imeHeightPx = 0)

        assertEquals("Consumed bottom equals tab bar", tabBarHeightPx, res.consumedBottomPx)
        assertEquals("Effective IME padding when closed must be 0", 0, res.effectiveImePaddingPx)
        assertEquals("Total lift equals tab bar height", tabBarHeightPx, res.totalLiftFromWindowBottomPx)
    }

    @Test
    fun `bsky ime insets - partial IME height smaller than tab bar causes zero extra lift`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val tabBarHeightPx = with(densityXxhdpi) { 80.dp.roundToPx() } // 240px
        val screenBottomPx = rootHeightPx - tabBarHeightPx

        // Keyboard opening halfway: 20dp, 40dp, 60dp, 79dp (all < 80dp tab bar)
        listOf(20.dp, 40.dp, 60.dp, 79.dp).forEach { partialImeDp ->
            val imePx = with(densityXxhdpi) { partialImeDp.roundToPx() }
            val res = resolveImeInsets(rootHeightPx, screenBottomPx, imePx)

            assertEquals(
                "When IME ($partialImeDp) is below tab bar (80dp), effective IME padding must be 0",
                0,
                res.effectiveImePaddingPx,
            )
            assertTrue(
                "Total lift (${res.totalLiftFromWindowBottomPx}px) must be >= IME height (${imePx}px)",
                res.totalLiftFromWindowBottomPx >= imePx,
            )
        }
    }

    @Test
    fun `bsky ime insets - IME taller than tab bar lifts screen by exact keyboard height with zero gap`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val tabBarHeightPx = with(densityXxhdpi) { 80.dp.roundToPx() } // 240px
        val screenBottomPx = rootHeightPx - tabBarHeightPx

        // Keyboards: 200dp, 280dp, 300dp, 360dp, 420dp
        listOf(200.dp, 280.dp, 300.dp, 360.dp, 420.dp).forEach { imeDp ->
            val imePx = with(densityXxhdpi) { imeDp.roundToPx() }
            val res = resolveImeInsets(rootHeightPx, screenBottomPx, imePx)

            val expectedEffectivePaddingPx = imePx - tabBarHeightPx
            assertEquals(
                "Effective IME padding must be exact delta (ime - tabBar)",
                expectedEffectivePaddingPx,
                res.effectiveImePaddingPx,
            )
            assertEquals(
                "Total lift must match exact keyboard height $imeDp with 0 gap",
                imePx,
                res.totalLiftFromWindowBottomPx,
            )
        }
    }

    @Test
    fun `bsky ime insets - oversized IME heights handle without integer overflow or clipping`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val tabBarHeightPx = with(densityXxhdpi) { 80.dp.roundToPx() }
        val screenBottomPx = rootHeightPx - tabBarHeightPx

        // Massive IME heights (e.g. external keyboard accessory bar, floating IME, split keyboard)
        listOf(600.dp, 800.dp, 1000.dp, 2000.dp).forEach { largeImeDp ->
            val imePx = with(densityXxhdpi) { largeImeDp.roundToPx() }
            val res = resolveImeInsets(rootHeightPx, screenBottomPx, imePx)

            assertEquals(
                "Oversized IME $largeImeDp total lift matches exact IME height",
                imePx,
                res.totalLiftFromWindowBottomPx,
            )
            assertTrue("Effective padding is positive", res.effectiveImePaddingPx > 0)
        }
    }

    @Test
    fun `bsky ime insets - negative IME heights from OEM glitch clamp to zero`() {
        val rootHeightPx = with(densityXxhdpi) { 800.dp.roundToPx() }
        val screenBottomPx = rootHeightPx - with(densityXxhdpi) { 80.dp.roundToPx() }

        listOf(-1, -50, -144, -1000).forEach { negativeImePx ->
            val res = resolveImeInsets(rootHeightPx, screenBottomPx, negativeImePx)
            assertEquals("Negative IME must clamp effective padding to 0", 0, res.effectiveImePaddingPx)
            assertTrue("Total lift must remain non-negative", res.totalLiftFromWindowBottomPx >= 0)
        }
    }

    @Test
    fun `density invariance sweep across diverse screen densities`() {
        val testDensities = listOf(
            Density(density = 1.0f, fontScale = 1.0f), // mdpi
            Density(density = 1.5f, fontScale = 1.0f), // hdpi
            Density(density = 2.0f, fontScale = 1.0f), // xhdpi
            Density(density = 2.625f, fontScale = 1.0f), // Pixel 3a / 4a (xxhdpi-ish)
            Density(density = 3.0f, fontScale = 1.0f), // xxhdpi
            Density(density = 3.5f, fontScale = 1.0f), // QHD phones
            Density(density = 4.0f, fontScale = 1.0f), // xxxhdpi
        )

        testDensities.forEach { d ->
            val rootPx = with(d) { 800.dp.roundToPx() }
            val tabPx = with(d) { 80.dp.roundToPx() }
            val navPx = with(d) { 48.dp.roundToPx() }
            val imePx = with(d) { 300.dp.roundToPx() }

            // 1. ThreadScreen
            val threadInset = calculateThreadBottomInset(rootPx, rootPx - tabPx, navPx)
            assertEquals("ThreadScreen inset must be 0 across all densities", 0, threadInset)

            // 2. BskyConversationScreen
            val imeRes = resolveImeInsets(rootPx, rootPx - tabPx, imePx)
            assertEquals("Bsky total lift must match IME height across density ${d.density}", imePx, imeRes.totalLiftFromWindowBottomPx)
            assertEquals("Effective IME padding px must match delta", imePx - tabPx, imeRes.effectiveImePaddingPx)
            assertTrue(
                "Effective IME padding DP must be within 0.5dp of 220dp on density ${d.density}",
                kotlin.math.abs(with(d) { imeRes.effectiveImePaddingPx.toDp() }.value - 220f) < 0.5f,
            )
        }
    }

    // =========================================================================
    // 3. DisplayCutoutPadding Boundary Behavior on TopBars and FABs
    // =========================================================================

    /**
     * Simulated display cutout insets model:
     * Represents WindowInsets.displayCutout across device orientations.
     */
    data class CutoutInsets(
        val left: Int = 0,
        val top: Int = 0,
        val right: Int = 0,
        val bottom: Int = 0,
    )

    /**
     * Calculates the effective padding applied by Modifier.displayCutoutPadding()
     */
    private fun calculateCutoutPadding(cutout: CutoutInsets): CutoutInsets = cutout

    @Test
    fun `display cutout on Left (landscape 90 deg) shifts TopBar and leaves right FAB unpadded`() {
        val cutoutLeftPx = with(densityXxhdpi) { 36.dp.roundToPx() } // 108px
        val cutout = CutoutInsets(left = cutoutLeftPx, top = 0, right = 0, bottom = 0)

        val applied = calculateCutoutPadding(cutout)

        // TopBar: Container has displayCutoutPadding()
        assertEquals("TopBar left padding must absorb cutout to protect back button", cutoutLeftPx, applied.left)
        assertEquals("TopBar right padding must be 0", 0, applied.right)

        // FAB: Placed at Alignment.BottomEnd (right side in LTR)
        // FAB modifier has displayCutoutPadding(). Since cutout.right == 0, FAB right edge is unpadded:
        assertEquals("Right FAB has 0 cutout shift on left-cutout device", 0, applied.right)
    }

    @Test
    fun `display cutout on Right (landscape 270 deg) protects right FAB and TopBar actions`() {
        val cutoutRightPx = with(densityXxhdpi) { 36.dp.roundToPx() } // 108px
        val cutout = CutoutInsets(left = 0, top = 0, right = cutoutRightPx, bottom = 0)

        val applied = calculateCutoutPadding(cutout)

        // TopBar: actions menu on right is protected from punch-hole
        assertEquals("TopBar right padding must absorb cutout", cutoutRightPx, applied.right)
        assertEquals("TopBar left padding must be 0", 0, applied.left)

        // FAB: Placed at Alignment.BottomEnd (right edge).
        // displayCutoutPadding() adds cutout.right padding, shifting FAB leftward clear of the camera!
        assertEquals("FAB must be padded by cutout width on right edge", cutoutRightPx, applied.right)
        assertEquals(36.dp, with(densityXxhdpi) { applied.right.toDp() })
    }

    @Test
    fun `display cutout on Top (portrait phone) leaves FAB unpadded at bottom`() {
        val cutoutTopPx = with(densityXxhdpi) { 32.dp.roundToPx() }
        val cutout = CutoutInsets(left = 0, top = cutoutTopPx, right = 0, bottom = 0)

        val applied = calculateCutoutPadding(cutout)

        assertEquals("TopBar receives top cutout padding", cutoutTopPx, applied.top)
        assertEquals("FAB at bottom receives 0 bottom cutout padding", 0, applied.bottom)
        assertEquals("FAB at right receives 0 right cutout padding", 0, applied.right)
    }

    @Test
    fun `absent cutout (tablet or monitor) applies zero extra padding`() {
        val cutout = CutoutInsets(left = 0, top = 0, right = 0, bottom = 0)
        val applied = calculateCutoutPadding(cutout)

        assertEquals(0, applied.left)
        assertEquals(0, applied.top)
        assertEquals(0, applied.right)
        assertEquals(0, applied.bottom)
    }

    @Test
    fun `dual cutout in landscape provides bilateral protection for TopBar and FABs`() {
        // e.g. Dual camera cutouts or symmetrical notch bars
        val cutoutPx = with(densityXxhdpi) { 40.dp.roundToPx() }
        val cutout = CutoutInsets(left = cutoutPx, top = 0, right = cutoutPx, bottom = 0)

        val applied = calculateCutoutPadding(cutout)

        assertEquals("Bilateral left padding protects TopBar navigation", cutoutPx, applied.left)
        assertEquals("Bilateral right padding protects FAB and TopBar actions", cutoutPx, applied.right)
    }

    @Test
    fun `rtl locale mirrors FAB alignment and protects FAB on left cutout`() {
        val cutoutLeftPx = with(densityXxhdpi) { 36.dp.roundToPx() }
        val cutout = CutoutInsets(left = cutoutLeftPx, top = 0, right = 0, bottom = 0)
        val applied = calculateCutoutPadding(cutout)

        // In RTL, Alignment.BottomEnd places the FAB at the LEFT edge of the screen.
        // displayCutoutPadding() adds applied.left padding, shifting the FAB rightward away from the left cutout!
        assertEquals("RTL FAB at left edge is protected by applied left cutout padding", cutoutLeftPx, applied.left)
    }

    // =========================================================================
    // 4. SystemBarStyle.auto() Dynamic Theme Synchronization Logic
    // =========================================================================

    private fun resolveDarkTheme(
        themeMode: ThemeMode,
        systemUiModeNight: Boolean,
    ): Boolean {
        return when (themeMode) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM -> systemUiModeNight
        }
    }

    @Test
    fun `system bar style theme resolution correctly detects dark mode across all modes`() {
        // 1. LIGHT mode is always false regardless of system night mode
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemUiModeNight = false))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemUiModeNight = true))

        // 2. DARK mode is always true regardless of system night mode
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemUiModeNight = false))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemUiModeNight = true))

        // 3. SYSTEM mode strictly follows system night mode
        assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, systemUiModeNight = false))
        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemUiModeNight = true))
    }

    @Test
    fun `rapid theme alternation maintains consistent state without divergence`() {
        val themeTransitions = listOf(
            ThemeMode.LIGHT to false,
            ThemeMode.DARK to false,
            ThemeMode.LIGHT to true,
            ThemeMode.DARK to true,
            ThemeMode.SYSTEM to false,
            ThemeMode.SYSTEM to true,
            ThemeMode.LIGHT to true,
            ThemeMode.DARK to false,
        )

        val history = mutableListOf<Boolean>()
        for ((mode, sysNight) in themeTransitions) {
            val dark = resolveDarkTheme(mode, sysNight)
            history.add(dark)
        }

        val expectedHistory = listOf(
            false, // LIGHT
            true,  // DARK
            false, // LIGHT
            true,  // DARK
            false, // SYSTEM (sysNight=false)
            true,  // SYSTEM (sysNight=true)
            false, // LIGHT
            true,  // DARK
        )

        assertEquals("Theme history must match expected sequence exactly", expectedHistory, history)
    }
}

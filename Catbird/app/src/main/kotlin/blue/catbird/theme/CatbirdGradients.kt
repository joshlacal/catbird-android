package blue.catbird.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/**
 * Canonical 135° Catbird brand gradients (docs/brand/DESIGN_SYSTEM.md §4.1 & §4.3).
 *
 * The default Catbird gradient (`#5192FF -> #7FAEFF`) is constant across light and
 * dark modes for decorative/hero/icon surfaces. For text-bearing sent chat bubbles,
 * [sentBubbleBrush] and [sentBubbleContentColor] pair the active palette's 135° sweep
 * with contrast-verified stops and WCAG-compliant foreground ink (`onAccentLight` /
 * `onAccentDark`).
 */
object CatbirdGradients {
    /** WCAG 2.1 AA for normal-size text (16sp body, 14sp captions): 4.5:1 for every ink. */
    internal const val MIN_BUBBLE_INK_CONTRAST = 4.5f
    private const val MIN_DARK_INK_CONTRAST = 4.5f

    /** How far past the end stop (toward the deep anchor) the start stop sits when both clamp. */
    private const val START_STOP_DEEPENING = 0.35f
    private const val CONTRAST_SEARCH_STEPS = 20

    /** Canonical Catbird 135° brand gradient stops (`#5192FF -> #7FAEFF`). */
    val CatbirdBrandStops: List<Color> =
        listOf(
            AccentColor.Catbird.seed,
            AccentColor.Catbird.gradientPartner,
        )

    /** Unmodified 135° gradient stops (`accentLight -> gradientPartner`) for [accentColor]. */
    fun brandGradientColors(accentColor: AccentColor = AccentColor.Catbird): List<Color> =
        listOf(accentColor.seed, accentColor.gradientPartner)

    /**
     * Canonical 135° linear gradient (`top-left -> bottom-right`) for [accentColor].
     * Defaults to the constant Catbird blue gradient (`#5192FF -> #7FAEFF`).
     */
    fun brandGradient(accentColor: AccentColor = AccentColor.Catbird): Brush =
        Brush.linearGradient(
            colors = brandGradientColors(accentColor),
            start = Offset.Zero,
            end = Offset.Infinite,
        )

    /**
     * WCAG-verified foreground ink color rendered over [sentBubbleBrush] for the given
     * [accentColor] and [darkTheme] mode.
     */
    fun sentBubbleContentColor(
        accentColor: AccentColor = AccentColor.Catbird,
        darkTheme: Boolean = false,
    ): Color = if (darkTheme) accentColor.onAccentDark else accentColor.onAccentLight

    /**
     * 135° gradient stops for sent chat bubbles. Preserves the active palette's brand
     * gradient while clamping bright stops just enough for [sentBubbleContentColor] to
     * clear WCAG AA contrast across the entire bubble in both light and dark modes.
     */
    fun sentBubbleColors(
        accentColor: AccentColor = AccentColor.Catbird,
        darkTheme: Boolean = false,
    ): List<Color> {
        val ink = sentBubbleContentColor(accentColor = accentColor, darkTheme = darkTheme)
        return if (ink.luminance() > 0.5f) {
            whiteInkSentBubbleColors(accentColor = accentColor, darkTheme = darkTheme, ink = ink)
        } else {
            darkInkSentBubbleColors(accentColor = accentColor, darkTheme = darkTheme, ink = ink)
        }
    }

    /** 135° brand gradient [Brush] tuned for sent chat bubbles in light and dark modes. */
    fun sentBubbleBrush(
        accentColor: AccentColor = AccentColor.Catbird,
        darkTheme: Boolean = false,
    ): Brush =
        Brush.linearGradient(
            colors = sentBubbleColors(accentColor = accentColor, darkTheme = darkTheme),
            start = Offset.Zero,
            end = Offset.Infinite,
        )

    /** Chrome container color for the M3 Expressive compose FAB. */
    fun composeFabContainerColor(
        accentColor: AccentColor = AccentColor.Catbird,
        darkTheme: Boolean = false,
    ): Color = if (darkTheme) accentColor.dark else accentColor.seed

    /** Guaranteed WCAG-compliant foreground ink for [composeFabContainerColor]. */
    fun composeFabContentColor(
        accentColor: AccentColor = AccentColor.Catbird,
        darkTheme: Boolean = false,
    ): Color = if (darkTheme) accentColor.onAccentDark else accentColor.onAccentLight

    internal fun contrastRatio(
        foreground: Color,
        background: Color,
    ): Float {
        val l1 = foreground.luminance()
        val l2 = background.luminance()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun darkInkSentBubbleColors(
        accentColor: AccentColor,
        darkTheme: Boolean,
        ink: Color,
    ): List<Color> {
        val baseStart =
            if (darkTheme) {
                lerp(accentColor.seed, accentColor.dark, 0.55f)
            } else {
                accentColor.seed
            }
        val start = ensureStopContrast(baseStart, ink, Color.White, MIN_DARK_INK_CONTRAST)
        val end = ensureStopContrast(accentColor.gradientPartner, ink, Color.White, MIN_DARK_INK_CONTRAST)
        return listOf(start, end)
    }

    /**
     * White ink: both stops are deepened (toward the palette's text color, then toward a
     * darker anchor if needed) until white clears 4.5:1. The start stop is kept deeper than
     * the end stop so the 135° sweep stays visible instead of collapsing to one solid color.
     */
    private fun whiteInkSentBubbleColors(
        accentColor: AccentColor,
        darkTheme: Boolean,
        ink: Color,
    ): List<Color> {
        val deepAnchor = lerp(accentColor.text, Color.Black, 0.35f)
        val endNeedsDeepening = contrastRatio(ink, accentColor.gradientPartner) < MIN_BUBBLE_INK_CONTRAST
        val startCandidate =
            if (endNeedsDeepening) {
                lerp(accentColor.seed, accentColor.text, if (darkTheme) 0.45f else 0.40f)
            } else {
                accentColor.seed
            }
        val clampedEnd = ensureStopContrast(accentColor.gradientPartner, ink, accentColor.seed, MIN_BUBBLE_INK_CONTRAST)
        val end = ensureWhiteInkStop(clampedEnd, ink, accentColor.text, deepAnchor)
        val start = ensureWhiteInkStop(startCandidate, ink, accentColor.text, deepAnchor)
        val deeperStart =
            if (contrastRatio(ink, start) <= contrastRatio(ink, end)) {
                // Darker = higher contrast against white ink, so this only moves further past 4.5:1.
                lerp(end, deepAnchor, START_STOP_DEEPENING)
            } else {
                start
            }
        return listOf(deeperStart, end)
    }

    private fun ensureWhiteInkStop(
        stop: Color,
        ink: Color,
        toward: Color,
        deepAnchor: Color,
    ): Color {
        val viaText = ensureStopContrast(stop, ink, toward, MIN_BUBBLE_INK_CONTRAST)
        if (contrastRatio(ink, viaText) >= MIN_BUBBLE_INK_CONTRAST) return viaText
        val viaAnchor = ensureStopContrast(viaText, ink, deepAnchor, MIN_BUBBLE_INK_CONTRAST)
        return if (contrastRatio(ink, viaAnchor) >= MIN_BUBBLE_INK_CONTRAST) {
            viaAnchor
        } else {
            ensureStopContrast(viaAnchor, ink, Color.Black, MIN_BUBBLE_INK_CONTRAST)
        }
    }

    private fun ensureStopContrast(
        stop: Color,
        ink: Color,
        toward: Color,
        minRatio: Float,
    ): Color {
        if (contrastRatio(ink, stop) >= minRatio) return stop
        return (1..CONTRAST_SEARCH_STEPS)
            .asSequence()
            .map { step -> lerp(stop, toward, step.toFloat() / CONTRAST_SEARCH_STEPS.toFloat()) }
            .firstOrNull { candidate -> contrastRatio(ink, candidate) >= minRatio }
            ?: toward
    }
}

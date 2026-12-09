package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.R
import blue.catbird.theme.AccentColor
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.LocalAccentColor
import blue.catbird.theme.catbirdWordmarkTextStyle

/** Canonical lowercase wordmark string per docs/brand/08-components/wordmark.md. */
const val CATBIRD_WORDMARK_TEXT = "catbird"

/** Minimum legible font size (sp) below which the wordmark loses its 125% width clarity. */
const val CATBIRD_WORDMARK_MIN_SIZE_SP = 16f

/** Approximate x-height ratio for Roboto Flex Black at 125% width (used for clear space). */
internal const val WORDMARK_X_HEIGHT_RATIO = 0.52f

/** Approximate cap-height ratio for Roboto Flex Black at 125% width (used for icon sizing). */
internal const val WORDMARK_CAP_HEIGHT_RATIO = 0.72f

/** Icon height multiplier relative to wordmark cap height per wordmark.md. */
internal const val LOCKUP_ICON_CAP_HEIGHT_MULTIPLIER = 1.2f

enum class WordmarkVariant {
    /** Active palette chrome accent (`#5192FF` for Catbird default) on light or neutral surfaces. */
    BrandAccent,

    /** Pure white (`#FFFFFF`) reversed on dark surfaces or over the brand gradient. */
    ReversedOnDark,

    /** Surface-adapted accent/foreground tint that clears WCAG AA-normal on Light, Dim, and True Black. */
    SurfaceTinted,
}

enum class LockupOrientation {
    /** Leading icon left of the wordmark, separated by 1x wordmark x-height. */
    Horizontal,

    /** Icon centered above the wordmark, separated by 1x wordmark cap-height. */
    Stacked,
}

/** Computes minimum clear-space padding (= wordmark x-height) for [fontSize]. */
fun wordmarkClearSpace(fontSize: TextUnit): Dp {
    val clampedSp = fontSize.value.coerceAtLeast(CATBIRD_WORDMARK_MIN_SIZE_SP)
    return (clampedSp * WORDMARK_X_HEIGHT_RATIO).dp
}

/** Computes canonical lockup icon size (= 1.2x cap-height) for [fontSize]. */
fun wordmarkLockupIconSize(fontSize: TextUnit): Dp {
    val clampedSp = fontSize.value.coerceAtLeast(CATBIRD_WORDMARK_MIN_SIZE_SP)
    return (clampedSp * WORDMARK_CAP_HEIGHT_RATIO * LOCKUP_ICON_CAP_HEIGHT_MULTIPLIER).dp
}

/** Resolves the rendered foreground ink for [CatbirdWordmark] per [WordmarkVariant]. */
internal fun resolveWordmarkColor(
    variant: WordmarkVariant,
    accent: AccentColor,
    isDarkSurface: Boolean,
): Color =
    when (variant) {
        WordmarkVariant.BrandAccent -> accent.seed
        WordmarkVariant.ReversedOnDark -> Color.White
        WordmarkVariant.SurfaceTinted -> if (isDarkSurface) accent.dark else accent.text
    }

/**
 * Canonical Catbird typographic wordmark (`docs/brand/08-components/wordmark.md`).
 *
 * Always renders lowercase `"catbird"` in Roboto Flex Black (weight 900, `wdth=125`,
 * `-0.02em` tracking) with no stroke, outline, drop shadow, rotation, or skew.
 */
@Composable
fun CatbirdWordmark(
    modifier: Modifier = Modifier,
    variant: WordmarkVariant = WordmarkVariant.BrandAccent,
    fontSize: TextUnit = 34.sp,
    includeClearSpace: Boolean = false,
) {
    val clampedSize = fontSize.value.coerceAtLeast(CATBIRD_WORDMARK_MIN_SIZE_SP).sp
    val accent = LocalAccentColor.current
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val color = resolveWordmarkColor(variant = variant, accent = accent, isDarkSurface = isDarkSurface)
    val paddingModifier =
        if (includeClearSpace) {
            Modifier.padding(wordmarkClearSpace(clampedSize))
        } else {
            Modifier
        }

    Text(
        text = stringResource(R.string.entry_wordmark).lowercase(),
        style = catbirdWordmarkTextStyle(clampedSize),
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
        modifier =
            modifier
                .then(paddingModifier)
                .semantics { heading() },
    )
}

/**
 * Default Catbird squircle brand-mark badge pairing the 135° brand gradient with the
 * monochrome right-facing bird silhouette (`R.drawable.ic_launcher_monochrome`).
 */
@Composable
fun CatbirdBrandMarkBadge(
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val accent = LocalAccentColor.current
    Box(
        modifier =
            modifier
                .size(size)
                .clip(CatbirdCornerShapes.md)
                .background(CatbirdGradients.brandGradient(accent)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_launcher_monochrome),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 1.12f),
        )
    }
}

/**
 * Canonical icon + wordmark lockup (`Horizontal` or `Stacked`) enforcing wordmark.md
 * proportions and minimum `x-height` clear space around the lockup.
 */
@Composable
fun CatbirdLockup(
    modifier: Modifier = Modifier,
    orientation: LockupOrientation = LockupOrientation.Horizontal,
    variant: WordmarkVariant = WordmarkVariant.BrandAccent,
    fontSize: TextUnit = 34.sp,
    includeClearSpace: Boolean = true,
    icon: @Composable (Dp) -> Unit = { iconSize -> CatbirdBrandMarkBadge(size = iconSize) },
) {
    val clampedSize = fontSize.value.coerceAtLeast(CATBIRD_WORDMARK_MIN_SIZE_SP).sp
    val clearSpace = wordmarkClearSpace(clampedSize)
    val capGap = (clampedSize.value * WORDMARK_CAP_HEIGHT_RATIO).dp
    val iconSize = wordmarkLockupIconSize(clampedSize)
    val outerModifier =
        if (includeClearSpace) {
            modifier.padding(clearSpace)
        } else {
            modifier
        }

    when (orientation) {
        LockupOrientation.Horizontal -> {
            Row(
                modifier = outerModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(clearSpace),
            ) {
                icon(iconSize)
                CatbirdWordmark(
                    variant = variant,
                    fontSize = clampedSize,
                    includeClearSpace = false,
                )
            }
        }
        LockupOrientation.Stacked -> {
            Column(
                modifier = outerModifier,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(capGap),
            ) {
                icon(iconSize)
                CatbirdWordmark(
                    variant = variant,
                    fontSize = clampedSize,
                    includeClearSpace = false,
                )
            }
        }
    }
}

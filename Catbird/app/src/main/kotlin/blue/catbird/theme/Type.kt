@file:OptIn(ExperimentalTextApi::class)

package blue.catbird.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import blue.catbird.R

internal const val DISPLAY_WIDTH = 125f
internal const val DISPLAY_WEIGHT = 800
internal const val INLINE_TOP_BAR_WIDTH = 120f
internal const val INLINE_TOP_BAR_WEIGHT = 600
internal const val WORDMARK_WIDTH = 125f
internal const val WORDMARK_WEIGHT = 900
internal const val STANDARD_WIDTH = 100f
internal const val STANDARD_GRADE = 0f

private fun robotoFlex(
    weight: Int,
    width: Float = STANDARD_WIDTH,
    grade: Float = STANDARD_GRADE,
    opticalSize: Float = 14f,
): FontFamily {
    fun settings(slant: Float) =
        FontVariation.Settings(
            FontVariation.weight(weight),
            FontVariation.width(width),
            FontVariation.Setting("GRAD", grade),
            FontVariation.Setting("opsz", opticalSize),
            FontVariation.Setting("slnt", slant),
        )

    return FontFamily(
        Font(
            R.font.roboto_flex,
            weight = FontWeight(weight),
            style = FontStyle.Normal,
            variationSettings = settings(slant = 0f),
        ),
        Font(
            R.font.roboto_flex,
            weight = FontWeight(weight),
            style = FontStyle.Italic,
            variationSettings = settings(slant = -10f),
        ),
    )
}

// Display family — extended width (125%) per the editorial-signature
// intent in docs/brand/DESIGN_SYSTEM.md §5.2. Use this for page-level
// titles only (Timeline, Following, Messages, Notifications, Explore, Settings).
private val DisplayLargeFamily = robotoFlex(weight = DISPLAY_WEIGHT, width = DISPLAY_WIDTH, opticalSize = 40f)
private val DisplayMediumFamily = robotoFlex(weight = DISPLAY_WEIGHT, width = DISPLAY_WIDTH, opticalSize = 36f)
private val DisplaySmallFamily = robotoFlex(weight = DISPLAY_WEIGHT, width = DISPLAY_WIDTH, opticalSize = 34f)

// Inline / collapsed top app bar family — 120% width, weight 600 per
// docs/brand/DESIGN_SYSTEM.md §5.2 so scrolled/pushed headers keep Catbird's
// editorial signature without crowding back buttons or actions.
internal val InlineTopBarTitleFamily =
    robotoFlex(
        weight = INLINE_TOP_BAR_WEIGHT,
        width = INLINE_TOP_BAR_WIDTH,
        opticalSize = 20f,
    )

// Wordmark families — weight 900 (Black), 125% width, cached across standard
// optical sizes so CatbirdWordmark never allocates FontFamily on recomposition.
// Per docs/brand/08-components/wordmark.md, weight 900 is reserved exclusively
// for the lowercase "catbird" wordmark.
private val WordmarkCompactFamily = robotoFlex(weight = WORDMARK_WEIGHT, width = WORDMARK_WIDTH, opticalSize = 24f)
private val WordmarkHeaderFamily = robotoFlex(weight = WORDMARK_WEIGHT, width = WORDMARK_WIDTH, opticalSize = 34f)
private val WordmarkHeroFamily = robotoFlex(weight = WORDMARK_WEIGHT, width = WORDMARK_WIDTH, opticalSize = 60f)

internal fun catbirdWordmarkFontFamily(fontSizeSp: Float = 34f): FontFamily =
    when {
        fontSizeSp <= 26f -> WordmarkCompactFamily
        fontSizeSp <= 44f -> WordmarkHeaderFamily
        else -> WordmarkHeroFamily
    }

/**
 * Canonical text style for the lowercase "catbird" wordmark (Roboto Flex,
 * weight 900 Black, `wdth=125`, `-0.02em` tracking, zero shadow/outline/skew).
 */
fun catbirdWordmarkTextStyle(fontSize: TextUnit = 34.sp): TextStyle {
    val clampedSp = fontSize.value.coerceAtLeast(16f)
    return TextStyle(
        fontFamily = catbirdWordmarkFontFamily(clampedSp),
        fontWeight = FontWeight.Black,
        fontSize = clampedSp.sp,
        lineHeight = (clampedSp * 1.12f).sp,
        letterSpacing = (-0.02).em,
        shadow = null,
    )
}

/**
 * Canonical inline / pushed M3 TopAppBar title style (`wdth=120`, weight 600,
 * 19sp) per docs/brand/DESIGN_SYSTEM.md §5.2.
 */
val CatbirdTopBarInlineTitleStyle =
    TextStyle(
        fontFamily = InlineTopBarTitleFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.01).em,
    )

// Headline families — default width (100%) per the editorial-signature
// intent. Reconciled from 140% to match the spec: only `display` gets
// extended width; `headline` and below are normal width.
private val HeadlineLargeFamily = robotoFlex(weight = 700, opticalSize = 32f)
private val HeadlineMediumFamily = robotoFlex(weight = 700, opticalSize = 28f)
private val HeadlineSmallFamily = robotoFlex(weight = 700, opticalSize = 24f)

// Title families — standard width; page titles should use display styles.
private val TitleLargeFamily = robotoFlex(weight = 600, opticalSize = 22f)
private val TitleMediumFamily = robotoFlex(weight = 500, opticalSize = 16f)
private val TitleSmallFamily = robotoFlex(weight = 500, opticalSize = 14f)
private val TitleMediumEmphasizedFamily = robotoFlex(weight = 700, opticalSize = 16f)

// Body families
private val BodyLargeFamily = robotoFlex(weight = 400, opticalSize = 16f)
private val BodyMediumFamily = robotoFlex(weight = 400, opticalSize = 14f)
private val BodySmallFamily = robotoFlex(weight = 400, opticalSize = 12f)

// Label families
private val LabelLargeEmphasizedFamily = robotoFlex(weight = 600, opticalSize = 14f)
private val LabelMediumFamily = robotoFlex(weight = 500, opticalSize = 12f)
private val LabelSmallFamily = robotoFlex(weight = 500, opticalSize = 11f)

/**
 * Theme-aware emphasized title medium style that respects the active typography
 * (including [SystemTypography] when System Font is selected).
 */
@Composable
fun titleMediumEmphasizedStyle(): TextStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)

/**
 * Compact / inline top app bar title style per docs/brand/DESIGN_SYSTEM.md §5.2:
 * Roboto Flex 120% width (`wdth=120`), weight 600, 19sp when Editorial/Theme font is active,
 * or [FontFamily.Default] with matching weight, sizing, line height, and tracking when
 * System Font is active.
 */
@Composable
fun topBarInlineTitleStyle(): TextStyle {
    val useSystemFont = MaterialTheme.typography.displaySmall.fontFamily == FontFamily.Default
    val baseStyle =
        if (useSystemFont) {
            CatbirdTopBarInlineTitleStyle.copy(fontFamily = FontFamily.Default)
        } else {
            CatbirdTopBarInlineTitleStyle
        }
    return when {
        LocalDensity.current.fontScale <= 1.6f -> baseStyle
        else -> baseStyle.copy(fontSize = 16.sp, lineHeight = 22.sp)
    }
}

/**
 * Keeps the editorial display title at ordinary text scales, then steps down through the
 * inline bar title and compact emphasized title role before a top app bar can clip it.
 * Respects [FontFamily.Default] across all font scales when System Font is active.
 */
@Composable
fun expressiveTopAppBarTitleStyle(): TextStyle {
    val useSystemFont = MaterialTheme.typography.displaySmall.fontFamily == FontFamily.Default
    val mediumInlineBase =
        if (useSystemFont) {
            CatbirdTopBarInlineTitleStyle.copy(fontFamily = FontFamily.Default)
        } else {
            CatbirdTopBarInlineTitleStyle
        }
    return when {
        LocalDensity.current.fontScale <= 1.3f -> MaterialTheme.typography.displaySmall
        LocalDensity.current.fontScale <= 1.6f ->
            mediumInlineBase.copy(
                fontSize = 22.sp,
                lineHeight = 28.sp,
            )
        else -> titleMediumEmphasizedStyle()
    }
}

@Composable
fun expressiveSectionHeaderStyle(): TextStyle =
    MaterialTheme.typography.titleSmall.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.04.em,
    )

/**
 * Android system typeface scale using [FontFamily.Default] across every Material 3 role
 * while preserving the exact size, weight, line-height, and tracking rhythm of Catbird.
 */
val SystemTypography =
    Typography(
        displayLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight(DISPLAY_WEIGHT),
                fontSize = 40.sp,
                lineHeight = 44.sp,
                letterSpacing = (-0.02).em,
            ),
        displayMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight(DISPLAY_WEIGHT),
                fontSize = 36.sp,
                lineHeight = 40.sp,
                letterSpacing = (-0.02).em,
            ),
        displaySmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight(DISPLAY_WEIGHT),
                fontSize = 34.sp,
                lineHeight = 40.sp,
                letterSpacing = (-0.02).em,
            ),
        headlineLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 32.sp,
                lineHeight = 40.sp,
            ),
        headlineMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 28.sp,
                lineHeight = 36.sp,
            ),
        headlineSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 32.sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                lineHeight = 28.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
        titleSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        bodySmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            ),
    )

val CatbirdTypography =
    Typography(
        displayLarge =
            TextStyle(
                fontFamily = DisplayLargeFamily,
                fontWeight = FontWeight(DISPLAY_WEIGHT),
                fontSize = 40.sp,
                lineHeight = 44.sp,
                letterSpacing = (-0.02).em,
            ),
        displayMedium =
            TextStyle(
                fontFamily = DisplayMediumFamily,
                fontWeight = FontWeight(DISPLAY_WEIGHT),
                fontSize = 36.sp,
                lineHeight = 40.sp,
                letterSpacing = (-0.02).em,
            ),
        displaySmall =
            TextStyle(
                fontFamily = DisplaySmallFamily,
                fontWeight = FontWeight(DISPLAY_WEIGHT),
                fontSize = 34.sp,
                lineHeight = 40.sp,
                letterSpacing = (-0.02).em,
            ),
        headlineLarge =
            TextStyle(
                fontFamily = HeadlineLargeFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 32.sp,
                lineHeight = 40.sp,
            ),
        headlineMedium =
            TextStyle(
                fontFamily = HeadlineMediumFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 28.sp,
                lineHeight = 36.sp,
            ),
        headlineSmall =
            TextStyle(
                fontFamily = HeadlineSmallFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 32.sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = TitleLargeFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                lineHeight = 28.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = TitleMediumFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
        titleSmall =
            TextStyle(
                fontFamily = TitleSmallFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = BodyLargeFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = BodyMediumFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        bodySmall =
            TextStyle(
                fontFamily = BodySmallFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = LabelLargeEmphasizedFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = LabelMediumFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = LabelSmallFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            ),
    )

// Emphasized variant for use in specific components (unread, selected)
val TitleMediumEmphasized =
    TextStyle(
        fontFamily = TitleMediumEmphasizedFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    )

private val EditorialDisplayLargeFamily = robotoFlex(weight = 850, width = 135f, opticalSize = 40f)
private val EditorialDisplayMediumFamily = robotoFlex(weight = 850, width = 135f, opticalSize = 36f)
private val EditorialDisplaySmallFamily = robotoFlex(weight = 850, width = 135f, opticalSize = 34f)
private val EditorialHeadlineLargeFamily = robotoFlex(weight = 750, width = 115f, opticalSize = 32f)
private val EditorialHeadlineMediumFamily = robotoFlex(weight = 750, width = 115f, opticalSize = 28f)
private val EditorialHeadlineSmallFamily = robotoFlex(weight = 750, width = 115f, opticalSize = 24f)
private val EditorialTitleLargeFamily = robotoFlex(weight = 700, width = 112f, opticalSize = 22f)
private val EditorialTitleMediumFamily = robotoFlex(weight = 650, width = 108f, opticalSize = 16f)
private val EditorialTitleSmallFamily = robotoFlex(weight = 600, width = 106f, opticalSize = 14f)
private val EditorialLabelLargeFamily = robotoFlex(weight = 650, width = 106f, opticalSize = 14f)

val CatbirdEditorialTypography: Typography =
    CatbirdTypography.copy(
        displayLarge =
            CatbirdTypography.displayLarge.copy(
                fontFamily = EditorialDisplayLargeFamily,
                fontWeight = FontWeight(850),
                letterSpacing = (-0.025).em,
            ),
        displayMedium =
            CatbirdTypography.displayMedium.copy(
                fontFamily = EditorialDisplayMediumFamily,
                fontWeight = FontWeight(850),
                letterSpacing = (-0.025).em,
            ),
        displaySmall =
            CatbirdTypography.displaySmall.copy(
                fontFamily = EditorialDisplaySmallFamily,
                fontWeight = FontWeight(850),
                letterSpacing = (-0.025).em,
            ),
        headlineLarge =
            CatbirdTypography.headlineLarge.copy(
                fontFamily = EditorialHeadlineLargeFamily,
                letterSpacing = (-0.01).em,
            ),
        headlineMedium =
            CatbirdTypography.headlineMedium.copy(
                fontFamily = EditorialHeadlineMediumFamily,
                letterSpacing = (-0.01).em,
            ),
        headlineSmall =
            CatbirdTypography.headlineSmall.copy(
                fontFamily = EditorialHeadlineSmallFamily,
                letterSpacing = (-0.01).em,
            ),
        titleLarge =
            CatbirdTypography.titleLarge.copy(
                fontFamily = EditorialTitleLargeFamily,
                fontWeight = FontWeight.Bold,
            ),
        titleMedium =
            CatbirdTypography.titleMedium.copy(
                fontFamily = EditorialTitleMediumFamily,
                fontWeight = FontWeight.SemiBold,
            ),
        titleSmall =
            CatbirdTypography.titleSmall.copy(
                fontFamily = EditorialTitleSmallFamily,
                fontWeight = FontWeight.SemiBold,
            ),
        labelLarge =
            CatbirdTypography.labelLarge.copy(
                fontFamily = EditorialLabelLargeFamily,
            ),
    )

@file:OptIn(ExperimentalTextApi::class)

package blue.catbird.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import blue.catbird.R

private fun robotoFlex(
    weight: Int,
    width: Float = 100f,
    grade: Float = 0f,
    opticalSize: Float = 14f,
): FontFamily = FontFamily(
    Font(
        R.font.roboto_flex,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(
            FontVariation.weight(weight),
            FontVariation.width(width),
            FontVariation.Setting("GRAD", grade),
            FontVariation.Setting("opsz", opticalSize),
        ),
    )
)

// Display family — extended width (125%) per the editorial-signature
// intent in docs/brand/DESIGN_SYSTEM.md §5.2. Use this for page-level
// titles only (Timeline, Following, Messages, Notifications, Search).
private val DisplayFamily = robotoFlex(weight = 800, width = 125f, opticalSize = 36f)

// Headline families — default width (100%) per the editorial-signature
// intent. Reconciled from 140% to match the spec: only `display` gets
// extended width; `headline` and below are normal width.
private val HeadlineLargeFamily = robotoFlex(weight = 700, width = 100f, opticalSize = 32f)
private val HeadlineMediumFamily = robotoFlex(weight = 700, width = 100f, opticalSize = 28f)

// Title families — expanded
private val TitleLargeFamily = robotoFlex(weight = 600, width = 130f, opticalSize = 22f)
private val TitleMediumFamily = robotoFlex(weight = 500, width = 115f, opticalSize = 16f)
private val TitleMediumEmphasizedFamily = robotoFlex(weight = 700, width = 118f, opticalSize = 16f)

// Body families — warm (slightly wider, graded)
private val BodyLargeFamily = robotoFlex(weight = 400, width = 104f, grade = 50f, opticalSize = 14f)
private val BodyMediumFamily = robotoFlex(weight = 400, width = 104f, grade = 50f, opticalSize = 12f)

// Label families
private val LabelLargeEmphasizedFamily = robotoFlex(weight = 600, width = 112f)
private val LabelMediumFamily = robotoFlex(weight = 500, width = 100f, grade = 50f)
private val LabelSmallFamily = robotoFlex(weight = 500, width = 100f, grade = 50f)

val CatbirdTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.02).em,
    ),
    headlineLarge = TextStyle(
        fontFamily = HeadlineLargeFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = HeadlineMediumFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = TitleLargeFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = TitleMediumFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = BodyLargeFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = BodyMediumFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = LabelLargeEmphasizedFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = LabelMediumFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = LabelSmallFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    ),
)

// Emphasized variant for use in specific components (unread, selected)
val TitleMediumEmphasized = TextStyle(
    fontFamily = TitleMediumEmphasizedFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 16.sp,
    lineHeight = 24.sp,
)

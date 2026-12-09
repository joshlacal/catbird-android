package blue.catbird.brand

import kotlinx.serialization.Serializable

import kotlin.String
import kotlin.collections.Map

@Serializable
data class Color(
  val catbird: Palette,
  val twilight: Palette,
  val lavender: Palette,
  val sunrise: Palette,
  val aurora: Palette,
  val dusk: Palette,
  val midnight: Palette,
  val all: Map<String, Palette>,
  val semantic: Semantic,
  val border: BorderSchemes,
  val light: LightScheme,
  val dim: DarkScheme,
  val trueBlack: DarkScheme
) {
  @Serializable
  data class OnAccent(
    val light: String,
    val dark: String
  )

  @Serializable
  data class Palette(
    val accentLight: String,
    val accentDark: String,
    val accentText: String,
    val accentTextDark: String,
    val gradientPartner: String,
    val onAccent: OnAccent
  )

  @Serializable
  data class Semantic(
    val success: String,
    val warning: String,
    val danger: String,
    val encryptionShield: String
  )

  @Serializable
  data class Border(
    val subtle: String,
    val prominent: String
  )

  @Serializable
  data class BorderSchemes(
    val light: Border,
    val dim: Border,
    val trueBlack: Border
  )

  @Serializable
  data class LightScheme(
    val canvas: String,
    val card: String,
    val elevated: String,
    val grouped: String,
    val onSurface: String,
    val onSurfaceVariant: String,
    val border: Border
  )

  @Serializable
  data class DarkScheme(
    val background: String,
    val surface: String,
    val surfaceContainer: String,
    val surfaceContainerHigh: String,
    val onSurface: String,
    val onSurfaceVariant: String,
    val border: Border
  )
}

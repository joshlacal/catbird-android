package blue.catbird.brand

import kotlinx.serialization.Serializable

import kotlin.Boolean
import kotlin.Double
import kotlin.Long
import kotlin.String

@Serializable
data class Type(
  val primary: FontFamily,
  val display: Role,
  val headline: Role,
  val title: Role,
  val body: Role,
  val caption: Role,
  val wordmark: Role,
  val measure: Measure
) {
  @Serializable
  data class FontFamily(
    val apple: String,
    val android: String,
    val webStack: String
  )

  @Serializable
  data class Role(
    val minSize: Long,
    val maxSize: Long,
    val weight: Long,
    val widthPercent: Long,
    val trackingEm: Double,
    val useDisplayFont: Boolean
  )

  @Serializable
  data class MeasureSpec(
    val targetEm: Double,
    val rowChromePt: Long,
    val minPt: Long,
    val maxPt: Long
  )

  @Serializable
  data class Measure(
    val lineSpacingEmDelta: Double,
    val macOSReadingBodyScale: Double,
    val feed: MeasureSpec,
    val prose: MeasureSpec,
    val form: MeasureSpec,
    val wide: MeasureSpec
  )
}

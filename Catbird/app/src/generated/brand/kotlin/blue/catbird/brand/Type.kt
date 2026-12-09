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
  val wordmark: Role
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
}

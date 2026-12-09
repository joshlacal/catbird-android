package blue.catbird.brand

import kotlinx.serialization.Serializable

import kotlin.Double
import kotlin.Long
import kotlin.String

@Serializable
data class Motion(
  val instant: Binding,
  val enter: Binding,
  val exit: Binding,
  val emphasis: Binding,
  val gesture: Binding
) {
  @Serializable
  data class Binding(
    val kind: String,
    val duration: Double?,
    val response: Double?,
    val dampingFraction: Double?,
    val reduceMotionFallback: String,
    val reduceMotionDuration: Double,
    val iosSwiftUI: String,
    val androidCompose: String,
    val cssTiming: String,
    val cssDurationMs: Long
  )
}

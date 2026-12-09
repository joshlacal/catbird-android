package blue.catbird.brand

import kotlinx.serialization.Serializable

import kotlin.Long

@Serializable
data class Radius(
  val xs: Long,
  val sm: Long,
  val md: Long,
  val lg: Long,
  val xl: Long,
  val pill: Long,
  val full: Long
)

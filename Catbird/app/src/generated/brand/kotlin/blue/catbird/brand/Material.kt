package blue.catbird.brand

import kotlinx.serialization.Serializable

import kotlin.Long
import kotlin.String

@Serializable
data class Material(
  val subtle: GlassBinding,
  val regular: GlassBinding,
  val strong: GlassBinding
) {
  @Serializable
  data class GlassBinding(
    val iosSwiftUIMaterial: String,
    val androidElevationDp: Long,
    val androidSurfaceRole: String,
    val webBackdropFilter: String
  )
}

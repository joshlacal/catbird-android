package blue.catbird.brand

import android.content.Context
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Aggregate snapshot of the design-system tokens.
 * Matches the top-level structure of docs/brand/tokens/Catbird.pkl
 * via the JSON produced by `pkl eval --format json`.
 */
@Serializable
data class BrandTokens(
    val version: String,
    val generatedAt: String,
    val color: Color,
    val space: Space,
    val radius: Radius,
    val type: Type,
    val motion: Motion,
    val material: Material,
)

/**
 * Single entry-point for the Catbird design system on Android.
 * Decodes tokens.json from assets on first access.
 */
object Brand {
    @OptIn(ExperimentalSerializationApi::class)
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    @Volatile
    private var cached: BrandTokens? = null

    fun tokens(context: Context): BrandTokens {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val raw =
                context.assets
                    .open("brand/tokens.json")
                    .bufferedReader()
                    .use { it.readText() }
            val decoded = json.decodeFromString(BrandTokens.serializer(), raw)
            cached = decoded
            return decoded
        }
    }
}

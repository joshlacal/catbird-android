package blue.catbird.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

@Immutable
data class CatbirdMotion(
    val short: Int = 150,
    val medium: Int = 250,
    val long: Int = 400,
)

internal val LocalCatbirdMotion = staticCompositionLocalOf { CatbirdMotion() }

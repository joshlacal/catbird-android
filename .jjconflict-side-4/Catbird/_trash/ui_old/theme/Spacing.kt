package blue.catbird.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class CatbirdSpacing(
    val xxSmall: Dp = 2.dp,
    val xSmall: Dp = 4.dp,
    val small: Dp = 8.dp,
    val medium: Dp = 12.dp,
    val large: Dp = 16.dp,
    val xLarge: Dp = 20.dp,
    val xxLarge: Dp = 24.dp,
    val xxxLarge: Dp = 32.dp,
    val screenHorizontal: Dp = 16.dp,
    val sectionGap: Dp = 24.dp,
    val listItemGap: Dp = 12.dp,
    val cardPadding: Dp = 16.dp,
    val contentMaxWidth: Dp = 840.dp,
)

internal val LocalCatbirdSpacing = staticCompositionLocalOf { CatbirdSpacing() }

package blue.catbird.ui.icons

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource

object CatbirdIcons {
  @Volatile private var cachedHeart: ImageVector? = null
  @Volatile private var cachedMessageSquare: ImageVector? = null
  @Volatile private var cachedRepeat2: ImageVector? = null
  @Volatile private var cachedGlobe: ImageVector? = null

  val heart: ImageVector
    @Composable get() = cachedHeart
      ?: ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_heart)
        .also { cachedHeart = it }

  val messageSquare: ImageVector
    @Composable get() = cachedMessageSquare
      ?: ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_message_square)
        .also { cachedMessageSquare = it }

  val repeat2: ImageVector
    @Composable get() = cachedRepeat2
      ?: ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_repeat_2)
        .also { cachedRepeat2 = it }

  val globe: ImageVector
    @Composable get() = cachedGlobe
      ?: ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_globe)
        .also { cachedGlobe = it }
}

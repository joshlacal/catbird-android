package blue.catbird.ui.icons

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource

object CatbirdIcons {
  val heart: ImageVector
    @Composable get() = ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_heart)

  val messageSquare: ImageVector
    @Composable get() = ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_message_square)

  val repeat2: ImageVector
    @Composable get() = ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_repeat_2)

  val globe: ImageVector
    @Composable get() = ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_globe)
}

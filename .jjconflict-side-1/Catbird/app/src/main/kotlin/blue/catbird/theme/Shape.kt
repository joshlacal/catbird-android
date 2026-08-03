package blue.catbird.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val CatbirdShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

// Chat bubble shapes — asymmetric
val SentBubbleShape = RoundedCornerShape(
    topStart = 20.dp, topEnd = 20.dp,
    bottomStart = 20.dp, bottomEnd = 6.dp,
)
val ReceivedBubbleShape = RoundedCornerShape(
    topStart = 20.dp, topEnd = 20.dp,
    bottomStart = 6.dp, bottomEnd = 20.dp,
)

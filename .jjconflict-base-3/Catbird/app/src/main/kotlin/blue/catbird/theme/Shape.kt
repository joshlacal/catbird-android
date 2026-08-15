package blue.catbird.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val CatbirdShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),      // Post cards
    large = RoundedCornerShape(24.dp),        // Feed picker grid items
    extraLarge = RoundedCornerShape(28.dp),   // Bottom sheets top corners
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

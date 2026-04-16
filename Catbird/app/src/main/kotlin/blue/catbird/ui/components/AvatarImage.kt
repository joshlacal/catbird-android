package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import timber.log.Timber

@Composable
fun AvatarImage(
    avatarUrl: String?,
    displayName: String?,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    onClick: (() -> Unit)? = null,
) {
    AsyncImage(
        model = avatarUrl,
        contentDescription = displayName?.let { "Avatar for $it" },
        contentScale = ContentScale.Crop,
        onState = { state ->
            if (state is AsyncImagePainter.State.Error) {
                Timber.w(state.result.throwable, "AvatarImage load failed url=%s", avatarUrl)
            }
        },
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xFF2A2D36), CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    )
}

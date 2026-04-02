package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdThemePreview
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest

/**
 * Circular avatar image loaded from a URL via Coil.
 *
 * Shows a person-icon placeholder while loading or when [avatarUrl] is `null`.
 *
 * @param avatarUrl Network URL of the avatar image (nullable).
 * @param displayName Used for the content description.
 * @param modifier Modifier applied to the image container.
 * @param size Diameter of the avatar circle.
 */
@Composable
fun AvatarImage(
    avatarUrl: String?,
    displayName: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    if (avatarUrl.isNullOrBlank()) {
        AvatarPlaceholder(displayName = displayName, modifier = modifier, size = size)
    } else {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(avatarUrl)
                .crossfade(true)
                .build(),
            contentDescription = "$displayName avatar",
            modifier = modifier
                .size(size)
                .clip(CircleShape),
            contentScale = ContentScale.Crop,
            loading = {
                AvatarPlaceholder(displayName = displayName, size = size)
            },
            error = {
                AvatarPlaceholder(displayName = displayName, size = size)
            },
        )
    }
}

/** Placeholder shown when there is no avatar URL or while loading. */
@Composable
private fun AvatarPlaceholder(
    displayName: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = "$displayName avatar placeholder",
            modifier = Modifier.size(size * 0.6f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true)
@Composable
private fun AvatarImagePlaceholderPreview() {
    CatbirdThemePreview {
        AvatarImage(avatarUrl = null, displayName = "Alice")
    }
}

@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AvatarImagePlaceholderDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        AvatarImage(avatarUrl = null, displayName = "Bob")
    }
}

@Preview(showBackground = true)
@Composable
private fun AvatarImageLargePreview() {
    CatbirdThemePreview {
        AvatarImage(avatarUrl = null, displayName = "Charlie", size = 64.dp)
    }
}

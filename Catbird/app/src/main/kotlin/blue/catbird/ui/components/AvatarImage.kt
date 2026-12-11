package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade

@Composable
fun AvatarImage(
    avatarUrl: String?,
    displayName: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val defaultDescription = displayName?.let { "Avatar for $it" } ?: "Avatar"
    val avatarDescription = contentDescription ?: defaultDescription
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh
    var loadFailed by remember(avatarUrl) { mutableStateOf(false) }

    // Null/blank URL or failed load = render expressive tonal monogram / person placeholder Box directly.
    // Avoids AsyncImage(model = null) triggering an Error state on the main thread, and avoids
    // leaving a blank grey circle when a remote avatar URL 404s.
    if (avatarUrl.isNullOrBlank() || loadFailed) {
        val candidateName =
            displayName?.takeIf { it.isNotBlank() }
                ?: contentDescription?.takeIf {
                    it.isNotBlank() &&
                        !it.equals("Avatar", ignoreCase = true) &&
                        !it.startsWith("Avatar for ", ignoreCase = true)
                }
        val initial =
            candidateName
                ?.trimStart('@')
                ?.firstOrNull { it.isLetterOrDigit() }
                ?.uppercaseChar()
                ?.toString()

        Box(
            contentAlignment = Alignment.Center,
            modifier =
                modifier
                    .then(
                        if (onClick != null) {
                            Modifier
                                .semantics {
                                    role = Role.Button
                                    this.contentDescription = avatarDescription
                                }.clickable(onClick = onClick)
                                .minimumInteractiveComponentSize()
                        } else {
                            Modifier.semantics {
                                this.contentDescription = avatarDescription
                            }
                        },
                    ).size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
        ) {
            if (initial != null && size >= 24.dp) {
                Text(
                    text = initial,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value * 0.42f).sp,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    modifier = Modifier.size((size * 0.56f).coerceAtLeast(12.dp)),
                )
            }
        }
        return
    }

    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
    val request =
        remember(context, avatarUrl, sizePx) {
            val optimizedUrl =
                if (sizePx <= 160 && avatarUrl.contains("/img/avatar/plain/")) {
                    avatarUrl.replaceFirst("/img/avatar/plain/", "/img/avatar_thumbnail/plain/")
                } else {
                    avatarUrl
                }
            ImageRequest
                .Builder(context)
                .data(optimizedUrl)
                .size(sizePx)
                .allowRgb565(true)
                .crossfade(false)
                .build()
        }

    AsyncImage(
        model = request,
        contentDescription = avatarDescription,
        contentScale = ContentScale.Crop,
        onError = { loadFailed = true },
        modifier =
            modifier
                .then(
                    if (onClick != null) {
                        Modifier
                            .semantics { role = Role.Button }
                            .clickable(onClick = onClick)
                            .minimumInteractiveComponentSize()
                    } else {
                        Modifier
                    },
                ).size(size)
                .clip(CircleShape)
                .background(placeholderColor, CircleShape),
    )
}

package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.R
import blue.catbird.domain.model.LiveStatus
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.services.live.LiveStatusResolver
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

private val avatarLiveStatusResolver = LiveStatusResolver()

@Composable
internal fun rememberAvatarLiveStatus(
    actorDid: String,
    status: LiveStatus?,
    filtered: Boolean = false,
): ResolvedLiveStatus {
    var resolved by remember(actorDid, status, filtered) {
        mutableStateOf(
            avatarLiveStatusResolver.resolve(
                actorDid = actorDid,
                status = status,
                filtered = filtered,
            ),
        )
    }

    val expiresAt = resolved.status?.expiresAt
    LaunchedEffect(actorDid, filtered, resolved) {
        if (resolved.isActive && expiresAt != null) {
            val remainingMs = Duration.between(Instant.now(), expiresAt).toMillis()
            if (remainingMs > 0L) {
                delay(remainingMs)
            }
            resolved = resolved.copy(isActive = false)
        }
    }

    return resolved
}

@Composable
fun LiveAvatar(
    avatarUrl: String?,
    sizeDp: Dp,
    isLive: Boolean,
    modifier: Modifier = Modifier,
    displayName: String? = null,
    contentDescription: String? = null,
    isLabeler: Boolean = false,
    showLiveBadge: Boolean = true,
    showSurfaceCutoutBorder: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val avatarDescription = contentDescription ?: displayName?.let { "Avatar for $it" } ?: "Avatar"
    val shape: Shape = if (isLabeler) RoundedCornerShape(16.dp) else CircleShape
    val liveBorderWidth = if (sizeDp > 16.dp) 2.5.dp else 1.dp
    val liveColor = MaterialTheme.colorScheme.error
    val interactionModifier =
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
        }
    val borderModifier =
        when {
            isLive -> Modifier.border(liveBorderWidth, liveColor, shape)
            showSurfaceCutoutBorder && sizeDp >= 48.dp -> Modifier.border(3.dp, MaterialTheme.colorScheme.surface, shape)
            else -> Modifier
        }

    Box(
        modifier = modifier.then(interactionModifier).size(sizeDp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(sizeDp)
                    .then(borderModifier)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            LiveAvatarContent(
                avatarUrl = avatarUrl,
                displayName = displayName,
                sizeDp = sizeDp,
            )
        }

        if (isLive && showLiveBadge && sizeDp > 16.dp) {
            LiveBadgePill(
                liveColor = liveColor,
                modifier = Modifier.align(Alignment.BottomCenter).offset(y = 4.dp),
            )
        }
    }
}

@Composable
private fun LiveAvatarContent(
    avatarUrl: String?,
    displayName: String?,
    sizeDp: Dp,
) {
    var loadFailed by remember(avatarUrl) { mutableStateOf(false) }
    val initial =
        displayName
            ?.trimStart('@')
            ?.firstOrNull { it.isLetterOrDigit() }
            ?.uppercaseChar()
            ?.toString()

    if (!avatarUrl.isNullOrBlank() && !loadFailed) {
        AsyncImage(
            model = avatarUrl,
            contentDescription = null,
            onError = { loadFailed = true },
            modifier = Modifier.size(sizeDp),
            contentScale = ContentScale.Crop,
        )
    } else if (initial != null && sizeDp >= 24.dp) {
        Text(
            text = initial,
            fontSize = (sizeDp.value * 0.40f).sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    } else {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
            modifier = Modifier.size((sizeDp * 0.52f).coerceAtLeast(12.dp)),
        )
    }
}

@Composable
private fun LiveBadgePill(
    liveColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .background(liveColor, RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.feed_live),
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )
    }
}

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
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.R
import coil3.compose.AsyncImage

@Composable
fun LiveAvatar(
    avatarUrl: String?,
    sizeDp: Dp,
    isLive: Boolean,
    modifier: Modifier = Modifier,
    displayName: String? = null,
    isLabeler: Boolean = false,
    showLiveBadge: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val shape: Shape = if (isLabeler) RoundedCornerShape(16.dp) else CircleShape
    val liveBorderWidth = if (sizeDp > 16.dp) 2.5.dp else 1.dp
    val liveColor = MaterialTheme.colorScheme.error
    var loadFailed by remember(avatarUrl) { mutableStateOf(false) }

    val initial =
        displayName
            ?.trimStart('@')
            ?.firstOrNull { it.isLetterOrDigit() }
            ?.uppercaseChar()
            ?.toString()

    Box(
        modifier =
            modifier
                .size(sizeDp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(sizeDp)
                    .then(
                        if (isLive) {
                            Modifier.border(liveBorderWidth, liveColor, shape)
                        } else if (sizeDp >= 48.dp) {
                            Modifier.border(3.dp, MaterialTheme.colorScheme.surface, shape)
                        } else {
                            Modifier
                        },
                    ).clip(shape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (!avatarUrl.isNullOrBlank() && !loadFailed) {
                AsyncImage(
                    model = avatarUrl,
                    contentDescription = displayName?.let { "Avatar for $it" } ?: "Avatar",
                    onError = { loadFailed = true },
                    modifier = Modifier.size(sizeDp),
                    contentScale = ContentScale.Crop,
                )
            } else if (initial != null) {
                Text(
                    text = initial,
                    fontSize = (sizeDp.value * 0.40f).sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = "Avatar",
                    tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    modifier = Modifier.size((sizeDp * 0.52f).coerceAtLeast(14.dp)),
                )
            }
        }

        if (isLive && showLiveBadge && sizeDp > 16.dp) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .offset(y = 4.dp)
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
    }
}

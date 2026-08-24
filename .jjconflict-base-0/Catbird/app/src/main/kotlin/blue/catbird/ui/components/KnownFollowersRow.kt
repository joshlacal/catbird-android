package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ProfileView
import coil.compose.AsyncImage

fun knownFollowersText(names: List<String>, serverCount: Int): String = when {
    names.size >= 2 && serverCount > 2 ->
        "Followed by ${names[0]}, ${names[1]}, and ${serverCount - 2} ${if (serverCount - 2 == 1) "other" else "others"}"
    names.size >= 2 -> "Followed by ${names[0]} and ${names[1]}"
    names.size == 1 && serverCount > 1 ->
        "Followed by ${names[0]} and ${serverCount - 1} ${if (serverCount - 1 == 1) "other" else "others"}"
    names.size == 1 -> "Followed by ${names[0]}"
    else -> ""
}

@Composable
fun KnownFollowersRow(
    followers: List<ProfileView>,
    totalCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (followers.isEmpty()) return

    val displayProfiles = followers.take(3)
    val names = displayProfiles.map { it.displayName?.ifBlank { null } ?: it.handle }
    val text = knownFollowersText(names, totalCount)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Overlapping avatars
        val avatarSize = 24.dp
        val overlap = 8.dp
        val totalWidth = avatarSize + overlap * (displayProfiles.size - 1)

        Box(
            modifier = Modifier.size(width = totalWidth, height = avatarSize),
            contentAlignment = Alignment.CenterStart,
        ) {
            displayProfiles.forEachIndexed { index, profile ->
                Box(
                    modifier = Modifier
                        .offset(x = overlap * index)
                        .size(avatarSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
                ) {
                    if (profile.avatarUrl != null) {
                        AsyncImage(
                            model = profile.avatarUrl,
                            contentDescription = profile.handle,
                            modifier = Modifier.size(avatarSize),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(avatarSize)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "?",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
    }
}

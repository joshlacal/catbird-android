package blue.catbird.feature.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.ProfileView
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.ui.components.AvatarImage

@Composable
fun SuggestedFollowsRow(
    visible: Boolean,
    profiles: List<ProfileView>,
    onProfileClick: (String) -> Unit,
    onToggleFollow: (ProfileView) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && profiles.isNotEmpty(),
        enter = CatbirdMotionTransitions.expandVerticallyEnter(),
        exit = CatbirdMotionTransitions.shrinkVerticallyExit(),
    ) {
        Column(
            modifier =
                modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.suggested_follows_title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.suggested_follows_dismiss),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(profiles, key = { it.did }) { profile ->
                    SuggestedFollowCard(
                        profile = profile,
                        onClick = { onProfileClick(profile.did) },
                        onToggleFollow = { onToggleFollow(profile) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestedFollowCard(
    profile: ProfileView,
    onClick: () -> Unit,
    onToggleFollow: () -> Unit,
) {
    val displayName = profile.displayName?.takeIf { it.isNotBlank() } ?: profile.handle
    val fontScale = LocalDensity.current.fontScale
    Card(
        modifier =
            Modifier
                .widthIn(min = 130.dp, max = 220.dp)
                .width((144.dp * fontScale).coerceIn(130.dp, 220.dp)),
        shape = RoundedCornerShape(12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(start = 12.dp, top = 12.dp, end = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AvatarImage(
                avatarUrl = profile.avatarUrl,
                displayName = displayName,
                size = 48.dp,
                modifier = Modifier.clearAndSetSemantics {},
            )
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = displayName,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Text(
                text = "@${profile.handle}",
                style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }

        val actionLabel =
            stringResource(
                if (profile.isFollowing) R.string.suggested_follows_unfollow_handle else R.string.suggested_follows_follow_handle,
                profile.handle,
            )
        val action =
            Modifier
                .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { contentDescription = actionLabel }
        val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        if (profile.isFollowing) {
            OutlinedButton(onClick = onToggleFollow, modifier = action, contentPadding = padding) {
                Text(
                    text = stringResource(R.string.suggested_follows_following),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Button(onClick = onToggleFollow, modifier = action, contentPadding = padding) {
                Text(
                    text = stringResource(R.string.suggested_follows_follow),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

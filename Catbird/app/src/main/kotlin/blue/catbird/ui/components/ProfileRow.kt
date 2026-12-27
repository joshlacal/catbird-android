package blue.catbird.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.ProfileView
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback

@Composable
fun ProfileRow(
    profile: ProfileView,
    showFollowButton: Boolean = true,
    onClick: () -> Unit = {},
    onToggleFollow: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        // Leave room for an avatar, an account identifier and a separate action.
        val stackAction = showFollowButton && maxWidth < 328.dp * LocalDensity.current.fontScale
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfileIdentity(profile, onClick, Modifier.weight(1f))
                if (showFollowButton && !stackAction) {
                    ProfileFollowAction(profile, onToggleFollow)
                }
            }
            if (stackAction) {
                Row(modifier = Modifier.align(Alignment.End)) {
                    ProfileFollowAction(profile, onToggleFollow)
                }
            }
        }
    }
}

@Composable
private fun ProfileIdentity(
    profile: ProfileView,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val name = profile.displayName?.takeIf { it.isNotBlank() } ?: profile.handle
    Row(modifier.clickable(role = Role.Button, onClick = onClick)) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = name,
            size = 48.dp,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AuthorNameWithBadge(
                    displayName = name,
                    verification = profile.verification,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    badgeSize = 16.dp,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                if (profile.followedBy != null || profile.isFollowedBy) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    ) {
                        Text(
                            text = stringResource(R.string.feed_follows_you),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text = "@${profile.handle}",
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!profile.description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = rememberHighlightedPostText(profile.description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ProfileFollowAction(
    profile: ProfileView,
    onToggleFollow: () -> Unit,
) {
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current
    if (profile.isFollowing) {
        FilledTonalButton(
            onClick = onToggleFollow,
            shape = CircleShape,
            colors =
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            modifier =
                Modifier
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.common_following),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    } else {
        Button(
            onClick = {
                feedback.play(FeedbackMoment.FOLLOW, view = view)
                onToggleFollow()
            },
            shape = CircleShape,
            modifier =
                Modifier
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            Text(
                text =
                    if (profile.followedBy != null ||
                        profile.isFollowedBy
                    ) {
                        stringResource(R.string.feed_follow_back)
                    } else {
                        stringResource(R.string.common_follow)
                    },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

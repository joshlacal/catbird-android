package blue.catbird.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.data.repository.BadgeState
import blue.catbird.data.repository.VerificationRole
import blue.catbird.data.repository.badgeState
import blue.catbird.domain.model.VerificationState

val LocalHideVerificationBadges = compositionLocalOf { false }

@Composable
fun VerificationBadge(
    state: BadgeState,
    wasVerifiedSelf: Boolean = false,
    size: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
) {
    if (!state.showBadge && !wasVerifiedSelf) return

    val (icon, tint) =
        when {
            state.role == VerificationRole.VERIFIER && state.isVerified -> {
                Icons.Default.Verified to MaterialTheme.colorScheme.primary
            }
            state.isVerified -> {
                Icons.Default.CheckCircle to MaterialTheme.colorScheme.primary
            }
            wasVerifiedSelf -> {
                Icons.Default.CheckCircle to MaterialTheme.colorScheme.surfaceVariant
            }
            else -> return
        }

    if (onClick != null) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = "Verified",
                tint = tint,
                modifier = Modifier.size(size).padding(1.dp),
            )
        }
    } else {
        Icon(
            imageVector = icon,
            contentDescription = "Verified",
            tint = tint,
            modifier =
                Modifier
                    .size(size)
                    .clip(CircleShape)
                    .padding(1.dp),
        )
    }
}

@Composable
fun AuthorNameWithBadge(
    displayName: String,
    verification: VerificationState?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    fontWeight: FontWeight? = null,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    badgeSize: Dp = 16.dp,
    badgeSpacing: Dp = 4.dp,
    onBadgeClick: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val hideBadges = LocalHideVerificationBadges.current
    val state =
        remember(verification, hideBadges) {
            badgeState(verification, hideBadges = hideBadges)
        }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = displayName,
            style = style,
            fontWeight = fontWeight,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (state.showBadge) {
            Spacer(modifier = Modifier.width(badgeSpacing))
            VerificationBadge(
                state = state,
                size = badgeSize,
                onClick = onBadgeClick,
            )
        }
        trailingContent?.invoke(this)
    }
}

package blue.catbird.feature.profile.verification

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.data.repository.BadgeState
import blue.catbird.data.repository.VerificationRole

@Composable
fun VerificationBadge(
    state: BadgeState,
    wasVerifiedSelf: Boolean = false,
    size: Dp = 18.dp,
    onClick: () -> Unit = {},
) {
    if (!state.showBadge && !wasVerifiedSelf) return

    val (icon, tint) = when {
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

    Icon(
        imageVector = icon,
        contentDescription = "Verified",
        tint = tint,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(1.dp),
    )
}

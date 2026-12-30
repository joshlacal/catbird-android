package blue.catbird.feature.circles.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.circles.data.CircleEligibilityStatus
import blue.catbird.feature.circles.data.CircleMemberProfile
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.components.AvatarImage

internal fun toggleCandidateSelection(
    selected: MutableList<CircleMemberProfile>,
    candidate: CircleMemberProfile,
    isPicked: Boolean,
    requireEncrypted: Boolean,
    maxSelection: Int,
    onVerifyCandidate: (CircleMemberProfile, (CircleMemberProfile) -> Unit) -> Unit,
) {
    if (isPicked) {
        selected.removeAll { it.did == candidate.did }
    } else if (selected.size < maxSelection) {
        if (requireEncrypted) {
            onVerifyCandidate(candidate) { verified ->
                val canAdd = verified.isEncryptedEligible && selected.none { it.did == verified.did }
                if (canAdd && selected.size < maxSelection) {
                    selected.add(verified)
                }
            }
        } else {
            selected.add(candidate)
        }
    }
}

@Composable
internal fun CandidateMemberRow(
    candidate: CircleMemberProfile,
    isSelected: Boolean,
    isVerifying: Boolean = false,
    requireEncrypted: Boolean,
    onToggle: () -> Unit,
) {
    val isChecking = requireEncrypted && (candidate.eligibilityStatus == CircleEligibilityStatus.Checking || isVerifying)
    val enabled = !requireEncrypted || (!isChecking && (isSelected || candidate.isEncryptedSelectable))
    Card(
        onClick = { if (enabled) onToggle() },
        enabled = enabled,
        shape = CatbirdCornerShapes.lg,
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
            ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvatarImage(avatarUrl = candidate.avatarUrl, displayName = candidate.displayName ?: candidate.handle, size = 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = candidate.displayName?.takeIf { it.isNotBlank() } ?: "@${candidate.handle}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "@${candidate.handle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (requireEncrypted) {
                    CandidateEligibilityLabel(candidate = candidate, isVerifying = isVerifying)
                }
            }
            CandidateTrailingIndicator(isChecking = isChecking, enabled = enabled, isSelected = isSelected)
        }
    }
}

@Composable
private fun CandidateEligibilityLabel(
    candidate: CircleMemberProfile,
    isVerifying: Boolean,
) {
    val semantic = LocalCatbirdSemanticColors.current
    val (text, color) =
        when {
            isVerifying ->
                stringResource(R.string.misc_verifying_encrypted_keys) to MaterialTheme.colorScheme.onSurfaceVariant
            candidate.eligibilityStatus == CircleEligibilityStatus.Checking ->
                stringResource(R.string.misc_checking_encrypted_keys) to MaterialTheme.colorScheme.onSurfaceVariant
            candidate.isEncryptedEligible ->
                stringResource(R.string.misc_encrypted_keys_verified) to semantic.encryptionText
            candidate.isEncryptedSelectable ->
                stringResource(R.string.misc_select_to_verify_encrypted_keys) to MaterialTheme.colorScheme.onSurfaceVariant
            else ->
                (candidate.eligibilityNote ?: stringResource(R.string.misc_encrypted_keys_unavailable)) to semantic.warning
        }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
    )
}

@Composable
private fun CandidateTrailingIndicator(
    isChecking: Boolean,
    enabled: Boolean,
    isSelected: Boolean,
) {
    val semantic = LocalCatbirdSemanticColors.current
    if (isChecking) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
        )
    } else {
        Icon(
            imageVector =
                when {
                    !enabled -> Icons.Default.Warning
                    isSelected -> Icons.Default.CheckCircle
                    else -> Icons.Default.Add
                },
            contentDescription = null,
            tint = if (!enabled) semantic.warning else MaterialTheme.colorScheme.primary,
        )
    }
}

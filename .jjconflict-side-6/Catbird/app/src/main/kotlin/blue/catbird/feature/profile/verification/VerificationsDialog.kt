package blue.catbird.feature.profile.verification

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import blue.catbird.data.repository.BadgeState
import blue.catbird.data.repository.VerificationRole
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun VerificationsDialog(
    profile: ProfileDetailed,
    badgeState: BadgeState,
    onDismiss: () -> Unit,
    onVerifierClick: (String) -> Unit = {},
) {
    val uriHandler = LocalUriHandler.current
    val verifications = profile.verification?.verifications.orEmpty()
    val isVerifier = badgeState.role == VerificationRole.VERIFIER

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isVerifier) Icons.Default.Verified else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (isVerifier) "Trusted Verifier" else "Verified Account")
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                if (isVerifier) {
                    Text(
                        text = "This account is a trusted verifier on the AT Protocol network and can issue verifications to other users.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                if (verifications.isNotEmpty()) {
                    Text(
                        text = "Verified by:",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    verifications.forEach { ver ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onVerifierClick(ver.issuerDid) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ver.issuerHandle?.let { "@$it" } ?: ver.issuerDid,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                if (!ver.isValid) {
                                    Text(
                                        text = "Status: Invalid",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                } else if (!isVerifier) {
                    Text(
                        text = "This account has a valid verification status.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                Text(
                    text = "Learn more about verification on Bluesky",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable {
                        uriHandler.openUri("https://bsky.social/about/blog/04-25-2024-verification")
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

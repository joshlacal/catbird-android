package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import blue.catbird.R
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun DeactivateAccountDialog(
    isPending: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirmDeactivate: () -> Unit,
    localWipeWarning: String? = null,
    onAcknowledgeLocalWipeWarning: () -> Unit = {},
) {
    val isWarningState = localWipeWarning != null
    val canDismiss = !isPending && !isWarningState

    AlertDialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        properties =
            DialogProperties(
                dismissOnBackPress = canDismiss,
                dismissOnClickOutside = canDismiss,
            ),
        modifier = Modifier.adaptiveDialogWidth(),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon =
            if (isWarningState) {
                {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                null
            },
        title = {
            Text(
                text =
                    if (isWarningState) {
                        stringResource(R.string.settings_detail_local_wipe_warning_title)
                    } else {
                        stringResource(R.string.settings_detail_deactivate_account_2)
                    },
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (localWipeWarning != null) {
                    Text(
                        text = localWipeWarning,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    if (error != null) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    Text(
                        stringResource(R.string.settings_detail_deactivating_your_account_will_hide_your),
                    )
                    Text(
                        stringResource(R.string.settings_detail_you_can_reactivate_your_account_at),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (isPending) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text(stringResource(R.string.settings_detail_deactivating))
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isWarningState) {
                Button(
                    onClick = onAcknowledgeLocalWipeWarning,
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.settings_detail_continue_to_sign_out))
                }
            } else {
                Button(
                    onClick = onConfirmDeactivate,
                    enabled = !isPending,
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                ) {
                    Text(stringResource(R.string.settings_detail_deactivate))
                }
            }
        },
        dismissButton =
            if (isWarningState) {
                null
            } else {
                {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isPending,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
    )
}

package blue.catbird.feature.settings.account

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import blue.catbird.R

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

    AccountSettingsAlertDialog(
        title =
            if (isWarningState) {
                stringResource(R.string.settings_detail_local_wipe_warning_title)
            } else {
                stringResource(R.string.settings_detail_deactivate_account_2)
            },
        onDismissRequest = { if (canDismiss) onDismiss() },
        errorMessage = if (isWarningState) null else error,
        applyImePadding = false,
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
        properties =
            DialogProperties(
                dismissOnBackPress = canDismiss,
                dismissOnClickOutside = canDismiss,
            ),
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
    ) {
        if (localWipeWarning != null) {
            Text(
                text = localWipeWarning,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(
                stringResource(R.string.settings_detail_deactivating_your_account_will_hide_your),
            )
            Text(
                stringResource(R.string.settings_detail_you_can_reactivate_your_account_at),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isPending) {
                AccountDialogProgressRow(stringResource(R.string.settings_detail_deactivating))
            }
        }
    }
}

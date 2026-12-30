package blue.catbird.feature.settings.account

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import blue.catbird.R

@Composable
fun DeactivateAccountDialog(
    isPending: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirmDeactivate: () -> Unit,
) {
    AccountSettingsAlertDialog(
        title = stringResource(R.string.settings_detail_deactivate_account_2),
        onDismissRequest = onDismiss,
        errorMessage = error,
        applyImePadding = false,
        confirmButton = {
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
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isPending,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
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

package blue.catbird.feature.settings.account

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import blue.catbird.R

@Composable
fun ExportDataDialog(
    isExporting: Boolean,
    onDismiss: () -> Unit,
    onExportRepo: () -> Unit,
) {
    AccountSettingsAlertDialog(
        title = stringResource(R.string.settings_detail_export_your_data),
        onDismissRequest = onDismiss,
        applyImePadding = false,
        confirmButton = {
            Button(
                onClick = onExportRepo,
                enabled = !isExporting,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.settings_detail_download_profile_data))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isExporting,
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.common_close))
            }
        },
    ) {
        Text(
            stringResource(R.string.settings_detail_you_can_download_a_full_archive),
        )
        Text(
            stringResource(R.string.settings_detail_this_file_will_be_saved_to),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (isExporting) {
            AccountDialogProgressRow(stringResource(R.string.settings_detail_downloading_archive))
        }
    }
}

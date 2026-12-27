package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun ExportDataDialog(
    isExporting: Boolean,
    onDismiss: () -> Unit,
    onExportRepo: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_detail_export_your_data),
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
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
                Text(
                    stringResource(R.string.settings_detail_you_can_download_a_full_archive),
                )
                Text(
                    stringResource(R.string.settings_detail_this_file_will_be_saved_to),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (isExporting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Text(stringResource(R.string.settings_detail_downloading_archive))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onExportRepo,
                enabled = !isExporting,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text(stringResource(R.string.settings_detail_download_profile_data))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isExporting,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}
